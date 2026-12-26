/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2269
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.model;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import app.morphe.extension.music.patches.lyrics.romanizers.ScriptDetector;
import app.morphe.extension.music.patches.lyrics.utils.TextTrim;
import app.morphe.extension.shared.Utils;

public final class LyricsBracketSplitter {

    private static final LyricsLine BLANK = new LyricsLine(LyricsLine.NO_TIME, "");

    private static final Pattern NOT_SUNG_RUN = Pattern.compile(
            "(?i)\\s*(?:x\\s*\\d+|\\d+\\s*x|repeat|chorus|verse|pre\\s*chorus|post\\s*chorus)\\s*");

    private LyricsBracketSplitter() {
    }

    public static Lyrics apply(Lyrics lyrics) {
        return apply(lyrics, false);
    }

    public static Lyrics apply(Lyrics lyrics, boolean preserveBrackets) {
        if (lyrics == null || lyrics.isEmpty()) {
            return lyrics;
        }

        List<LyricsLine> lines = lyrics.lines();
        final int count = lines.size();
        int[] room = new int[count];
        int extra = 0;
        for (int i = 0; i < count; i++) {
            room[i] = cut(lines, i, preserveBrackets) == null ? 1 : 2;
            extra += room[i] - 1;
        }
        if (extra == 0) {
            return lyrics;
        }

        List<LyricsLine> split = new ArrayList<>(count + extra);
        for (int i = 0; i < count; i++) {
            Cut cut = cut(lines, i, preserveBrackets);
            if (cut == null) {
                split.add(lines.get(i));
            } else {
                split.add(cut.sung());
                split.add(cut.background());
            }
        }

        return new Lyrics(split, lyrics.providerName(), lyrics.synced(),
                widen(lyrics.romanization(), count, room),
                widen(lyrics.translations(), count, room),
                widen(lyrics.romanizations(), count, room),
                lyrics.songwriters(), lyrics.credits(), lyrics.rawFormat(),
                lyrics.formatType(), lyrics.sourceUrl(), lyrics.about(), lyrics.agentNames());
    }

    /** Reading brackets on top of a stated split would put two background lines under one sung line. */
    @Nullable
    private static Cut cut(List<LyricsLine> lines, int index, boolean preserveBrackets) {
        LyricsLine line = lines.get(index);
        if (line.isBG() || line.text().trim().isEmpty()) {
            return null;
        }
        if (index + 1 < lines.size() && lines.get(index + 1).isBG()) {
            return null;
        }
        return line.hasWords() ? cutWordTimed(line, preserveBrackets) : cutLineTimed(line, preserveBrackets);
    }

    @Nullable
    private static Cut cutWordTimed(LyricsLine line, boolean preserveBrackets) {
        String text = line.text();
        List<Word> words = line.words();
        // The renderer reads the words back out of the line text, so the two have to cover the
        // same characters for the offsets below to mean anything.
        if (lengthOf(words) != text.length()) {
            return null;
        }

        Run head = headRun(text);
        Run tail = tailRun(text);
        if (head == null && tail == null) {
            return null;
        }
        final int sungFrom = head == null ? 0 : head.close() + 1;
        final int sungTo = tail == null ? text.length() : tail.open();
        if (sungFrom >= sungTo || !sung(text.substring(sungFrom, sungTo))
                || (head != null && !sung(text.substring(head.open(), head.close() + 1)))
                || (tail != null && !sung(text.substring(tail.open(), tail.close() + 1)))) {
            return null;
        }

        List<Word> sung = new ArrayList<>(words.size());
        List<Word> background = new ArrayList<>(words.size());
        int offset = 0;
        for (Word word : words) {
            final int from = offset;
            final int to = offset + word.text().length();
            offset = to;

            final int inSung = Math.max(0, Math.min(to, sungTo) - Math.max(from, sungFrom));
            int inBackground = 0;
            if (head != null) {
                inBackground += Math.max(0, Math.min(to, head.close() + 1) - from);
            }
            if (tail != null) {
                inBackground += Math.max(0, to - Math.max(from, tail.open()));
            }

            if (inSung == 0 && inBackground == 0) {
                continue;
            }
            // Halving a straddling word would cost it its timing, so it goes whole to the bigger side.
            if (inSung > inBackground || (inSung == inBackground && inSung > 0)) {
                sung.add(word);
            } else {
                background.add(word);
            }
        }

        return finish(line, sung, background, preserveBrackets);
    }

    /** Both halves keep the line's one timing, there being none to divide. */
    @Nullable
    private static Cut cutLineTimed(LyricsLine line, boolean preserveBrackets) {
        String text = line.text();

        Run head = headRun(text);
        Run tail = tailRun(text);
        if (head == null && tail == null) {
            return null;
        }

        final int sungFrom = head == null ? 0 : head.close() + 1;
        final int sungTo = tail == null ? text.length() : tail.open();
        if (sungFrom >= sungTo) {
            return null;
        }

        StringBuilder inner = new StringBuilder();
        appendRun(inner, text, head, false);
        appendRun(inner, text, tail, false);
        if (!sung(inner.toString())) {
            return null;
        }

        String backgroundText;
        if (preserveBrackets) {
            StringBuilder display = new StringBuilder();
            appendRun(display, text, head, true);
            appendRun(display, text, tail, true);
            backgroundText = display.toString();
        } else {
            backgroundText = inner.toString();
        }
        return finishText(line, text.substring(sungFrom, sungTo), backgroundText);
    }

    private static void appendRun(StringBuilder sb, String text, @Nullable Run run,
                                  boolean includeBrackets) {
        if (run == null) {
            return;
        }
        if (Utils.isNotEmpty(sb)) {
            sb.append(' ');
        }
        int from = includeBrackets ? run.open() : run.open() + 1;
        int to = includeBrackets ? run.close() + 1 : run.close();
        sb.append(text, from, to);
    }

    @Nullable
    private static Cut finish(LyricsLine line, List<Word> sung, List<Word> background,
                              boolean preserveBrackets) {
        if (sung.isEmpty() || background.isEmpty()) {
            return null;
        }
        List<Word> trimmed = trimWords(sung, true);
        List<Word> keptBackground = trimWords(background, !preserveBrackets);
        String sungText = textOf(trimmed);
        String backgroundText = textOf(keptBackground);
        if (sungText.trim().isEmpty() || backgroundText.trim().isEmpty()) {
            return null;
        }
        return new Cut(plain(line, sungText, trimmed, false),
                plain(line, backgroundText, keptBackground, true));
    }

    @Nullable
    private static Cut finishText(LyricsLine line, String sungText, String backgroundText) {
        String kept = sungText.trim();
        String keptBackground = backgroundText.trim();
        if (kept.isEmpty() || keptBackground.isEmpty()) {
            return null;
        }
        return new Cut(plain(line, kept, List.of(), false),
                plain(line, keptBackground, List.of(), true));
    }

    private static LyricsLine plain(LyricsLine line, String text, List<Word> words, boolean isBG) {
        return new LyricsLine(line.startTimeMs(), line.endTimeMs(), text, words,
                line.agentId(), line.isDuet(), isBG, line.songPart());
    }

    /** Whitespace goes first and last too, or a bracket touching the text is never reached. */
    private static List<Word> trimWords(List<Word> words, boolean stripBrackets) {
        List<Word> out = new ArrayList<>(words.size());
        for (int i = 0; i < words.size(); i++) {
            String body = words.get(i).text();
            if (i == 0) {
                body = TextTrim.stripLeading(body);
                while (stripBrackets && !body.isEmpty() && isOpen(body.charAt(0))) {
                    body = TextTrim.stripLeading(body.substring(1));
                }
            }
            if (i == words.size() - 1) {
                body = TextTrim.stripTrailing(body);
                while (stripBrackets && !body.isEmpty() && isClose(body.charAt(body.length() - 1))) {
                    body = TextTrim.stripTrailing(body.substring(0, body.length() - 1));
                }
            }
            if (body.isEmpty()) {
                continue;
            }
            Word word = words.get(i);
            out.add(word.withText(body).withEndsWithSpace(body.endsWith(" ")));
        }
        return out;
    }

    /**
     * A run running straight into a word is not a vocal of its own, unless the script has no
     * spaces between words.
     */
    @Nullable
    private static Run headRun(String text) {
        int open = 0;
        while (open < text.length() && Character.isWhitespace(text.charAt(open))) {
            open++;
        }
        if (open >= text.length() || !isOpen(text.charAt(open))) {
            return null;
        }
        Run run = match(text, open, text.length(), true);
        if (run == null) {
            return null;
        }
        final int after = run.close() + 1;
        return isWide(text.charAt(run.open()))
                || after == text.length()
                || Character.isWhitespace(text.charAt(after))
                || ScriptDetector.isUnspacedCodePoint(text.codePointAt(after)) ? run : null;
    }

    @Nullable
    private static Run tailRun(String text) {
        int close = text.length();
        while (close > 0 && Character.isWhitespace(text.charAt(close - 1))) {
            close--;
        }
        if (close == 0 || !isClose(text.charAt(close - 1))) {
            return null;
        }
        Run run = match(text, close - 1, 0, false);
        if (run == null) {
            return null;
        }
        return isWide(text.charAt(run.open()))
                || run.open() == 0
                || Character.isWhitespace(text.charAt(run.open() - 1))
                || ScriptDetector.isUnspacedCodePoint(text.codePointBefore(run.open())) ? run : null;
    }

    /** A full-width bracket stands on a cell of its own, so it needs no space around it. */
    private static boolean isWide(char c) {
        return c == '（' || c == '）';
    }

    /** Nesting is counted so an inner bracket does not close the run early; "(oh]" is a no run at all. */
    @Nullable
    private static Run match(String text, int from, int toward, boolean forward) {
        final char first = text.charAt(from);
        final char opener = forward ? first : openerOf(first);
        final char closer = forward ? closerOf(first) : first;
        // Scanning back starts on the closing bracket, so that one is the deeper side.
        final char deeper = forward ? opener : closer;
        final char shallower = forward ? closer : opener;
        final int step = forward ? 1 : -1;
        int depth = 0;
        for (int i = from; i != toward; i += step) {
            final char c = text.charAt(i);
            if (c == deeper) {
                depth++;
            } else if (c == shallower) {
                depth--;
                if (depth == 0) {
                    return forward ? new Run(from, i) : new Run(i, from);
                }
            }
        }
        return null;
    }

    /** Round brackets only: a square bracket or a brace is far more likely to be quoting. */
    public static boolean isOpen(char c) {
        return closerOf(c) != 0;
    }

    public static boolean isClose(char c) {
        return openerOf(c) != 0;
    }

    public static char closerOf(char open) {
        return switch (open) {
            case '(' -> ')';
            case '（' -> '）';
            default -> 0;
        };
    }

    private static char openerOf(char close) {
        return switch (close) {
            case ')' -> '(';
            case '）' -> '（';
            default -> 0;
        };
    }

    /** A repeat count or section name is bracketed too, but it is not sung. */
    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private static boolean sung(String text) {
        if (text == null) {
            return false;
        }
        String body = text.trim();
        if (body.isEmpty() || NOT_SUNG_RUN.matcher(body).matches()) {
            return false;
        }
        for (int i = 0; i < body.length(); i++) {
            if (Character.isLetter(body.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static String textOf(List<Word> words) {
        StringBuilder text = new StringBuilder();
        for (Word word : words) {
            text.append(word.text());
        }
        return text.toString();
    }

    private static int lengthOf(List<Word> words) {
        int total = 0;
        for (Word word : words) {
            total += word.text().length();
        }
        return total;
    }

    /**
     * A track written against other lines stays as it is: shorter than the lyrics is the mismatch
     * the readers already check for before trusting one.
     */
    @Nullable
    private static List<LyricsLine> widen(@Nullable List<LyricsLine> aligned, int count,
                                          int[] room) {
        if (aligned == null || aligned.isEmpty() || aligned.size() != count) {
            return aligned;
        }
        List<LyricsLine> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            out.add(aligned.get(i));
            for (int slot = 1; slot < room[i]; slot++) {
                out.add(BLANK);
            }
        }
        return out;
    }

    @Nullable
    private static Map<String, List<LyricsLine>> widen(@Nullable Map<String, List<LyricsLine>> tracks,
                                                       int count, int[] room) {
        if (tracks == null || tracks.isEmpty()) {
            return tracks;
        }
        Map<String, List<LyricsLine>> out = new HashMap<>(2 * tracks.size());
        for (Map.Entry<String, List<LyricsLine>> entry : tracks.entrySet()) {
            out.put(entry.getKey(), widen(entry.getValue(), count, room));
        }
        return out;
    }

    /** Lenticular brackets hold a title or credit tag, never a vocal. */
    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    public static boolean hasTagBrackets(String text) {
        return text.indexOf('【') >= 0 || text.indexOf('】') >= 0;
    }

    /** A whole line in round brackets, which is how a background vocal is usually written. */
    public static boolean isBracketedVocal(@Nullable String text) {
        return text != null && !hasTagBrackets(text) && hasBalancedOuterBrackets(text);
    }

    public static boolean hasBalancedOuterBrackets(@Nullable String text) {
        if (text == null) {
            return false;
        }
        String trimmed = text.trim();
        if (trimmed.length() < 2) {
            return false;
        }
        final char first = trimmed.charAt(0);
        if (!isOpen(first)) {
            return false;
        }
        Run matched = match(trimmed, 0, trimmed.length(), true);
        return matched != null && matched.close() == trimmed.length() - 1;
    }

    public static String stripOuterBrackets(@Nullable String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String trimmed = text.trim();
        while (trimmed.length() >= 2 && hasBalancedOuterBrackets(trimmed)) {
            trimmed = trimmed.substring(1, trimmed.length() - 1).trim();
        }
        return trimmed;
    }

    public static String stripAllBrackets(@Nullable String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            final char c = text.charAt(i);
            if (!isOpen(c) && !isClose(c)) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * Wraps {@code derivedText} with the same outer bracket pair ({@code ()} or {@code （）}) as
     * {@code backgroundLineText} when {@code backgroundLineText} has balanced outer brackets and
     * {@code derivedText} is not already bracketed.
     */
    @Nullable
    public static String matchOuterBrackets(@Nullable String derivedText,
                                            @Nullable String backgroundLineText) {
        if (derivedText == null) {
            return null;
        }
        String trimmedDerived = derivedText.trim();
        if (trimmedDerived.isEmpty() || !isBracketedVocal(backgroundLineText)
                || hasBalancedOuterBrackets(trimmedDerived)) {
            return derivedText;
        }
        String trimmedSource = backgroundLineText.trim();
        char open = trimmedSource.charAt(0);
        char close = closerOf(open);
        if (close == 0) {
            return derivedText;
        }
        return open + trimmedDerived + close;
    }

    private record Run(int open, int close) {
    }

    private record Cut(LyricsLine sung, LyricsLine background) {
    }
}
