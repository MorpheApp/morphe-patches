/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2269
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.music.patches.lyrics.model.LyricsBracketSplitter;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.Word;
import app.morphe.extension.music.patches.lyrics.romanizers.CjkWordGroups;
import app.morphe.extension.music.patches.lyrics.romanizers.ScriptDetector;

/**
 * Turns a line's words into the timings the karaoke pass lights, matching each word back to the
 * text that is drawn. Works on plain lyrics models, so it stays free of any view or span.
 */
final class LyricsWordTimingCalc {

    private LyricsWordTimingCalc() {
    }

    static List<WordTiming> computeWordTimings(List<LyricsLine> lines, int index,
                                               boolean splitWordlessLine) {
        LyricsLine line = lines.get(index);
        String lineText = LyricsTextUtils.displayLineText(line);
        // A lone word with furigana stays whole, so its reading sits over all of it. Any other
        // lone word (including unspaced CJK/Katakana like "グッバイ" as well as "Goodbye") is swept
        // by character across its own span whenever that word carries a real duration.
        if (!LyricsReadingCalc.hasAnyRuby(line)
                && !hasMultipleSpacedTokens(lineText)
                && line.words().size() == 1
                && line.words().get(0).endMs() > line.words().get(0).startMs()) {
            Word singleWord = line.words().get(0);
            long rangeStart = singleWord.startMs() >= 0 ? singleWord.startMs() : line.startTimeMs();
            long rangeEnd = singleWord.endMs() > rangeStart ? singleWord.endMs() : line.endTimeMs();
            if (rangeEnd <= rangeStart) {
                rangeEnd = index + 1 < lines.size()
                        ? lines.get(index + 1).startTimeMs()
                        : LyricsLine.NO_TIME;
            }
            if (rangeStart >= 0 && rangeEnd > rangeStart) {
                List<WordTiming> synthesized =
                        LyricsWordBoundaries.synthesizeLineChars(lineText, rangeStart, rangeEnd);
                if (!synthesized.isEmpty()) {
                    return withWordGroups(lineText, synthesized);
                }
            }
        } else if (!line.hasWords()) {
            final boolean songWordSynced = songHasWordTimings(lines);
            if (songWordSynced || splitWordlessLine) {
                // In a word-synced song (e.g. Enhanced LRC / TTML where a single-word line
                // omitted inner word tags), synthesize real sweep timings across the line's span.
                final long lineStart = line.startTimeMs();
                final boolean explicitEnd = line.endTimeMs() > lineStart;
                long lineEnd = explicitEnd ? line.endTimeMs()
                        : index + 1 < lines.size() ? lines.get(index + 1).startTimeMs()
                          : LyricsLine.NO_TIME;
                if (songWordSynced && !explicitEnd && lineStart >= 0 && lineEnd > lineStart) {
                    int cpCount = Math.max(1, lineText.codePointCount(0, lineText.length()));
                    long maxInferredDur = Math.max(1800L, cpCount * 350L);
                    lineEnd = Math.min(lineEnd, lineStart + maxInferredDur);
                }
                if (lineStart >= 0 && lineEnd > lineStart) {
                    List<WordTiming> synthesized = songWordSynced
                            ? (!hasMultipleSpacedTokens(lineText)
                                    ? LyricsWordBoundaries.synthesizeLineChars(lineText, lineStart, lineEnd)
                                    : LyricsWordBoundaries.synthesizeLineWords(lineText, lineStart, lineEnd, false))
                            : LyricsWordBoundaries.synthesizeLineWords(lineText, lineStart, lineEnd);
                    if (!synthesized.isEmpty()) {
                        return withWordGroups(lineText, synthesized);
                    }
                } else if (splitWordlessLine && lineStart <= 0) {
                    // Plain text has no timing; a dummy range lets the per-syllable
                    // romaji align under each character.
                    List<WordTiming> synthesized = LyricsWordBoundaries.synthesizeLineWords(lineText, 0, 1);
                    if (!synthesized.isEmpty()) {
                        return withWordGroups(lineText, synthesized);
                    }
                }
            }
        }
        return withWordGroups(lineText, computeWordTimingsFromWords(line));
    }

    /** The source's words are no boundaries, since a KRC word is only a syllable. */
    private static List<WordTiming> withWordGroups(String lineText, List<WordTiming> timings) {
        if (timings.isEmpty()) {
            return timings;
        }
        final int[] dictionaryGroups = CjkWordGroups.forLine(lineText);
        final boolean dictionary = dictionaryGroups != null;
        // ICU breaks supply word ids for scripts without a dictionary; stepped styles need them.
        final int[] groups = dictionary ? dictionaryGroups : groupsFromBoundaries(lineText);
        if (groups == null) {
            return timings;
        }
        List<WordTiming> grouped = new ArrayList<>(timings.size());
        for (WordTiming timing : timings) {
            final int start = Math.max(0, Math.min(groups.length, timing.start()));
            final int end = Math.max(start, Math.min(groups.length, timing.end()));
            int maxGroup = -1;
            for (int i = start; i < end; i++) {
                if (groups[i] > maxGroup) {
                    maxGroup = groups[i];
                }
            }
            int[] votes = maxGroup >= 0 ? new int[maxGroup + 1] : null;
            boolean han = false;
            for (int i = start; i < end; i++) {
                if (i < lineText.length() && ScriptDetector.isHan(lineText.charAt(i))) {
                    han = true;
                }
                int g = groups[i];
                if (g >= 0 && votes != null) {
                    votes[g]++;
                }
            }
            // Keep the majority word id: -1 would collapse the whole line into one word in stepped modes.
            int bestGroup = -1;
            int bestVotes = 0;
            if (votes != null) {
                for (int g = 0; g < votes.length; g++) {
                    if (votes[g] > bestVotes) {
                        bestVotes = votes[g];
                        bestGroup = g;
                    }
                }
            }
            // Prefer dictionary groups; keep the source id when ICU could not place the timing.
            final int wordGroup = bestGroup >= 0 ? bestGroup
                    : (dictionary ? (han ? timing.wordGroup() : -1) : timing.wordGroup());
            grouped.add(new WordTiming(
                    timing.start(), timing.end(), timing.startMs(), timing.endMs(),
                    timing.romaji(), timing.hasTrailingSpace(), timing.ruby(), timing.averaged(),
                    wordGroup));
        }
        return grouped;
    }

    /** One word id per character from ICU word breaks, or null when the line has no words. */
    @Nullable
    private static int[] groupsFromBoundaries(String lineText) {
        if (lineText.isEmpty()) return null;
        final int[] bounds = LyricsWordBoundaries.wordBoundaries(lineText);
        final int[] groups = new int[lineText.length()];
        Arrays.fill(groups, -1);
        int group = 0;
        for (int i = 0; i + 1 < bounds.length; i++) {
            final int start = Math.max(0, Math.min(lineText.length(), bounds[i]));
            final int end = Math.max(start, Math.min(lineText.length(), bounds[i + 1]));
            if (!LyricsWordBoundaries.isWord(lineText, start, end)) continue;
            for (int j = start; j < end; j++) {
                groups[j] = group;
            }
            group++;
        }
        return group > 0 ? groups : null;
    }

    static boolean songHasWordTimings(List<LyricsLine> lines) {
        if (lines == null || lines.isEmpty()) {
            return false;
        }
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).hasWordTimings()) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasMultipleSpacedTokens(String text) {
        if (text == null) {
            return false;
        }
        String trimmed = text.trim();
        for (int i = 0; i < trimmed.length(); i++) {
            if (Character.isWhitespace(trimmed.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    /** The line's own word timings, with any text they leave out lit along with its neighbours. */
    static List<WordTiming> computeWordTimingsFromWords(LyricsLine line) {
        final boolean singleTimedWord = line.words().size() == 1
                && line.words().get(0).startMs() >= 0
                && line.words().get(0).endMs() > line.words().get(0).startMs();
        final boolean hasRealTimings = line.hasWordTimings() || singleTimedWord;
        if (!hasRealTimings && !LyricsReadingCalc.hasAnyRuby(line)) {
            return Collections.emptyList();
        }

        List<WordTiming> timings = new ArrayList<>(line.words().size() + 2);
        String text = LyricsTextUtils.displayLineText(line);
        final int textLength = text.length();
        if (textLength == 0) {
            return Collections.emptyList();
        }

        // The drawn text of a background vocal has lost its brackets, so its words lose them too.
        final boolean secondary = LyricsTextUtils.isSecondaryLine(line);
        // Ruby on a plain-text line has no real timing; all its timings are averaged.
        final boolean averaged = !hasRealTimings;
        int offset = 0;
        for (int wi = 0; wi < line.words().size(); wi++) {
            Word word = line.words().get(wi);
            String rawWordText = secondary
                    ? LyricsBracketSplitter.stripAllBrackets(word.text()) : word.text();
            String trimmed = rawWordText.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            final boolean wordTrailingSpace = word.endsWithSpace() || rawWordText.endsWith(" ");
            String rawRom = word.romaji();
            if (rawRom != null && secondary) {
                rawRom = LyricsBracketSplitter.stripAllBrackets(rawRom);
            }

            final long wStart = hasRealTimings ? word.startMs() : LyricsLine.NO_TIME;
            final long wEnd = hasRealTimings ? word.endMs() : LyricsLine.NO_TIME;

            // A timing covering several words is shared out between them by length.
            if (trimmed.indexOf(' ') >= 0) {
                String[] parts = trimmed.split("\\s+");
                String[] romParts = (rawRom != null && !rawRom.trim().isEmpty())
                        ? rawRom.trim().split("\\s+") : null;
                int totalChars = 0;
                for (String p : parts) {
                    totalChars += p.length();
                }
                totalChars = Math.max(1, totalChars);
                final long totalDur = Math.max(1L, wEnd - wStart);
                long curStartMs = wStart;

                for (int pi = 0; pi < parts.length; pi++) {
                    String part = parts[pi];
                    if (part.isEmpty()) {
                        continue;
                    }
                    final boolean isLast = (pi == parts.length - 1);
                    final long partDur = (totalDur * part.length()) / totalChars;
                    final long partEndMs = !hasRealTimings ? LyricsLine.NO_TIME
                            : (isLast ? Math.max(curStartMs + 1L, wEnd) : curStartMs + Math.max(1L, partDur));
                    String partRom = (romParts != null && romParts.length == parts.length)
                            ? romParts[pi] : null;
                    offset = appendMatchedWordTiming(
                            timings, text, textLength, offset, part, wordToken(part),
                            hasRealTimings ? curStartMs : LyricsLine.NO_TIME, partEndMs,
                            partRom, !isLast || wordTrailingSpace, word.ruby(), averaged, wi);
                    curStartMs = partEndMs;
                }
            } else {
                offset = appendMatchedWordTiming(
                        timings, text, textLength, offset, trimmed, wordToken(trimmed),
                        wStart, wEnd, rawRom, wordTrailingSpace, word.ruby(), averaged, wi);
            }
        }

        // Text after the last timed word, such as closing punctuation, is lit after it.
        if (hasRealTimings && offset < textLength && !timings.isEmpty()) {
            fillUntimedGap(timings, text, textLength, offset, textLength,
                    timings.get(timings.size() - 1).endMs(),
                    Math.max(line.endTimeMs(), timings.get(timings.size() - 1).endMs() + 200L));
        }

        // Word timings from source are kept with their original durations without clamping
        // so overlapping vocals / held notes do not cut short prematurely.
        return timings;
    }

    static int findToken(String text, int offset, String token) {
        int start = text.indexOf(token, offset);
        return start < 0 ? LyricsTextUtils.indexOfIgnoreCase(text, token, offset) : start;
    }

    /** A source may wrap a word the line draws bare. */
    static String wordToken(String word) {
        int start = 0;
        int end = word.length();
        while (start < end && isSurroundingMark(word.charAt(start))) {
            start++;
        }
        while (end > start && isSurroundingMark(word.charAt(end - 1))) {
            end--;
        }
        return start == end ? word : word.substring(start, end);
    }

    static boolean isSurroundingMark(char c) {
        return Character.isWhitespace(c)
                || c == '"' || c == '\'' || c == '“' || c == '”' || c == '‘' || c == '’'
                || c == '(' || c == ')' || c == '[' || c == ']'
                || c == '（' || c == '）' || c == '【' || c == '】';
    }

    /** {@return wordStart, span end, word end} */
    static int[] wordHit(String text, int textLength, int start, String token) {
        final int spanEnd = Math.min(start + token.length(), textLength);
        int wordStart = start;
        while (wordStart < spanEnd && isSurroundingMark(text.charAt(wordStart))) {
            wordStart++;
        }
        int wordEnd = spanEnd;
        while (wordEnd > wordStart && isSurroundingMark(text.charAt(wordEnd - 1))) {
            wordEnd--;
        }
        return new int[]{wordStart, spanEnd, wordEnd};
    }

    /** {@return the hit, or -1 when it is not there or only within a longer word} */
    static int usableHit(String text, int textLength, int offset, String token,
                         boolean wordTrailingSpace) {
        int firstStart = findToken(text, offset, token);
        if (firstStart < 0) {
            return -1;
        }
        int nextCharOffset = Math.max(0, offset);
        while (nextCharOffset < textLength && isSurroundingMark(text.charAt(nextCharOffset))) {
            nextCharOffset++;
        }
        if (firstStart <= nextCharOffset) {
            final int[] hit = wordHit(text, textLength, firstStart, token);
            final int wordEnd = hit[2];
            final boolean nextCont = wordEnd < textLength && LyricsWordBoundaries.isWordContinuation(text.charAt(wordEnd));
            if (!wordTrailingSpace || !nextCont) {
                return firstStart;
            }
        }
        int searchFrom = offset;
        int firstWordStartCandidate = -1;
        while (searchFrom < textLength) {
            int start = findToken(text, searchFrom, token);
            if (start < 0) {
                break;
            }
            final int[] hit = wordHit(text, textLength, start, token);
            final int wordStart = hit[0];
            final int wordEnd = hit[2];
            if (wordEnd <= wordStart) {
                return start;
            }
            final boolean prevCont = wordStart > 0 && LyricsWordBoundaries.isWordContinuation(text.charAt(wordStart - 1));
            final boolean nextCont = wordEnd < textLength && LyricsWordBoundaries.isWordContinuation(text.charAt(wordEnd));
            if (!prevCont && !nextCont) {
                return start;
            }
            if (!prevCont && firstWordStartCandidate < 0) {
                firstWordStartCandidate = start;
            }
            searchFrom = start + 1;
        }
        if (!wordTrailingSpace && firstWordStartCandidate >= 0) {
            return firstWordStartCandidate;
        }
        return -1;
    }

    static int appendMatchedWordTiming(
            List<WordTiming> timings,
            String text,
            int textLength,
            int offset,
            String token,
            String bareToken,
            long startMs,
            long endMs,
            @Nullable String rom,
            boolean wordTrailingSpace,
            @Nullable String ruby,
            boolean averaged) {
        return appendMatchedWordTiming(timings, text, textLength, offset, token, bareToken,
                startMs, endMs, rom, wordTrailingSpace, ruby, averaged, -1);
    }

    static int appendMatchedWordTiming(
            List<WordTiming> timings,
            String text,
            int textLength,
            int offset,
            String token,
            String bareToken,
            long startMs,
            long endMs,
            @Nullable String rom,
            boolean wordTrailingSpace,
            @Nullable String ruby,
            boolean averaged, int wordGroup) {
        // The drawn line may hold the word's marks elsewhere, hence the bare word to fall back on.
        int start = usableHit(text, textLength, offset, token, wordTrailingSpace);
        String matched = token;
        if (start < 0 && !token.equals(bareToken)) {
            start = usableHit(text, textLength, offset, bareToken, wordTrailingSpace);
            matched = bareToken;
        }
        if (start < 0) {
            // Left where it was, so words after an unmatched one can still be found.
            return offset;
        }
        final int[] hit = wordHit(text, textLength, start, matched);
        final int wordStart = hit[0];
        final int spanEnd = hit[1];
        final int wordEnd = hit[2];
        final boolean hasTiming = startMs != LyricsLine.NO_TIME && endMs != LyricsLine.NO_TIME;
        final long timedStart = hasTiming ? startMs : LyricsLine.NO_TIME;
        final long timedEnd = hasTiming ? Math.max(endMs, startMs + 1L) : LyricsLine.NO_TIME;
        if (hasTiming && start > offset) {
            final long gapStartMs = timings.isEmpty()
                    ? Math.max(0L, timedStart - 150L)
                    : timings.get(timings.size() - 1).endMs();
            fillUntimedGap(timings, text, textLength, offset, start, gapStartMs, timedStart);
        }
        if (spanEnd <= start) {
            return offset;
        }
        if (hasTiming && start < wordStart) {
            appendMarksTiming(timings, text, textLength, start, wordStart, timedStart, averaged);
        }
        if (wordEnd > wordStart) {
            final boolean trailSpace = wordTrailingSpace
                    || (wordEnd < textLength && Character.isWhitespace(text.charAt(wordEnd)));
            timings.add(new WordTiming(wordStart, wordEnd, timedStart, timedEnd, rom, trailSpace, ruby, averaged, wordGroup));
        } else if (hasTiming) {
            appendMarksTiming(timings, text, textLength, wordStart, spanEnd, timedStart, averaged);
        }
        if (hasTiming && wordEnd < spanEnd) {
            appendMarksTiming(timings, text, textLength, wordEnd, spanEnd, timedEnd, averaged);
        }
        return spanEnd;
    }

    /** A share of the word's own time would put a reading on syllable marks it never held. */
    static void appendMarksTiming(List<WordTiming> timings, String text, int textLength,
                                  int start, int end, long atMs, boolean averaged) {
        if (start >= end) {
            return;
        }
        final boolean trailSpace = end < textLength && Character.isWhitespace(text.charAt(end));
        timings.add(new WordTiming(start, end, atMs, atMs + 1L, null, trailSpace, null, averaged));
    }

    static void fillUntimedGap(
            List<WordTiming> timings,
            String text,
            int textLength,
            int gapStart,
            int gapEnd,
            long startMs,
            long endMs) {
        String gap = text.substring(gapStart, gapEnd);
        if (gap.trim().isEmpty()) {
            if (!timings.isEmpty() && gap.indexOf(' ') >= 0) {
                final int lastIdx = timings.size() - 1;
                WordTiming prev = timings.get(lastIdx);
                if (!prev.hasTrailingSpace()) {
                    timings.set(lastIdx, new WordTiming(
                            prev.start(), prev.end(), prev.startMs(), prev.endMs(), prev.romaji(),
                            true, prev.ruby(), prev.averaged()));
                }
            }
            return;
        }

        int[] gapBounds = LyricsWordBoundaries.wordBoundaries(gap);
        List<int[]> spans = new ArrayList<>(2);
        for (int i = 0; i + 1 < gapBounds.length; i++) {
            if (LyricsWordBoundaries.isWord(gap, gapBounds[i], gapBounds[i + 1])) {
                spans.add(new int[]{gapStart + gapBounds[i], gapStart + gapBounds[i + 1]});
            }
        }
        if (spans.isEmpty()) {
            return;
        }

        final long safeStart = Math.max(0L, startMs);
        final long safeEnd = Math.max(safeStart + spans.size(), endMs);
        final long dur = safeEnd - safeStart;
        for (int idx = 0; idx < spans.size(); idx++) {
            int[] sp = spans.get(idx);
            String tok = text.substring(sp[0], sp[1]);
            if (!timings.isEmpty() && LyricsWordBoundaries.isPurePunctuation(tok)) {
                final int lastIdx = timings.size() - 1;
                WordTiming prev = timings.get(lastIdx);
                if (prev.end() == sp[0]) {
                    final boolean trail = sp[1] < textLength && Character.isWhitespace(text.charAt(sp[1]));
                    timings.set(lastIdx, new WordTiming(
                            prev.start(), sp[1], prev.startMs(), prev.endMs(), prev.romaji(), trail, prev.ruby(), prev.averaged()));
                    continue;
                }
            }
            final long wStart = safeStart + (dur * idx) / spans.size();
            final long wEnd = safeStart + (dur * (idx + 1)) / spans.size();
            final boolean trail = sp[1] < textLength && Character.isWhitespace(text.charAt(sp[1]));
            timings.add(new WordTiming(sp[0], sp[1], wStart, Math.max(wEnd, wStart + 1L), null, trail, true));
        }
    }
}
