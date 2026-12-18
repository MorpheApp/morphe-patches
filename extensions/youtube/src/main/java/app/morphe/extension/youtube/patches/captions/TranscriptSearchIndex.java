/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6567
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Transcript text that can be searched without regard to case, accents and punctuation,
 * and that knows the time of each word if the caption track has it.
 */
final class TranscriptSearchIndex {

    /**
     * Characters indexed at most. Longer transcripts are cut off.
     */
    static final int MAX_INDEXED_CHARS = 512 * 1024;

    static final int MAX_SEEKBAR_BINS = 200;

    /**
     * Time a seek starts before a word, so its start is not cut off.
     */
    private static final long WORD_TIME_PREROLL_MS = 400;

    /**
     * Longest silence between two cues that a phrase can match across.
     */
    private static final long MAX_PHRASE_GAP_MS = 2_500;

    /**
     * A match this long before the current video time is still the first match to select.
     */
    private static final long INITIAL_HIT_TOLERANCE_MS = 1_500;

    private static final long DEFAULT_CUE_DURATION_MS = 2_000;

    /**
     * Separates cues in the normalized text that a phrase cannot match across. Never part of a query.
     */
    private static final char PHRASE_BREAK = '\0';

    /**
     * Time of a segment that has no time of its own.
     */
    private static final long NO_WORD_TIME = -1;

    enum Precision {
        WORD_TIME,
        /**
         * Only the time of the caption line is known.
         */
        LINE_START
    }

    /**
     * A caption line.
     *
     * @param segmentStarts Index in the text where each segment starts, usually one segment for each word.
     * @param segmentTimes  Time of each segment, or {@link #NO_WORD_TIME}.
     */
    record Cue(long startMs, long durationMs, String text, int[] segmentStarts, long[] segmentTimes) {
        private long wordTimeAt(int textIndex) {
            int segment = Arrays.binarySearch(segmentStarts, textIndex);
            if (segment < 0) segment = -segment - 2;
            return segment < 0 ? NO_WORD_TIME : segmentTimes[segment];
        }
    }

    /**
     * One occurrence of the query, which can start and end in different cues.
     *
     * @param start Index in the text of the start cue.
     * @param end   Exclusive index in the text of the end cue.
     */
    record MatchSpan(int startCueIndex, int start, int endCueIndex, int end) {
    }

    /**
     * A row of the result list. Occurrences that start in the same second are one hit.
     *
     * @param timeMs Time of the first occurrence.
     * @param spans  Occurrences, or empty for a transcript line that is listed without a search.
     */
    record SearchHit(int cueIndex, int endCueIndex, long timeMs, Precision precision, List<MatchSpan> spans) {
        boolean isBrowseLine() {
            return spans.isEmpty();
        }

        int occurrenceCount() {
            return spans.size();
        }

        long seekTargetMs() {
            return precision == Precision.WORD_TIME ? Math.max(0, timeMs - WORD_TIME_PREROLL_MS) : timeMs;
        }
    }

    /**
     * Text around the occurrences of a hit, with the range of each occurrence that is inside the text.
     */
    record Snippet(String text, int[] highlightStarts, int[] highlightEnds) {
        int spanCount() {
            return highlightStarts.length;
        }
    }

    /**
     * Hits grouped into at most {@link #MAX_SEEKBAR_BINS} positions of the seekbar, in order of time.
     *
     * @param centerRatios    Average position of the hits, from 0 to 1.
     * @param firstHitIndices Index of the first hit in each bin.
     */
    record SeekbarBins(float[] centerRatios, int[] hitCounts, int[] firstHitIndices) {
        static final SeekbarBins EMPTY = new SeekbarBins(new float[0], new int[0], new int[0]);

        /**
         * @param hits Hits in order of time.
         */
        static SeekbarBins create(List<SearchHit> hits, long videoLengthMs) {
            if (hits.isEmpty() || videoLengthMs <= 0) return EMPTY;

            float[] ratioSums = new float[MAX_SEEKBAR_BINS];
            int[] hitCounts = new int[MAX_SEEKBAR_BINS];
            int[] firstHitIndices = new int[MAX_SEEKBAR_BINS];
            int count = 0;
            int lastPosition = -1;
            for (int i = 0, size = hits.size(); i < size; i++) {
                final float ratio = positionRatio(hits.get(i), videoLengthMs);
                final int position = Math.min((int) (ratio * MAX_SEEKBAR_BINS), MAX_SEEKBAR_BINS - 1);
                if (position != lastPosition) {
                    lastPosition = position;
                    firstHitIndices[count++] = i;
                }
                ratioSums[count - 1] += ratio;
                hitCounts[count - 1]++;
            }

            float[] centerRatios = new float[count];
            for (int i = 0; i < count; i++) {
                centerRatios[i] = ratioSums[i] / hitCounts[i];
            }
            return new SeekbarBins(centerRatios, Arrays.copyOf(hitCounts, count), Arrays.copyOf(firstHitIndices, count));
        }

        /**
         * @return Position of the hit on the seekbar, from 0 to 1.
         */
        static float positionRatio(SearchHit hit, long videoLengthMs) {
            return Math.min(1f, (float) hit.timeMs / videoLengthMs);
        }

        int count() {
            return centerRatios.length;
        }

        /**
         * @return Index of the bin with the hit, or -1 if the hit index is -1.
         */
        int binOfHit(int hitIndex) {
            int bin = count() - 1;
            while (bin >= 0 && firstHitIndices[bin] > hitIndex) bin--;
            return bin;
        }
    }

    private final List<Cue> cues;
    private final NormalizedText normalizedText = new NormalizedText();
    private final List<SearchHit> allLines = new ArrayList<>();

    /**
     * Start of the first cue that was cut off, or -1 if the transcript is complete.
     */
    private final long truncatedAtMs;

    private TranscriptSearchIndex(List<Cue> cues, long truncatedAtMs) {
        this.cues = cues;
        this.truncatedAtMs = truncatedAtMs;

        for (int i = 0, size = cues.size(); i < size; i++) {
            Cue cue = cues.get(i);
            if (i > 0) {
                Cue previous = cues.get(i - 1);
                if (cue.startMs - (previous.startMs + previous.durationMs) > MAX_PHRASE_GAP_MS) {
                    normalizedText.appendPhraseBreak();
                } else if (needsSpaceBetween(previous.text, cue.text)) {
                    normalizedText.append(' ', i, 0, 0);
                }
            }
            normalizedText.append(cue.text, i);

            // Lines that start in the same second are one row, the same as search hits.
            SearchHit lastLine = allLines.isEmpty() ? null : allLines.get(allLines.size() - 1);
            final boolean sameSecond = lastLine != null && lastLine.timeMs / 1000 == cue.startMs / 1000;
            SearchHit line = new SearchHit(sameSecond ? lastLine.cueIndex : i, i,
                    sameSecond ? lastLine.timeMs : cue.startMs, Precision.LINE_START, List.of());
            if (sameSecond) {
                allLines.set(allLines.size() - 1, line);
            } else {
                allLines.add(line);
            }
        }
    }

    /**
     * @param events Events of a {@code json3} caption track.
     */
    static TranscriptSearchIndex parse(@Nullable JSONArray events) {
        return parse(events, MAX_INDEXED_CHARS);
    }

    static TranscriptSearchIndex parse(@Nullable JSONArray events, int maxIndexedChars) {
        List<Cue> cues = new ArrayList<>();
        int totalChars = 0;
        for (int i = 0, length = events == null ? 0 : events.length(); i < length; i++) {
            JSONObject event = events.optJSONObject(i);
            Cue cue = event == null ? null : parseCue(event);
            if (cue == null) continue;

            totalChars += cue.text.length();
            if (totalChars > maxIndexedChars) {
                return new TranscriptSearchIndex(cues, cue.startMs);
            }
            cues.add(cue);
        }
        return new TranscriptSearchIndex(cues, -1);
    }

    /**
     * @return The cue, or null if the event has no text.
     */
    @Nullable
    private static Cue parseCue(JSONObject event) {
        JSONArray segments = event.optJSONArray("segs");
        final long startMs = CaptionTrackRequest.readMilliseconds(event, "tStartMs", -1);
        if (segments == null || startMs < 0) return null;

        final int segmentsLength = segments.length();
        StringBuilder text = new StringBuilder();
        int[] starts = new int[segmentsLength];
        long[] times = new long[segmentsLength];
        int count = 0;
        boolean hasWordTimes = false;
        boolean pendingSpace = false;

        for (int i = 0; i < segmentsLength; i++) {
            JSONObject segment = segments.optJSONObject(i);
            if (segment == null || !(segment.opt("utf8") instanceof String value)) continue;

            // Collapse whitespace and line breaks, also between the segments.
            int start = -1;
            for (int j = 0, valueLength = value.length(); j < valueLength; j++) {
                final char ch = value.charAt(j);
                if (ch <= ' ') {
                    pendingSpace = text.length() > 0;
                    continue;
                }
                if (pendingSpace) {
                    text.append(' ');
                    pendingSpace = false;
                }
                if (start < 0) start = text.length();
                text.append(ch);
            }
            if (start < 0) continue;

            final long offsetMs = CaptionTrackRequest.readMilliseconds(segment, "tOffsetMs", -1);
            starts[count] = start;
            times[count] = offsetMs < 0 ? NO_WORD_TIME : startMs + offsetMs;
            hasWordTimes |= offsetMs >= 0;
            count++;
        }
        if (count == 0) return null;

        // The first word has no offset if the other words have one.
        if (hasWordTimes && times[0] == NO_WORD_TIME) times[0] = startMs;

        final long durationMs = CaptionTrackRequest.readMilliseconds(event, "dDurationMs", 0);
        return new Cue(startMs, durationMs > 0 ? durationMs : DEFAULT_CUE_DURATION_MS, text.toString(),
                Arrays.copyOf(starts, count), Arrays.copyOf(times, count));
    }

    /**
     * @param translatedTexts Translation of each cue.
     * @return Index of the translation, without word times because the word order can differ.
     */
    TranscriptSearchIndex withTranslatedTexts(List<String> translatedTexts) {
        List<Cue> translatedCues = new ArrayList<>(cues.size());
        for (int i = 0, size = cues.size(); i < size; i++) {
            Cue cue = cues.get(i);
            String text = translatedTexts.get(i).replaceAll("\\s+", " ").trim();
            translatedCues.add(new Cue(cue.startMs, cue.durationMs, text.isEmpty() ? cue.text : text,
                    new int[0], new long[0]));
        }
        return new TranscriptSearchIndex(translatedCues, truncatedAtMs);
    }

    List<Cue> cues() {
        return cues;
    }

    boolean isEmpty() {
        return cues.isEmpty();
    }

    boolean isTruncated() {
        return truncatedAtMs >= 0;
    }

    /**
     * @return Minutes of the video that are indexed, if the transcript is truncated.
     */
    int truncatedMinutes() {
        return Math.max(1, (int) (truncatedAtMs / 60_000));
    }

    /**
     * @return All transcript lines as rows without occurrences.
     */
    List<SearchHit> allLines() {
        return allLines;
    }

    /**
     * @return Text of all cues of a hit.
     */
    String lineText(SearchHit hit) {
        return joinCues(hit, new int[hit.endCueIndex - hit.cueIndex + 1]);
    }

    /**
     * @param cueOffsets Set to the index in the joined text where each cue starts.
     */
    private String joinCues(SearchHit hit, int[] cueOffsets) {
        StringBuilder text = new StringBuilder();
        Cue previous = null;
        for (int i = 0; i < cueOffsets.length; i++) {
            Cue cue = cues.get(hit.cueIndex + i);
            if (previous != null && needsSpaceBetween(previous.text, cue.text)) {
                text.append(' ');
            }
            cueOffsets[i] = text.length();
            text.append(cue.text);
            previous = cue;
        }
        return text.toString();
    }

    private static boolean needsSpaceBetween(String previous, String next) {
        final int last = previous.codePointBefore(previous.length());
        final int first = next.codePointAt(0);
        final boolean lastNoSpace = isNoSpaceScript(last);
        final boolean firstNoSpace = isNoSpaceScript(first);
        if (lastNoSpace && firstNoSpace) return false;
        return !(lastNoSpace && isNoSpaceNeighbor(first) || firstNoSpace && isNoSpaceNeighbor(last));
    }

    private static boolean isNoSpaceScript(int codePoint) {
        if (codePoint == '\u30FC') return true;
        return switch (Character.UnicodeScript.of(codePoint)) {
            case HAN, HIRAGANA, KATAKANA, THAI, LAO, MYANMAR, KHMER -> true;
            default -> false;
        };
    }

    private static boolean isNoSpaceNeighbor(int codePoint) {
        if (Character.isDigit(codePoint)) return true;
        Character.UnicodeBlock block = Character.UnicodeBlock.of(codePoint);
        return block == Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION
                || block == Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS;
    }

    /**
     * @return Hits in order of time, or empty if the query has no letters or digits.
     */
    List<SearchHit> search(String query) {
        NormalizedText normalizedQuery = new NormalizedText();
        normalizedQuery.append(query, 0);
        // A space before the query is never added, but one after it can be.
        String text = normalizedQuery.chars.toString().trim();
        if (text.isEmpty()) return List.of();

        List<SearchHit> hits = new ArrayList<>();
        final int length = text.length();
        for (int index = normalizedText.chars.indexOf(text); index >= 0;
             index = normalizedText.chars.indexOf(text, index + length)) {
            final int last = index + length - 1;
            final int startCueIndex = normalizedText.cueIndex(index);
            final int start = normalizedText.rawStart(index);
            final int endCueIndex = normalizedText.cueIndex(last);
            MatchSpan span = new MatchSpan(startCueIndex, start, endCueIndex, normalizedText.rawEnd(last));

            Cue cue = cues.get(startCueIndex);
            final long wordTimeMs = cue.wordTimeAt(start);
            final long timeMs = wordTimeMs == NO_WORD_TIME ? cue.startMs : wordTimeMs;

            SearchHit lastHit = hits.isEmpty() ? null : hits.get(hits.size() - 1);
            if (lastHit != null && lastHit.timeMs / 1000 == timeMs / 1000) {
                lastHit.spans.add(span);
                hits.set(hits.size() - 1, new SearchHit(lastHit.cueIndex, endCueIndex,
                        lastHit.timeMs, lastHit.precision, lastHit.spans));
            } else {
                List<MatchSpan> spans = new ArrayList<>(1);
                spans.add(span);
                hits.add(new SearchHit(startCueIndex, endCueIndex, timeMs,
                        wordTimeMs == NO_WORD_TIME ? Precision.LINE_START : Precision.WORD_TIME, spans));
            }
        }
        // The words of cues that are shown at the same time can overlap.
        hits.sort(Comparator.comparingLong(SearchHit::timeMs));
        return hits;
    }

    /**
     * @param hits Hits or lines in order of time.
     * @return Index of the last hit that starts at the time or before it, or 0 if all hits are
     *         after it, or -1 if there are no hits.
     */
    static int indexAtTime(List<SearchHit> hits, long timeMs) {
        int low = 0;
        int high = hits.size() - 1;
        int index = Math.min(0, high);
        while (low <= high) {
            final int middle = (low + high) >>> 1;
            if (hits.get(middle).timeMs <= timeMs) {
                index = middle;
                low = middle + 1;
            } else {
                high = middle - 1;
            }
        }
        return index;
    }

    /**
     * @return Index of the hit closest to the time, or -1 if there are no hits.
     */
    static int closestHitIndex(List<SearchHit> hits, long timeMs) {
        final int index = indexAtTime(hits, timeMs);
        return index >= 0 && index < hits.size() - 1
                && hits.get(index + 1).timeMs - timeMs < Math.abs(timeMs - hits.get(index).timeMs) ? index + 1 : index;
    }

    /**
     * @return Index of the hit to select for a new search, which is the next hit of the video,
     *         or the last hit if all hits are before the video time, or -1 if there are no hits.
     */
    static int initialHitIndex(List<SearchHit> hits, long videoTimeMs) {
        final long timeMs = videoTimeMs - INITIAL_HIT_TOLERANCE_MS;
        final int index = indexAtTime(hits, timeMs);
        return index >= 0 && index < hits.size() - 1 && hits.get(index).timeMs < timeMs ? index + 1 : index;
    }

    /**
     * @param contextChars Characters to keep before the first occurrence and after the last one.
     */
    Snippet buildSnippet(SearchHit hit, int contextChars) {
        int[] cueOffsets = new int[hit.endCueIndex - hit.cueIndex + 1];
        String text = joinCues(hit, cueOffsets);

        final int count = hit.spans.size();
        int[] starts = new int[count];
        int[] ends = new int[count];
        for (int i = 0; i < count; i++) {
            MatchSpan span = hit.spans.get(i);
            starts[i] = cueOffsets[span.startCueIndex - hit.cueIndex] + span.start;
            ends[i] = cueOffsets[span.endCueIndex - hit.cueIndex] + span.end;
        }
        return cropSnippet(text, starts, ends, contextChars);
    }

    private static Snippet cropSnippet(String text, int[] starts, int[] ends, int contextChars) {
        // Largest distance to a space to crop at, so words are not cut. Some languages have no spaces.
        final int maxSpaceDistance = 10;
        final int minMaxLength = 140;
        final int firstStart = starts[0];
        final int firstEnd = ends[0];
        final int lastEnd = ends[ends.length - 1];

        int cropStart = Math.max(0, firstStart - contextChars);
        int cropEnd = Math.min(text.length(), Math.max(firstEnd + contextChars, Math.min(
                lastEnd + contextChars / 2, cropStart + Math.max(contextChars * 3, minMaxLength))));
        if (cropStart > 0) {
            final int space = text.indexOf(' ', cropStart);
            if (space >= 0 && space < firstStart && space - cropStart <= maxSpaceDistance) {
                cropStart = space + 1;
            }
        }
        if (cropEnd < text.length()) {
            final int space = text.lastIndexOf(' ', cropEnd - 1);
            if (space >= (lastEnd <= cropEnd ? lastEnd : firstEnd) && cropEnd - space <= maxSpaceDistance) {
                cropEnd = space;
            }
        }

        String prefix = cropStart > 0 ? "…" : "";
        String suffix = cropEnd < text.length() ? "…" : "";
        final int offset = prefix.length() - cropStart;
        int count = 0;
        while (count < starts.length && starts[count] < cropEnd) {
            ends[count] = Math.min(ends[count], cropEnd) + offset;
            starts[count] += offset;
            count++;
        }
        return new Snippet(prefix + text.substring(cropStart, cropEnd) + suffix,
                Arrays.copyOf(starts, count), Arrays.copyOf(ends, count));
    }

    /**
     * Text without case, accents of Latin letters and punctuation, where each character knows the
     * text it came from. The normalized text can be shorter or longer than its source.
     */
    private static final class NormalizedText {
        private static final int ORIGIN_SIZE = 3;

        final StringBuilder chars = new StringBuilder();
        /**
         * Cue index, start index and exclusive end index in the cue for each character.
         */
        private int[] origins = new int[64 * ORIGIN_SIZE];

        int cueIndex(int index) {
            return origins[index * ORIGIN_SIZE];
        }

        int rawStart(int index) {
            return origins[index * ORIGIN_SIZE + 1];
        }

        int rawEnd(int index) {
            return origins[index * ORIGIN_SIZE + 2];
        }

        void append(char ch, int cueIndex, int rawStart, int rawEnd) {
            final int length = chars.length();
            if (ch == ' ') {
                if (length == 0) return;
                final char previous = chars.charAt(length - 1);
                if (previous == ' ' || previous == PHRASE_BREAK) return;
            }
            final int origin = length * ORIGIN_SIZE;
            if (origin == origins.length) origins = Arrays.copyOf(origins, 2 * origin);
            origins[origin] = cueIndex;
            origins[origin + 1] = rawStart;
            origins[origin + 2] = rawEnd;
            chars.append(ch);
        }

        void appendPhraseBreak() {
            final int length = chars.length();
            if (length > 0 && chars.charAt(length - 1) == ' ') {
                chars.setCharAt(length - 1, PHRASE_BREAK);
            } else {
                append(PHRASE_BREAK, 0, 0, 0);
            }
        }

        void append(String raw, int cueIndex) {
            for (int i = 0, length = raw.length(); i < length; ) {
                final int start = i;
                i += Character.charCount(raw.codePointAt(i));
                // Keep marks with their letter, so they are composed the same in all sources.
                while (i < length) {
                    final int codePoint = raw.codePointAt(i);
                    if (!isCombiningMark(codePoint) && codePoint != 'ﾞ' && codePoint != 'ﾟ') break;
                    i += Character.charCount(codePoint);
                }

                final char first = raw.charAt(start);
                if (first < 0x80 && i - start == 1) {
                    append(isSearchable(first) ? Character.toLowerCase(first) : ' ', cueIndex, start, i);
                } else {
                    String normalized = normalizeLetter(raw.substring(start, i));
                    for (int j = 0, size = normalized.length(); j < size; j++) {
                        append(normalized.charAt(j), cueIndex, start, i);
                    }
                }
            }
        }

        /**
         * @param letter Letter with its combining marks.
         */
        private static String normalizeLetter(String letter) {
            String text = Normalizer.normalize(letter, Normalizer.Form.NFKC)
                    .toLowerCase(Locale.ROOT)
                    .replace('’', '\'')
                    .replace('‘', '\'')
                    .replace('ı', 'i')
                    .replace("ß", "ss");
            // The marks of other scripts are kept, because they change the letter,
            // such as the voiced marks of Japanese or the vowels of Hindi.
            final boolean removeMarks = Character.UnicodeScript.of(text.codePointAt(0)) == Character.UnicodeScript.LATIN;
            if (removeMarks) text = Normalizer.normalize(text, Normalizer.Form.NFD);

            StringBuilder result = new StringBuilder(text.length());
            for (int i = 0, textLength = text.length(); i < textLength; ) {
                final int codePoint = text.codePointAt(i);
                i += Character.charCount(codePoint);
                if (isCombiningMark(codePoint)) {
                    // Not after a symbol, such as the variation selector of an emoji.
                    final int length = result.length();
                    if (!removeMarks && length > 0 && result.charAt(length - 1) != ' ') {
                        result.appendCodePoint(codePoint);
                    }
                } else if (isSearchable(codePoint)) {
                    result.appendCodePoint(codePoint);
                } else {
                    result.append(' ');
                }
            }
            return result.toString();
        }

        private static boolean isSearchable(int codePoint) {
            // Plus and hash tell C++ and C# from C.
            return Character.isLetterOrDigit(codePoint)
                    || codePoint == '\'' || codePoint == '+' || codePoint == '#';
        }

        private static boolean isCombiningMark(int codePoint) {
            final int type = Character.getType(codePoint);
            return type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK;
        }
    }
}
