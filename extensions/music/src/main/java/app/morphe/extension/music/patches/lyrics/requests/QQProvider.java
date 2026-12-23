/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2625
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.requests;

import android.util.Base64;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.LyricsMerge;
import app.morphe.extension.music.patches.lyrics.model.Word;
import app.morphe.extension.music.patches.lyrics.parsers.LRCParser;
import app.morphe.extension.music.patches.lyrics.romanizers.JapaneseMoraSplitter;
import app.morphe.extension.music.patches.lyrics.utils.HtmlEntities;
import app.morphe.extension.music.patches.lyrics.utils.LyricsCrypto;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.utils.JsonUtils;

/**
 * QQ Music lyrics. Prefers the word-synced QRC format, then falls back to plain
 * line-synced LRC. Translations and romanizations are intentionally ignored.
 */
public final class QQProvider extends SongSearchProvider {

    private static final String MUSICU_URL = "https://u.y.qq.com/cgi-bin/musicu.fcg";
    private static final String SHU6_URL = "https://shu6.y.qq.com/cgi-bin/musicu.fcg";
    private static final String WEB_SEARCH_URL = "https://c.y.qq.com/soso/fcgi-bin/search_for_qq_cp";
    private static final String QRC_KEY = "!@#)(*$%123ZXC!@!@#)(NHL";
    private static final Pattern QRC_XML = Pattern.compile(
            "<Lyric_1 LyricType=\"1\" LyricContent=\"([\\s\\S]*?)\"/>");
    private static final Pattern QRC_LINE = Pattern.compile("^\\[(\\d+),(\\d+)](.*)");
    private static final Pattern QRC_WORD = Pattern.compile("\\((\\d+),(\\d+)\\)");
    private static final Pattern QRC_WHOLE_LINE_COMMENT = Pattern.compile("//");

    private static JSONObject musicuComm() throws JSONException {
        JSONObject comm = new JSONObject();
        comm.put("ct", "11");
        comm.put("cv", "1003006");
        comm.put("v", "1003006");
        comm.put("os_ver", "15");
        comm.put("phonetype", "24122RKC7C");
        comm.put("tmeAppID", "qqmusiclight");
        comm.put("nettype", "NETWORK_WIFI");
        return comm;
    }

    /** Asks the two musicu hosts, then the web search, and keeps the first that has results. */
    @Override
    protected List<Song> searchSongs(String keyword) {
        for (String url : new String[]{MUSICU_URL, SHU6_URL}) {
            try {
                JSONArray songs = musicuSearch(url, keyword);
                if (songs != null && songs.length() > 0) {
                    return toSongs(expandGrpTree(songs));
                }
            } catch (Exception ex) {
                Logger.printDebug(() -> "QQ search failed: " + url, ex);
            }
        }

        try {
            JSONArray songs = webSearch(keyword);
            if (songs != null && songs.length() > 0) {
                return toSongs(expandGrpTree(songs));
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "QQ web search failed", ex);
        }
        return new ArrayList<>();
    }

    /**
     * @return The response of the called method, or null if the request failed.
     */
    @Nullable
    private static JSONObject musicuRequest(String url, String module, String method, JSONObject param)
            throws IOException, JSONException {
        JSONObject payload = new JSONObject()
                .put("comm", musicuComm())
                .put("req_0", new JSONObject()
                        .put("module", module)
                        .put("method", method)
                        .put("param", param));

        HttpURLConnection connection = LyricsRequests.postJson(url, payload.toString());
        if (LyricsRequests.hasFailed("QQ", connection)) {
            return null;
        }
        return Requester.parseJSONObject(connection).optJSONObject("req_0");
    }

    @Nullable
    private static JSONArray musicuSearch(String url, String keyword) throws IOException, JSONException {
        JSONObject param = new JSONObject();
        param.put("search_id", System.currentTimeMillis());
        param.put("remoteplace", "search.android.keyboard");
        param.put("query", keyword);
        param.put("search_type", 0);
        param.put("num_per_page", 5);
        param.put("page_num", 1);
        param.put("highlight", 0);
        param.put("nqc_flag", 0);
        param.put("page_id", 1);
        param.put("grp", 1);

        JSONObject body = JsonUtils.findObject(musicuRequest(url,
                "music.search.SearchCgiService", "DoSearchForQQMusicLite", param), "data", "body");
        return JsonUtils.findArray(body, "item_song");
    }

    @Nullable
    private static JSONArray webSearch(String keyword) throws IOException, JSONException {
        String url = WEB_SEARCH_URL + "?format=json&aggr=1&w=" + LyricsRequests.encode(keyword)
                + "&n=5&p=1";
        HttpURLConnection connection = LyricsRequests.openConnection(url, Map.of(
                "Referer", "https://y.qq.com/",
                "User-Agent", "Mozilla/5.0"));
        if (LyricsRequests.hasFailed("QQ", connection)) {
            return null;
        }
        JSONObject root = Requester.parseJSONObject(connection);
        JSONArray list = JsonUtils.findArray(root, "data", "song", "list");
        if (list == null) return null;

        JSONArray normalized = new JSONArray();
        for (JSONObject raw : JsonUtils.objects(list)) {
            JSONObject item = new JSONObject();
            item.put("id", raw.optLong("songid"));
            item.put("mid", raw.optString("songmid", ""));
            item.put("title", raw.optString("songname", ""));
            item.put("singer", raw.optJSONArray("singer"));
            JSONObject album = new JSONObject();
            album.put("name", raw.optString("albumname", ""));
            album.put("mid", raw.optString("albummid", ""));
            item.put("album", album);
            item.put("interval", raw.optInt("interval", 0));
            JSONArray grp = raw.optJSONArray("grp");
            if (grp != null) item.put("grp", grp);
            normalized.put(item);
        }
        return normalized;
    }

    private static List<JSONObject> expandGrpTree(JSONArray items) {
        List<JSONObject> result = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (int i = 0; i < items.length(); i++) {
            collectGrpNodes(items.optJSONObject(i), result, seen);
        }
        return result;
    }

    private static void collectGrpNodes(JSONObject node, List<JSONObject> out, Set<Long> seen) {
        if (node == null) return;
        long id = node.optLong("id", -1);
        if (id <= 0 || seen.contains(id)) return;
        seen.add(id);
        out.add(node);
        JSONArray grp = node.optJSONArray("grp");
        if (grp == null || grp.length() == 0) return;
        for (int i = 0; i < grp.length(); i++) {
            collectGrpNodes(grp.optJSONObject(i), out, seen);
        }
    }

    private static List<Song> toSongs(List<JSONObject> items) {
        List<Song> songs = new ArrayList<>(items.size());
        for (JSONObject item : items) {
            JSONObject album = item.optJSONObject("album");
            songs.add(new Song(item, item.optString("title", ""), singers(item),
                    item.optInt("interval", 0), album != null ? album.optString("name", "") : ""));
        }
        return songs;
    }

    private static String singers(JSONObject item) {
        return String.join("/", JsonUtils.strings(item.optJSONArray("singer"), "name"));
    }

    @Nullable
    private static JSONObject fetchLyricData(JSONObject song) throws IOException, JSONException {

        long songId = song.optLong("id");
        String title = song.optString("title", "");
        JSONObject album = song.optJSONObject("album");
        String albumName = album != null ? album.optString("name", "") : "";
        String singerName = singers(song);

        JSONObject param = new JSONObject();
        param.put("songID", songId);
        param.put("songName", base64Text(title));
        param.put("albumName", base64Text(albumName));
        param.put("singerName", base64Text(singerName));
        param.put("crypt", 1);
        param.put("qrc", 1);
        param.put("trans", 1);
        param.put("roma", 1);
        param.put("cv", 2111);
        param.put("ct", 19);
        param.put("lrc_t", 0);
        param.put("qrc_t", 0);
        param.put("roma_t", 0);
        param.put("trans_t", 0);
        param.put("type", 0);
        param.put("interval", song.optInt("interval", 0));

        return JsonUtils.findObject(musicuRequest(MUSICU_URL,
                "music.musichallSong.PlayLyricInfo", "GetPlayLyricInfo", param), "data");
    }

    private static String base64Text(String text) {
        try {
            return Base64.encodeToString(text.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Base64 encoding failed", ex);
            return "";
        }
    }

    /**
     * Decrypts a QQ lyric payload. QRC payloads are triple-DES encrypted and zlib
     * compressed; plain LRC payloads are base64 encoded instead.
     */
    private static String decodeQqLyricPayload(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }

        byte[] bytes = LyricsCrypto.hexToBytes(raw);
        if (bytes.length > 0 && bytes.length % 8 == 0) {
            String inflated = LyricsCrypto.inflate(LyricsCrypto.tripleDesEcbDecrypt(bytes, QRC_KEY));
            if (!inflated.isEmpty()) {
                return inflated;
            }
        }

        try {
            byte[] decoded = Base64.decode(raw, Base64.DEFAULT);
            if (decoded.length > 0) {
                return new String(decoded, StandardCharsets.UTF_8);
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "Base64 decode QQ lyric payload failed", ex);
        }
        return raw;
    }

    private static List<String> parseQrcMetadata(String text, long[] offsetOut) {
        List<String> metadata = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return metadata;
        }
        for (String rawLine : text.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            Matcher m = LRCParser.LRC_META.matcher(line);
            if (!m.matches()) {
                continue;
            }
            String key = Objects.requireNonNull(m.group(1));
            String value = Objects.requireNonNull(m.group(2));
            if ("offset".equalsIgnoreCase(key)) {
                try {
                    offsetOut[0] = Long.parseLong(value);
                } catch (NumberFormatException ex) {
                    Logger.printDebug(() -> "Parse QRC offset failed", ex);
                }
                continue;
            }
            if (LRCParser.CREDIT_META_KEYS.contains(key.toLowerCase(Locale.ROOT))) {
                String trimmed = value.trim();
                if (!trimmed.isEmpty()) {
                    metadata.add(key + ":" + trimmed);
                }
            }
        }
        return metadata;
    }

    private static List<LyricsLine> parseQrcFormat(String text, boolean decodeEntities) {
        List<LyricsLine> lines = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return lines;
        }

        for (String rawLine : text.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }

            if (LRCParser.LRC_META.matcher(line).matches()) {
                continue;
            }

            Matcher lineMatch = QRC_LINE.matcher(line);
            if (!lineMatch.matches()) {
                continue;
            }

            long lineStart = Long.parseLong(Objects.requireNonNull(lineMatch.group(1)));
            long lineDuration = Long.parseLong(Objects.requireNonNull(lineMatch.group(2)));
            long lineEnd = lineStart + lineDuration;
            String lineContent = Objects.requireNonNull(lineMatch.group(3));

            if (QRC_WHOLE_LINE_COMMENT.matcher(lineContent).find()) {
                continue;
            }

            List<Long> offsets = new ArrayList<>();
            List<String> texts = new ArrayList<>();
            Matcher wordMatch = QRC_WORD.matcher(lineContent);
            int prevEnd = 0;
            while (wordMatch.find()) {
                offsets.add(Long.parseLong(Objects.requireNonNull(wordMatch.group(1))));
                texts.add(lineContent.substring(prevEnd, wordMatch.start()));
                prevEnd = wordMatch.end();
            }
            if (!offsets.isEmpty()) {
                texts.add(lineContent.substring(prevEnd));
            }

            List<Word> words = new ArrayList<>();
            StringBuilder full = new StringBuilder();
            for (int i = 0; i < offsets.size(); i++) {
                long wordStart = offsets.get(i);
                long wordEnd = (i < offsets.size() - 1) ? offsets.get(i + 1) : lineEnd;
                String wordText = decodeEntities ? HtmlEntities.decode(texts.get(i)) : texts.get(i);
                if (wordText.isEmpty()) {
                    continue;
                }
                boolean endsWithSpace =
                        Character.isWhitespace(wordText.charAt(wordText.length() - 1));
                words.add(new Word(wordStart, wordEnd, wordText.trim(), null, endsWithSpace));
                full.append(wordText);
            }
            if (words.isEmpty() && !lineContent.isEmpty()) {
                String stripped = QRC_WORD.matcher(lineContent).replaceAll("").trim();
                if (decodeEntities) {
                    stripped = HtmlEntities.decode(stripped);
                }
                if (!stripped.isEmpty()) {
                    full.append(stripped);
                }
            }

            String fullText = full.toString().trim();
            if (fullText.isEmpty()) {
                continue;
            }
            lines.add(new LyricsLine(lineStart, lineEnd, fullText, words));
        }

        lines.sort(Comparator.comparingLong(LyricsLine::startTimeMs));
        return lines;
    }

    public QQProvider() {
        // The best song is used even if it does not match well.
        super(0);
    }

    @Override
    public String name() {
        return "QQ";
    }

    @Nullable
    @Override
    protected Lyrics fetchLyrics(JSONObject song) throws Exception {
        JSONObject data = fetchLyricData(song);
        if (data == null) {
            return null;
        }

        final long songId = song.optLong("id");
        String sourceUrl = "https://y.qq.com/n/ryqq/songDetail/" + songId;

        String original = decodeQqLyricPayload(data.optString("lyric", ""));
        String romaPayload = decodeQqLyricPayload(data.optString("roma", ""));
        String transPayload = LyricsRequests.isSimplifiedChinese()
                ? decodeQqLyricPayload(data.optString("trans", ""))
                : "";
        return parseDecodedPayloads(original, romaPayload, transPayload, sourceUrl,
                LyricsRequests.isSimplifiedChinese());
    }

    private record UnwrappedPayload(String text, boolean wasXml) {}

    private static UnwrappedPayload unwrapQrcXml(String payload) {
        Matcher matcher = QRC_XML.matcher(payload);
        return matcher.find()
                ? new UnwrappedPayload(HtmlEntities.decode(matcher.group(1)), true)
                : new UnwrappedPayload(payload, false);
    }

    private static List<LyricsLine> parsePayloadLines(UnwrappedPayload payload,
                                                      boolean allowLrcFallback) {
        List<LyricsLine> parsed = parseQrcFormat(payload.text(), !payload.wasXml());
        if (parsed.isEmpty() && allowLrcFallback) {
            parsed = LRCParser.parseSynced(payload.text(), !payload.wasXml());
        }
        return parsed;
    }

    @Nullable
    static Lyrics parseDecodedPayloads(String originalPayload,
                                       @Nullable String romaPayload,
                                       @Nullable String transPayload,
                                       @Nullable String sourceUrl,
                                       boolean includeSimplifiedChineseTrans) {
        if (originalPayload == null || originalPayload.isEmpty()) {
            return null;
        }
        UnwrappedPayload original = unwrapQrcXml(originalPayload);

        long[] offsetHolder = new long[1];
        List<String> qrcMetadata = parseQrcMetadata(original.text(), offsetHolder);
        long qrcOffsetMs = offsetHolder[0];

        List<LyricsLine> lines = parsePayloadLines(original, true);
        if (lines.isEmpty()) {
            return null;
        }

        if (qrcOffsetMs != 0) {
            lines = LyricsRequests.applyOffset(lines, qrcOffsetMs);
        }

        if (lines.isEmpty()) {
            return null;
        }

        List<LyricsLine> romaLines = null;
        if (romaPayload != null && !romaPayload.isEmpty()) {
            UnwrappedPayload roma = unwrapQrcXml(romaPayload);
            romaLines = parsePayloadLines(roma, false);
            long[] romaOffsetHolder = new long[1];
            parseQrcMetadata(roma.text(), romaOffsetHolder);
            long effectiveRomaOffset = romaOffsetHolder[0] != 0 ? romaOffsetHolder[0] : qrcOffsetMs;
            if (effectiveRomaOffset != 0 && !romaLines.isEmpty()) {
                romaLines = LyricsRequests.applyOffset(romaLines, effectiveRomaOffset);
            }
        }
        List<LyricsLine> romanization = JapaneseMoraSplitter.normalizeMoraSplitLines(
                lines, LyricsMerge.mergeRomanization(lines, romaLines), romaLines);

        // QQ writes this translation itself, in the Chinese the mainland uses.
        Map<String, List<LyricsLine>> translations = null;
        if (includeSimplifiedChineseTrans && transPayload != null && !transPayload.isEmpty()) {
            UnwrappedPayload trans = unwrapQrcXml(transPayload);
            List<LyricsLine> transLines = parsePayloadLines(trans, true);
            transLines.removeIf(line -> "//".equals(line.text().trim()));
            List<LyricsLine> translation = LyricsMerge.mergeRomanization(lines, transLines);
            translations = LyricsMerge.singleLanguageTranslations(
                    translation, LyricsRequests.SIMPLIFIED_CHINESE);
        }

        return new Lyrics(lines, "QQ", true, romanization, translations, null,
                null, qrcMetadata.isEmpty() ? null : qrcMetadata, original.text(), "qrc", sourceUrl,
                null, null);
    }
}
