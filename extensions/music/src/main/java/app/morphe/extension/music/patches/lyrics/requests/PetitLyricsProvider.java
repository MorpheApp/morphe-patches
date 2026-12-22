/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2625
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.requests;

import android.util.Base64;

import androidx.annotation.Nullable;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.model.Word;
import app.morphe.extension.music.patches.lyrics.parsers.LRCParser;
import app.morphe.extension.music.patches.lyrics.romanizers.ScriptDetector;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.requests.Requester;

@SuppressWarnings("unused")
public final class PetitLyricsProvider implements LyricsProvider {

    private static final String API_URL = "https://p0.petitlyrics.com/api/GetPetitLyricsData.php";
    private static final String CLIENT_APP_ID = "p1110417";
    private static final String TERMINAL_TYPE = "10";
    private static final String SOURCE_URL_PREFIX = "https://petitlyrics.com/lyrics/";

    private static final long REQUEST_THROTTLE_MS = 500;
    private static final AtomicLong lastRequestTime = new AtomicLong(0);

    static final int TIER_UNSYNCED = 1;
    static final int TIER_LINE_SYNC = 2;
    static final int TIER_WORD_SYNC = 3;

    private static final int LSY_KEY_SWITCH_FLAG_OFF = 0x19;
    private static final int LSY_PROTECTION_ID_OFF = 0x1a;
    private static final int LSY_LINE_COUNT_OFF = 0x38;
    private static final int LSY_LINE_LENGTH_OFF = 0x42;
    private static final int LSY_PAYLOAD_START = 0xcc;
    private static final int LSY_MIN_HEADER_LEN = LSY_PAYLOAD_START;
    private static final int LSY_MAX_LINES = 10_000;
    private static final int LSY_WRAP_CS = 65_536;

    /** Full-width separators split a title as they are; ASCII ones only with spaces around. */
    private static final Pattern TITLE_SEPARATOR = Pattern.compile("\\s*[—–／〜]\\s*|\\s+[-/~]\\s+");

    /**
     * Drops the subtitles PetitLyrics does not list, such as an English title or a bracketed
     * note after the Japanese one.
     */
    static String cleanTitle(String raw) {
        String[] parts = TITLE_SEPARATOR.split(raw.trim());
        if (parts.length < 2) {
            return raw;
        }
        StringBuilder cleaned = new StringBuilder(parts[0].trim());
        for (int i = 1; i < parts.length; i++) {
            String tail = parts[i].trim();
            if (!tail.isEmpty() && !isBracketed(tail) && !isPureAscii(tail)) {
                cleaned.append(" - ").append(tail);
            }
        }
        String result = cleaned.toString().trim();
        return result.isEmpty() ? raw : result;
    }

    private static boolean isBracketed(String s) {
        int len = s.length();
        if (len < 2) return false;
        char first = s.charAt(0);
        char last = s.charAt(len - 1);
        return (first == '(' && last == ')') || (first == '[' && last == ']');
    }

    private static boolean isPureAscii(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c > 0x7E) return false;
        }
        return true;
    }

    static int scoreOf(Song song, TrackInfo track) {
        return LyricsRequests.scoreTrackCandidate(
                song.title, song.artist, song.durationMs / 1000, track);
    }

    @Nullable
    static String sourceUrl(@Nullable String lyricsId) {
        if (lyricsId == null || lyricsId.trim().isEmpty()) {
            return null;
        }
        return SOURCE_URL_PREFIX + lyricsId.trim();
    }

    /** Composer is a credit line, not a songwriter name. */
    static List<String> creditsOf(Song song) {
        List<String> credits = new ArrayList<>(1);
        addCredit(credits, song.composer);
        return credits;
    }

    /** Writer names from the API are actual songwriters, not credit lines. */
    @Nullable
    static List<String> songwritersOf(Song song) {
        if (song.writer == null) {
            return null;
        }
        List<String> names = new ArrayList<>();
        for (String name : song.writer.split("\\s*,\\s*")) {
            String trimmed = name.trim();
            if (!trimmed.isEmpty()) {
                names.add(trimmed);
            }
        }
        return names.isEmpty() ? null : names;
    }

    static void addCredit(List<String> credits, @Nullable String value) {
        if (value == null) {
            return;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return;
        }
        credits.add("Composer" + ": " + trimmed);
    }

    @Nullable
    static List<String> mergeCredits(@Nullable List<String> primary,
                                     @Nullable List<String> secondary) {
        if (primary == null || primary.isEmpty()) {
            return secondary == null || secondary.isEmpty() ? null : secondary;
        }
        if (secondary == null || secondary.isEmpty()) {
            return primary;
        }
        List<String> merged = new ArrayList<>(primary.size() + secondary.size());
        merged.addAll(primary);
        for (String line : secondary) {
            if (!merged.contains(line)) {
                merged.add(line);
            }
        }
        return merged;
    }

    @Nullable
    static Response parseResponse(String xml) {
        try {
            XmlPullParser parser = XmlPullParserFactory.newInstance().newPullParser();
            parser.setInput(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)),
                    "UTF-8");

            Response response = new Response();
            Song current = null;
            StringBuilder text = new StringBuilder();
            String field = null;
            int event = parser.getEventType();
            while (event != XmlPullParser.END_DOCUMENT) {
                switch (event) {
                    case XmlPullParser.START_TAG -> {
                        field = parser.getName();
                        if ("song".equals(field)) {
                            current = new Song();
                        } else {
                            text.setLength(0);
                        }
                    }
                    case XmlPullParser.TEXT -> {
                        if (field != null && current != null) {
                            text.append(parser.getText());
                        } else if ("status".equals(field)) {
                            text.append(parser.getText());
                        }
                    }
                    case XmlPullParser.END_TAG -> {
                        String tag = parser.getName();
                        if (current != null && "song".equals(tag)) {
                            if (current.lyricsData != null && !current.lyricsData.isEmpty()) {
                                response.songs.add(current);
                            }
                            current = null;
                        } else if (current != null && field != null) {
                            String value = text.toString();
                            switch (field) {
                                case "status" -> response.status = value;
                                case "lyricsId" -> current.lyricsId = value;
                                case "title" -> current.title = value;
                                case "artist" -> current.artist = value;
                                case "album" -> current.album = value;
                                case "writer" -> current.writer = value;
                                case "composer" -> current.composer = value;
                                case "duration" -> {
                                    try {
                                        current.durationMs = Long.parseLong(value.trim());
                                    } catch (NumberFormatException ex) {
                                        Logger.printDebug(() -> "parseResponse failure", ex);
                                        current.durationMs = 0;
                                    }
                                }
                                case "lyricsData" -> current.lyricsData = value.trim();
                                default -> {
                                }
                            }
                        } else if ("status".equals(tag)) {
                            response.status = text.toString();
                        }
                        field = null;
                    }
                    default -> {
                    }
                }
                event = parser.next();
            }
            if (!"00000000".equals(response.status)) {
                return null;
            }
            return response;
        } catch (Exception ex) {
            Logger.printDebug(() -> "PetitLyrics XML parse failed", ex);
            return null;
        }
    }

    static int classifyPayload(byte[] raw) {
        byte[] root = xmlRootPrefix(raw);
        if (root.length >= 4 && root[0] == '<' && root[1] == 'w' && root[2] == 's'
                && root[3] == 'y') {
            return TIER_WORD_SYNC;
        }
        if (containsNul(raw) || !isValidUtf8(raw)) {
            return TIER_LINE_SYNC;
        }
        return TIER_UNSYNCED;
    }

    static byte[] xmlRootPrefix(byte[] raw) {
        int i = 0;
        if (raw.length >= 3 && (raw[0] & 0xFF) == 0xEF && (raw[1] & 0xFF) == 0xBB
                && (raw[2] & 0xFF) == 0xBF) {
            i = 3;
        }
        while (i < raw.length) {
            byte b = raw[i];
            if (b == ' ' || b == '\t' || b == '\r' || b == '\n') {
                i++;
                continue;
            }
            if (i + 1 < raw.length && raw[i] == '<' && raw[i + 1] == '?') {
                int end = indexOf(raw, "?>".getBytes(StandardCharsets.US_ASCII), i);
                if (end < 0) {
                    break;
                }
                i = end + 2;
                continue;
            }
            if (i + 3 < raw.length && raw[i] == '<' && raw[i + 1] == '!'
                    && raw[i + 2] == '-' && raw[i + 3] == '-') {
                int end = indexOf(raw, "-->".getBytes(StandardCharsets.US_ASCII), i);
                if (end < 0) {
                    break;
                }
                i = end + 3;
                continue;
            }
            break;
        }
        byte[] rest = new byte[raw.length - i];
        System.arraycopy(raw, i, rest, 0, rest.length);
        return rest;
    }

    static int indexOf(byte[] haystack, byte[] needle, int from) {
        outer:
        for (int i = from; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    static boolean containsNul(byte[] raw) {
        for (byte b : raw) {
            if (b == 0) {
                return true;
            }
        }
        return false;
    }

    static boolean isValidUtf8(byte[] raw) {
        try {
            // The decoder rejects malformed text, but Charset.decode() replaces it.
            StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(raw));
            return true;
        } catch (CharacterCodingException ex) {
            // Expected for the binary line timings.
            return false;
        }
    }

    static boolean isWhitespaceToken(@Nullable String s) {
        if (s == null || s.isEmpty()) return true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isWhitespace(c) && c != 0x2005 && c != 0x3000 && c != 0xA0) {
                return false;
            }
        }
        return true;
    }

    static boolean hasOpen(@Nullable String s) {
        return s != null && (s.contains("(") || s.contains("（") || s.contains("["));
    }

    static boolean hasClose(@Nullable String s) {
        return s != null && (s.contains(")") || s.contains("）") || s.contains("]"));
    }

    static int indexOfAny(@Nullable String s, String chars) {
        if (s == null) return -1;
        for (int i = 0; i < s.length(); i++) {
            if (chars.indexOf(s.charAt(i)) >= 0) return i;
        }
        return -1;
    }

    static int lastIndexOfAny(@Nullable String s, String chars) {
        if (s == null) return -1;
        for (int i = s.length() - 1; i >= 0; i--) {
            if (chars.indexOf(s.charAt(i)) >= 0) return i;
        }
        return -1;
    }

    static void addSanitizedLine(List<LyricsLine> lines, String text, List<Word> words, boolean isBg) {
        if (text.isEmpty() || words.isEmpty()) {
            return;
        }
        if (isBg) {
            while ((text.startsWith("(") && text.endsWith(")"))
                    || (text.startsWith("（") && text.endsWith("）"))
                    || (text.startsWith("[") && text.endsWith("]"))) {
                text = text.substring(1, text.length() - 1).trim();
            }
            if (!words.isEmpty()) {
                Word first = words.get(0);
                String ft = first.text().trim();
                if ("(".equals(ft) || "（".equals(ft) || "[".equals(ft)) {
                    words.remove(0);
                } else if (ft.startsWith("(") || ft.startsWith("（") || ft.startsWith("[")) {
                    words.set(0, new Word(first.startMs(), first.endMs(), ft.substring(1).trim(), first.romaji(), first.endsWithSpace(), first.ruby()));
                }
            }
            if (!words.isEmpty()) {
                int lastIdx = words.size() - 1;
                Word last = words.get(lastIdx);
                String lt = last.text().trim();
                if (")".equals(lt) || "）".equals(lt) || "]".equals(lt)) {
                    words.remove(lastIdx);
                } else if (lt.endsWith(")") || lt.endsWith("）") || lt.endsWith("]")) {
                    words.set(lastIdx, new Word(last.startMs(), last.endMs(), lt.substring(0, lt.length() - 1).trim(), last.romaji(), last.endsWithSpace(), last.ruby()));
                }
            }
        }
        if (text.isEmpty() || words.isEmpty()) {
            return;
        }
        long start = words.get(0).startMs();
        long endMs = words.get(words.size() - 1).endMs();
        if (endMs <= start) {
            endMs = start + Math.max(2500L, text.length() * 200L);
        }
        lines.add(new LyricsLine(start, endMs, text, new ArrayList<>(words), null, false, isBg, null));
    }

    static List<LyricsLine> parseWsy(byte[] payload) {
        try {
            XmlPullParser parser = XmlPullParserFactory.newInstance().newPullParser();
            parser.setInput(new ByteArrayInputStream(payload), "UTF-8");

            List<RawWsyLine> rawLines = new ArrayList<>();
            List<RawToken> rawTokens = new ArrayList<>();
            StringBuilder lineText = new StringBuilder();
            StringBuilder wordText = new StringBuilder();
            long wordStart = 0;
            long wordEnd = 0;
            String tag = null;
            boolean inLine = false;
            boolean inWord = false;

            int event = parser.getEventType();
            while (event != XmlPullParser.END_DOCUMENT) {
                switch (event) {
                    case XmlPullParser.START_TAG -> {
                        tag = parser.getName();
                        if ("line".equals(tag)) {
                            inLine = true;
                            rawTokens.clear();
                            lineText.setLength(0);
                        } else if (inLine && "word".equals(tag)) {
                            inWord = true;
                            wordText.setLength(0);
                            wordStart = 0;
                            wordEnd = 0;
                        }
                    }
                    case XmlPullParser.TEXT -> {
                        if (tag == null) {
                            break;
                        }
                        if (inWord) {
                            switch (tag) {
                                case "wordstring" -> wordText.append(parser.getText());
                                case "starttime" -> wordStart = parseLong(parser.getText());
                                case "endtime" -> wordEnd = parseLong(parser.getText());
                                default -> {
                                }
                            }
                        } else if (inLine && "linestring".equals(tag)) {
                            lineText.append(parser.getText());
                        }
                    }
                    case XmlPullParser.END_TAG -> {
                        String end = parser.getName();
                        if (inWord && "word".equals(end)) {
                            inWord = false;
                            String text = wordText.toString();
                            if (!text.isEmpty()) {
                                long start = Math.max(0, wordStart);
                                long endMs = Math.max(start, wordEnd);
                                rawTokens.add(new RawToken(text, start, endMs));
                            }
                        } else if (inLine && "line".equals(end)) {
                            inLine = false;
                            if (rawTokens.isEmpty()) {
                                break;
                            }
                            String lineStr = lineText.toString()
                                    .replace('\u2005', ' ')
                                    .replace('\u3000', ' ')
                                    .replace('\u00A0', ' ')
                                    .trim();

                            List<Word> mergedWords = new ArrayList<>();
                            for (RawToken tok : rawTokens) {
                                String s = tok.text();
                                if (isWhitespaceToken(s)) {
                                    if (!mergedWords.isEmpty()) {
                                        Word prev = mergedWords.get(mergedWords.size() - 1);
                                        mergedWords.set(mergedWords.size() - 1, new Word(
                                                prev.startMs(), prev.endMs(), prev.text(), prev.romaji(), true, prev.ruby()));
                                    }
                                    continue;
                                }

                                boolean canMerge = false;
                                if (!mergedWords.isEmpty()) {
                                    Word prev = mergedWords.get(mergedWords.size() - 1);
                                    if (!prev.endsWithSpace() && !ScriptDetector.containsUnspaced(s) && !ScriptDetector.containsUnspaced(prev.text())) {
                                        canMerge = true;
                                    }
                                }

                                if (canMerge) {
                                    Word prev = mergedWords.get(mergedWords.size() - 1);
                                    mergedWords.set(mergedWords.size() - 1, new Word(
                                            prev.startMs(), Math.max(prev.endMs(), tok.endMs()),
                                            prev.text() + s, null, false));
                                } else {
                                    mergedWords.add(new Word(tok.startMs(), tok.endMs(), s, null, false));
                                }
                            }

                            if (mergedWords.isEmpty()) {
                                break;
                            }

                            if (lineStr.isEmpty()) {
                                StringBuilder joined = new StringBuilder();
                                for (Word w : mergedWords) {
                                    joined.append(w.text());
                                    if (w.endsWithSpace()) {
                                        joined.append(' ');
                                    }
                                }
                                lineStr = joined.toString().trim();
                            }

                            rawLines.add(new RawWsyLine(lineStr, mergedWords));
                        }
                        tag = null;
                    }
                    default -> {
                    }
                }
                event = parser.next();
            }

            List<LyricsLine> lines = new ArrayList<>();
            int i = 0;
            final int rawCount = rawLines.size();
            while (i < rawCount) {
                RawWsyLine cur = rawLines.get(i);
                List<Word> words = new ArrayList<>(cur.words);
                String text = cur.text;
                if (text.isEmpty() || words.isEmpty()) {
                    i++;
                    continue;
                }

                // A bracket opened on one line and closed on the next is one background vocal.
                if (hasOpen(text) && !hasClose(text) && i + 1 < rawCount) {
                    RawWsyLine nxt = rawLines.get(i + 1);
                    List<Word> nxtWords = new ArrayList<>(nxt.words);
                    if (hasClose(nxt.text) && !hasOpen(nxt.text)) {
                        int pPos = indexOfAny(text, "(（[");
                        if (pPos == 0) {
                            List<Word> combWords = new ArrayList<>(words);
                            combWords.addAll(nxtWords);
                            String combText = (text + " " + nxt.text).trim();
                            addSanitizedLine(lines, combText, combWords, true);
                            i += 2;
                            continue;
                        } else {
                            int splitWi = -1;
                            for (int wi = 0; wi < words.size(); wi++) {
                                if (hasOpen(words.get(wi).text())) {
                                    splitWi = wi;
                                    break;
                                }
                            }
                            if (splitWi > 0) {
                                List<Word> mainWords = new ArrayList<>(words.subList(0, splitWi));
                                Word lastMain = mainWords.get(mainWords.size() - 1);
                                mainWords.set(mainWords.size() - 1, new Word(
                                        lastMain.startMs(), lastMain.endMs(), lastMain.text(), lastMain.romaji(), false, lastMain.ruby()));
                                List<Word> secWords = new ArrayList<>(words.subList(splitWi, words.size()));
                                secWords.addAll(nxtWords);
                                String mainText = (pPos > 0 ? text.substring(0, pPos) : text).trim();
                                String secText = ((pPos >= 0 ? text.substring(pPos) : "") + " " + nxt.text).trim();
                                addSanitizedLine(lines, mainText, mainWords, false);
                                addSanitizedLine(lines, secText, secWords, true);
                                i += 2;
                                continue;
                            }
                        }
                    }
                }

                // A bracketed part at the start or the end of a line is a second vocal.
                int pOpen = indexOfAny(text, "(（[");
                int pClose = lastIndexOfAny(text, ")）]");
                if (pOpen > 0 && pClose > pOpen && pClose >= text.length() - 2) {
                    int splitWi = -1;
                    for (int wi = 0; wi < words.size(); wi++) {
                        if (hasOpen(words.get(wi).text())) {
                            splitWi = wi;
                            break;
                        }
                    }
                    if (splitWi > 0) {
                        List<Word> mainWords = new ArrayList<>(words.subList(0, splitWi));
                        Word lastMain = mainWords.get(mainWords.size() - 1);
                        mainWords.set(mainWords.size() - 1, new Word(
                                lastMain.startMs(), lastMain.endMs(), lastMain.text(), lastMain.romaji(), false, lastMain.ruby()));
                        List<Word> secWords = new ArrayList<>(words.subList(splitWi, words.size()));
                        String mainText = text.substring(0, pOpen).trim();
                        String secText = text.substring(pOpen).trim();
                        addSanitizedLine(lines, mainText, mainWords, false);
                        addSanitizedLine(lines, secText, secWords, true);
                        i++;
                        continue;
                    }
                } else if (pOpen == 0 && 0 < pClose && pClose < text.length() - 2) {
                    int splitWi = -1;
                    for (int wi = 0; wi < words.size(); wi++) {
                        if (hasClose(words.get(wi).text())) {
                            splitWi = wi + 1;
                            break;
                        }
                    }
                    if (splitWi > 0 && splitWi < words.size()) {
                        List<Word> secWords = new ArrayList<>(words.subList(0, splitWi));
                        Word lastSec = secWords.get(secWords.size() - 1);
                        secWords.set(secWords.size() - 1, new Word(
                                lastSec.startMs(), lastSec.endMs(), lastSec.text(), lastSec.romaji(), false, lastSec.ruby()));
                        List<Word> mainWords = new ArrayList<>(words.subList(splitWi, words.size()));
                        String secText = text.substring(0, pClose + 1).trim();
                        String mainText = text.substring(pClose + 1).trim();
                        addSanitizedLine(lines, secText, secWords, true);
                        addSanitizedLine(lines, mainText, mainWords, false);
                        i++;
                        continue;
                    }
                }

                boolean isBg = LRCParser.hasOuterParentheses(text);
                addSanitizedLine(lines, text, words, isBg);
                i++;
            }

            lines.sort(Comparator.comparingLong(LyricsLine::startTimeMs));
            LRCParser.markEchoesAsBackground(lines);
            return lines;
        } catch (Exception ex) {
            Logger.printDebug(() -> "PetitLyrics WSY parse failed", ex);
            return List.of();
        }
    }

    static long parseLong(String value) {
        try {
            return Long.parseLong(value.trim());
        } catch (Exception ex) {
            return 0;
        }
    }

    static List<Long> decodeLsyTimings(byte[] raw) {
        if (raw.length < LSY_MIN_HEADER_LEN) {
            return List.of();
        }
        ByteBuffer buf = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        int lineCount = buf.getInt(LSY_LINE_COUNT_OFF);
        if (lineCount <= 0 || lineCount > LSY_MAX_LINES) {
            return List.of();
        }
        int end = LSY_PAYLOAD_START + 2 * lineCount;
        if (raw.length < end) {
            return List.of();
        }
        int lineLength = buf.getShort(LSY_LINE_LENGTH_OFF) & 0xFFFF;
        if (lineLength > 0) {
            int want = LSY_PAYLOAD_START + 2 * lineCount + lineLength * lineCount;
            if (raw.length != want) {
                return List.of();
            }
        }
        boolean switchFlag = raw[LSY_KEY_SWITCH_FLAG_OFF] != 0;
        int protectionId = buf.getShort(LSY_PROTECTION_ID_OFF) & 0xFFFF;
        int key = deriveLsyKey(protectionId, switchFlag);

        List<Long> out = new ArrayList<>(lineCount);
        int wraps = 0;
        int prev = 0;
        for (int i = 0; i < lineCount; i++) {
            int cs = (buf.getShort(LSY_PAYLOAD_START + 2 * i) & 0xFFFF) ^ key;
            if (i > 0 && cs < prev) {
                wraps++;
            }
            prev = cs;
            out.add(cs + (long) wraps * LSY_WRAP_CS);
        }
        return out;
    }

    static int deriveLsyKey(int protectionId, boolean switchFlag) {
        if (!switchFlag) {
            return protectionId;
        }
        return (protectionId & 0x0003)
                | ((protectionId & 0x000c) << 2)
                | ((protectionId & 0x0030) >> 2)
                | ((protectionId & 0x00c0) << 2)
                | ((protectionId & 0x0300) >> 2)
                | ((protectionId & 0x0c00) << 2)
                | ((protectionId & 0x3000) >> 2)
                | (protectionId & 0xc000);
    }

    static List<LyricsLine> zipLineSync(List<Long> timingsCs, String text) {
        String normalized = text.replace("\r\n", "\n");
        String[] rows = normalized.split("\n", -1);
        int count = rows.length;
        if (count != timingsCs.size()) {
            while (count > 0 && rows[count - 1].trim().isEmpty()) {
                count--;
            }
        }
        if (count != timingsCs.size()) {
            final int finalCount = count;
            Logger.printDebug(() -> "PetitLyrics line-sync mismatch: "
                    + timingsCs.size() + " timings vs " + finalCount + " lines");
            return List.of();
        }
        List<LyricsLine> lines = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String row = rows[i].replace('\u2005', ' ').replace('\u3000', ' ').replace('\u00A0', ' ').trim();
            if (row.isEmpty()) {
                continue;
            }
            long startMs = timingsCs.get(i) * 10;
            long endMs = (i + 1 < count) ? timingsCs.get(i + 1) * 10 : startMs + 3000;
            if (endMs <= startMs) {
                endMs = startMs + 3000;
            }
            boolean isBg = LRCParser.hasOuterParentheses(row);
            String lineText = row;
            if (isBg && ((row.startsWith("(") && row.endsWith(")"))
                    || (row.startsWith("（") && row.endsWith("）"))
                    || (row.startsWith("[") && row.endsWith("]")))) {
                lineText = row.substring(1, row.length() - 1).trim();
            }
            lines.add(new LyricsLine(startMs, endMs, lineText, List.of(), null, false, isBg, null));
        }
        LRCParser.markEchoesAsBackground(lines);
        return lines;
    }

    static String buildLrc(List<LyricsLine> lines) {
        StringBuilder sb = new StringBuilder(50 * lines.size());
        for (LyricsLine line : lines) {
            sb.append(LRCParser.formatLine(line))
                    .append('\n');
        }
        return sb.toString();
    }

    static String toUtf8(byte[] payload) {
        try {
            return new String(payload, StandardCharsets.UTF_8).trim();
        } catch (Exception ex) {
            return "";
        }
    }

    static String toUtf8Raw(byte[] payload) {
        try {
            return new String(payload, StandardCharsets.UTF_8);
        } catch (Exception ex) {
            return "";
        }
    }

    @Override
    public String name() {
        return "PetitLyrics";
    }

    @Nullable
    @Override
    public FetchResult fetch(TrackInfo track) {
        Stash stash = new Stash();

        collectTier(track, TIER_WORD_SYNC, stash);
        Lyrics result = tryWordSync(stash);
        if (result != null) {
            return FetchResult.of(result, stash.sourceTitle, stash.sourceArtist, stash.sourceDurationSec, track);
        }

        collectTier(track, TIER_LINE_SYNC, stash);
        result = tryWordSync(stash);
        if (result != null) {
            return FetchResult.of(result, stash.sourceTitle, stash.sourceArtist, stash.sourceDurationSec, track);
        }
        result = tryLineSync(track, stash);
        if (result != null) {
            return FetchResult.of(result, stash.sourceTitle, stash.sourceArtist, stash.sourceDurationSec, track);
        }

        if (stash.plainText == null && !stash.plainRequested) {
            collectTier(track, TIER_UNSYNCED, stash);
        }
        if (stash.plainText == null && stash.zipText != null) {
            stash.plainText = stash.zipText;
            if (stash.sourceLyricsId == null) {
                stash.sourceLyricsId = stash.zipLyricsId;
            }
        }
        result = tryText(stash);
        if (result != null) {
            return FetchResult.of(result, stash.sourceTitle, stash.sourceArtist, stash.sourceDurationSec, track);
        }
        return null;
    }

    private void collectTier(TrackInfo track, int lyricsType, Stash stash) {
        if (lyricsType == TIER_UNSYNCED) {
            if (stash.plainRequested) {
                return;
            }
            stash.plainRequested = true;
        }
        try {
            Response response = request(track, lyricsType);
            collect(response, track, stash);
        } catch (Exception ex) {
            Logger.printDebug(
                    () -> "PetitLyrics request failed for type " + lyricsType, ex);
        }
    }

    private void collect(@Nullable Response response, TrackInfo track, Stash stash) {
        if (response == null || response.songs.isEmpty()) {
            return;
        }
        List<Song> sorted = new ArrayList<>(response.songs);
        sorted.sort((a, b) -> Integer.compare(scoreOf(b, track), scoreOf(a, track)));
        List<Song> gated = new ArrayList<>();
        for (Song song : sorted) {
            if (scoreOf(song, track) >= LyricsRequests.SOFT_MIN) {
                gated.add(song);
            }
        }
        if (gated.isEmpty() && !sorted.isEmpty()) {
            gated.add(sorted.get(0));
        }
        sorted = gated;

        if (stash.creditLines == null || stash.songwriters == null) {
            for (Song song : sorted) {
                if (stash.creditLines == null) {
                    List<String> credits = creditsOf(song);
                    if (!credits.isEmpty()) {
                        stash.creditLines = credits;
                        if (stash.sourceLyricsId == null) {
                            stash.sourceLyricsId = song.lyricsId;
                        }
                    }
                }
                if (stash.songwriters == null) {
                    stash.songwriters = songwritersOf(song);
                }
                if (stash.creditLines != null && stash.songwriters != null) {
                    break;
                }
            }
        }

        if (stash.lsyLyricsId != null && stash.zipText == null) {
            Song idMatch = null;
            for (Song song : sorted) {
                if (song.lyricsData == null || song.lyricsData.isEmpty()) {
                    continue;
                }
                if (stash.lsyLyricsId.equals(song.lyricsId)) {
                    idMatch = song;
                    break;
                }
            }
            if (idMatch == null && response.songs.size() == 1) {
                idMatch = response.songs.get(0);
            }
            if (idMatch != null && idMatch.lyricsData != null
                    && !idMatch.lyricsData.isEmpty()) {
                try {
                    byte[] payload = Base64.decode(idMatch.lyricsData, Base64.DEFAULT);
                    if (payload != null && payload.length > 0
                            && classifyPayload(payload) == TIER_UNSYNCED) {
                        String text = toUtf8Raw(payload);
                        if (!text.trim().isEmpty()) {
                            stash.zipText = text;
                            stash.zipLyricsId = idMatch.lyricsId;
                            stash.sourceTitle = idMatch.title;
                            stash.sourceArtist = idMatch.artist;
                            stash.sourceDurationSec = idMatch.durationMs / 1000;
                            if (stash.sourceLyricsId == null) {
                                stash.sourceLyricsId = idMatch.lyricsId;
                            }
                        }
                    }
                } catch (Exception ex) {
                    Logger.printDebug(() -> "PetitLyrics zip text decode failed", ex);
                }
            }
        }

        for (Song song : sorted) {
            if (song.lyricsData == null || song.lyricsData.isEmpty()) {
                continue;
            }
            byte[] payload;
            try {
                payload = Base64.decode(song.lyricsData, Base64.DEFAULT);
            } catch (Exception ex) {
                Logger.printDebug(() -> "PetitLyrics base64 decode failed", ex);
                continue;
            }
            if (payload == null || payload.length == 0) {
                continue;
            }
            int tier = classifyPayload(payload);
            switch (tier) {
                case TIER_WORD_SYNC -> {
                    if (stash.wordLines == null) {
                        List<LyricsLine> lines = parseWsy(payload);
                        if (!lines.isEmpty()) {
                            stash.wordLines = lines;
                            stash.wsyRaw = toUtf8(payload);
                            stash.sourceLyricsId = song.lyricsId;
                            stash.sourceTitle = song.title;
                            stash.sourceArtist = song.artist;
                            stash.sourceDurationSec = song.durationMs / 1000;
                        }
                    }
                }
                case TIER_LINE_SYNC -> {
                    if (stash.lsyTimings == null) {
                        List<Long> timings = decodeLsyTimings(payload);
                        if (!timings.isEmpty()) {
                            stash.lsyTimings = timings;
                            stash.lsyLyricsId = song.lyricsId;
                            stash.sourceLyricsId = song.lyricsId;
                            stash.sourceTitle = song.title;
                            stash.sourceArtist = song.artist;
                            stash.sourceDurationSec = song.durationMs / 1000;
                        }
                    }
                }
                default -> {
                    if (stash.plainText == null) {
                        String text = toUtf8Raw(payload);
                        if (!text.trim().isEmpty()) {
                            stash.plainText = text;
                            stash.sourceLyricsId = song.lyricsId;
                            stash.sourceTitle = song.title;
                            stash.sourceArtist = song.artist;
                            stash.sourceDurationSec = song.durationMs / 1000;
                        }
                    }
                }
            }
        }
    }

    @Nullable
    private Lyrics tryWordSync(Stash stash) {
        if (stash.wordLines == null || stash.wordLines.isEmpty()) {
            return null;
        }
        String wsyRaw = stash.wsyRaw != null && !stash.wsyRaw.isEmpty()
                ? stash.wsyRaw
                : null;
        return new Lyrics(stash.wordLines, name(), true, null, null, null,
                stash.songwriters, stash.creditLines,
                wsyRaw, wsyRaw != null ? "wsy" : null, sourceUrl(stash.sourceLyricsId), null, null);
    }

    @Nullable
    private Lyrics tryLineSync(TrackInfo track, Stash stash) {
        if (stash.lsyTimings == null || stash.lsyTimings.isEmpty()) {
            return null;
        }
        if (stash.zipText == null) {
            collectTier(track, TIER_UNSYNCED, stash);
            if (stash.zipText == null) {
                return null;
            }
        }
        List<LyricsLine> lines = zipLineSync(stash.lsyTimings, stash.zipText);
        if (lines.isEmpty()) {
            return null;
        }
        String lrc = buildLrc(lines);
        return new Lyrics(lines, name(), true, null, null, null, stash.songwriters, stash.creditLines,
                lrc, "lrc", sourceUrl(stash.sourceLyricsId), null, null);
    }

    @Nullable
    private Lyrics tryText(Stash stash) {
        if (stash.plainText == null || stash.plainText.isEmpty()) {
            return null;
        }
        String text = stash.plainText;
        LRCParser.LrcParseResult lrc = LRCParser.parseSyncedWithCreditLines(text);
        if (!lrc.lines.isEmpty()) {
            List<String> credits = mergeCredits(stash.creditLines, lrc.creditLines);
            assert credits != null;
            return new Lyrics(lrc.lines, name(), true, null, null, null,
                    stash.songwriters, credits.isEmpty() ? null : credits,
                    text, "lrc", sourceUrl(stash.sourceLyricsId), null, null);
        }
        List<LyricsLine> plain = LRCParser.parsePlain(text);
        if (plain.isEmpty()) {
            return null;
        }
        return new Lyrics(plain, name(), false, null, null, null, stash.songwriters, stash.creditLines,
                text, "txt", sourceUrl(stash.sourceLyricsId), null, null);
    }

    @Nullable
    private Response request(TrackInfo track, int lyricsType) throws Exception {
        LyricsRequests.throttle(lastRequestTime, REQUEST_THROTTLE_MS);

        String title = cleanTitle(track.title());
        String form = "clientAppId=" + LyricsRequests.encode(CLIENT_APP_ID) +
                "&terminalType=" + LyricsRequests.encode(TERMINAL_TYPE) +
                "&lyricsType=" + lyricsType +
                "&key_title=" + LyricsRequests.encode(title) +
                "&key_artist=" + LyricsRequests.encode(track.artist()) +
                "&key_album=" + LyricsRequests.encode(track.album());

        var connection = LyricsRequests.postForm(API_URL, form,
                Map.of("User-Agent", LyricsRequests.CHROME_DESKTOP_USER_AGENT));
        int httpCode = connection.getResponseCode();
        if (httpCode != Requester.HTTP_STATUS_CODE_SUCCESS) {
            LyricsRequests.logFailure(name(), connection);
            return null;
        }

        String xml;
        try {
            xml = LyricsRequests.parseGzipString(connection);
        } catch (Exception ex) {
            Logger.printDebug(() -> "PetitLyrics response read failed", ex);
            connection.disconnect();
            return null;
        }
        return parseResponse(xml);
    }

    private record RawToken(String text, long startMs, long endMs) {
    }

    private record RawWsyLine(String text, List<Word> words) {
    }

    private static final class Stash {
        @Nullable
        List<LyricsLine> wordLines;
        @Nullable
        String wsyRaw;
        @Nullable
        List<Long> lsyTimings;
        @Nullable
        String lsyLyricsId;
        @Nullable
        String zipText;
        @Nullable
        String zipLyricsId;
        @Nullable
        String plainText;
        boolean plainRequested;
        @Nullable
        List<String> creditLines;
        @Nullable
        List<String> songwriters;
        @Nullable
        String sourceLyricsId;
        @Nullable
        String sourceTitle;
        @Nullable
        String sourceArtist;
        long sourceDurationSec;
    }

    private static final class Response {
        final List<Song> songs = new ArrayList<>();
        String status;
    }

    private static final class Song {
        String lyricsId;
        String title;
        String artist;
        String album;
        String writer;
        String composer;
        long durationMs;
        String lyricsData;
    }
}
