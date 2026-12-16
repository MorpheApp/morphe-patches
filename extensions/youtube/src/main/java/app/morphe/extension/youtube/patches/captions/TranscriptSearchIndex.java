/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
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
import java.util.List;
import java.util.Locale;

/**
 * Parses YouTube {@code json3} timedtext events into a normalized, word-offset-aware search index.
 */
public final class TranscriptSearchIndex {

    /**
     * Maximum extracted caption characters indexed per transcript (512 KiB of text).
     */
    public static final int MAX_INDEXED_CHARS = 512 * 1024;

    /**
     * Maximum number of horizontal seekbar tick bins drawn for a search query.
     */
    public static final int MAX_SEEKBAR_BINS = 200;

    /**
     * Pre-roll subtracted when seeking to a word-timed match so speech is not clipped.
     */
    public static final long WORD_TIME_PREROLL_MS = 400L;

    /**
     * Maximum silence gap between consecutive cues across which a multi-word phrase may match.
     */
    static final long MAX_PHRASE_GAP_MS = 2_500L;

    private static final long DEFAULT_CUE_DURATION_MS = 2_000L;
    private static final char PHRASE_BREAK_SENTINEL = '\0';

    public enum Precision {
        /**
         * Timestamp comes from a word/segment {@code tOffsetMs} in the timedtext stream.
         */
        WORD_TIME,
        /**
         * Timestamp is only the start of the caption line ({@code tStartMs}).
         */
        LINE_START;

        public long seekTargetMs(long hitTimeMs, long cueStartMs) {
            return this == WORD_TIME
                    ? Math.max(0L, hitTimeMs - WORD_TIME_PREROLL_MS)
                    : Math.max(0L, cueStartMs);
        }
    }

    /**
     * A single indexed caption cue and its segment-level timing map.
     */
    public record Cue(
            long startMs,
            long durationMs,
            String text,
            int[] segmentRawStarts,
            long[] segmentTimesMs,
            boolean[] segmentWordTimed
    ) {
        public long timeAtRawOffset(int rawOffset) {
            final int idx = segmentIndexForOffset(rawOffset);
            return idx >= 0 ? segmentTimesMs[idx] : startMs;
        }

        public Precision precisionAtRawOffset(int rawOffset) {
            final int idx = segmentIndexForOffset(rawOffset);
            return idx >= 0 && segmentWordTimed[idx] ? Precision.WORD_TIME : Precision.LINE_START;
        }

        private int segmentIndexForOffset(int rawOffset) {
            if (segmentRawStarts.length == 0) return -1;
            int low = 0;
            int high = segmentRawStarts.length - 1;
            int best = 0;
            while (low <= high) {
                final int mid = (low + high) >>> 1;
                if (segmentRawStarts[mid] <= rawOffset) {
                    best = mid;
                    low = mid + 1;
                } else {
                    high = mid - 1;
                }
            }
            return best;
        }
    }

    /**
     * Raw character span of one matched occurrence across one or more cues.
     */
    public record MatchSpan(
            int startCueIndex,
            int rawStart,
            int endCueIndex,
            int rawEnd
    ) {
    }

    /**
     * A timestamp-grouped transcript match (all occurrences falling within the same displayed second
     * coalesce into one navigable hit with every matched span preserved for multi-highlighting).
     *
     * @param cueIndex     Index of the cue where the first occurrence in this second begins.
     * @param endCueIndex  Index of the cue where the last occurrence in this second ends.
     * @param timeMs       Timestamp of the first matched occurrence in this second.
     * @param cueStartMs   Start timestamp of {@code cueIndex}.
     * @param precision    Whether {@code timeMs} is word-level or line-start-level.
     * @param rawStart     Inclusive start character index of the first occurrence inside {@code cueIndex}.
     * @param rawEnd       Exclusive end character index of the last occurrence inside {@code endCueIndex}.
     * @param spans        All individual matched spans merged into this displayed second (non-empty).
     */
    public record SearchHit(
            int cueIndex,
            int endCueIndex,
            long timeMs,
            long cueStartMs,
            Precision precision,
            int rawStart,
            int rawEnd,
            List<MatchSpan> spans
    ) {
        public SearchHit {
            spans = List.copyOf(spans);
        }

        public boolean isBrowseLine() {
            return spans.isEmpty();
        }

        public int occurrenceCount() {
            return spans.size();
        }

        public long seekTargetMs() {
            return precision.seekTargetMs(timeMs, cueStartMs);
        }
    }

    /**
     * Snippet text centered around a {@link SearchHit}, with one or more highlight intervals inside {@link #text()}.
     */
    public record Snippet(String text, int[] highlightStarts, int[] highlightEnds) {
        public int spanCount() {
            return Math.min(highlightStarts.length, highlightEnds.length);
        }
    }

    /**
     * Coalesced horizontal seekbar marker bins (at most {@link #MAX_SEEKBAR_BINS}).
     */
    public record SeekbarBins(
            int count,
            float[] centerRatios,
            int[] hitCounts,
            int[] primaryHitIndices,
            int activeBin
    ) {
        public static final SeekbarBins EMPTY = new SeekbarBins(
                0, new float[0], new int[0], new int[0], -1);
    }

    private final List<Cue> cues;
    private final boolean truncated;
    private final long truncatedAtMs;
    private final boolean hasWordOffsets;

    private final String normalizedStream;
    private final int[] normToCueIndex;
    private final int[] normToRawStart;
    private final int[] normToRawEnd;
    @Nullable
    private volatile List<SearchHit> cachedAllLines;

    private TranscriptSearchIndex(
            List<Cue> cues,
            boolean truncated,
            long truncatedAtMs,
            boolean hasWordOffsets,
            String normalizedStream,
            int[] normToCueIndex,
            int[] normToRawStart,
            int[] normToRawEnd
    ) {
        this.cues = List.copyOf(cues);
        this.truncated = truncated;
        this.truncatedAtMs = truncatedAtMs;
        this.hasWordOffsets = hasWordOffsets;
        this.normalizedStream = normalizedStream;
        this.normToCueIndex = normToCueIndex;
        this.normToRawStart = normToRawStart;
        this.normToRawEnd = normToRawEnd;
    }

    public List<Cue> cues() {
        return cues;
    }

    public boolean isEmpty() {
        return cues.isEmpty();
    }

    public boolean isTruncated() {
        return truncated;
    }

    /**
     * @return Whole minutes covered before {@link #MAX_INDEXED_CHARS} was reached (at least 1 when truncated).
     */
    public int truncatedMinutes() {
        if (!truncated) return 0;
        return Math.max(1, (int) (truncatedAtMs / 60_000L));
    }

    public boolean hasWordOffsets() {
        return hasWordOffsets;
    }

    /**
     * Returns all transcript lines coalesced by whole display second ({@code startMs / 1000}) for
     * empty-query full-transcript browsing, with empty {@link SearchHit#spans()} (no match highlights).
     */
    public List<SearchHit> allLines() {
        List<SearchHit> existing = cachedAllLines;
        if (existing != null) return existing;
        if (cues.isEmpty()) {
            cachedAllLines = List.of();
            return List.of();
        }

        List<SearchHit> rows = new ArrayList<>(cues.size());
        int groupStartIdx = 0;
        int groupEndIdx = 0;
        Cue first = cues.get(0);
        long groupStartMs = first.startMs;
        long groupSecond = Math.max(0L, groupStartMs / 1000L);

        for (int i = 1, size = cues.size(); i < size; i++) {
            Cue cue = cues.get(i);
            final long sec = Math.max(0L, cue.startMs / 1000L);
            if (sec == groupSecond) {
                groupEndIdx = i;
            } else {
                rows.add(createBrowseRow(groupStartIdx, groupEndIdx, groupStartMs));
                groupStartIdx = i;
                groupEndIdx = i;
                groupStartMs = cue.startMs;
                groupSecond = sec;
            }
        }
        rows.add(createBrowseRow(groupStartIdx, groupEndIdx, groupStartMs));

        List<SearchHit> immutable = List.copyOf(rows);
        cachedAllLines = immutable;
        return immutable;
    }

    private SearchHit createBrowseRow(int startIdx, int endIdx, long startMs) {
        return new SearchHit(startIdx, endIdx, startMs, startMs,
                Precision.LINE_START, 0, cues.get(endIdx).text.length(), List.of());
    }

    /**
     * Returns the full text of {@code hit}'s cue range without search-window cropping.
     */
    public String lineText(SearchHit hit) {
        if (cues.isEmpty()) return "";
        final int firstCueIdx = Math.max(0, Math.min(hit.cueIndex, cues.size() - 1));
        final int lastCueIdx = Math.max(firstCueIdx, Math.min(hit.endCueIndex, cues.size() - 1));
        if (firstCueIdx == lastCueIdx) {
            return cues.get(firstCueIdx).text;
        }
        StringBuilder sb = new StringBuilder();
        for (int c = firstCueIdx; c <= lastCueIdx; c++) {
            if (c > firstCueIdx) sb.append(' ');
            sb.append(cues.get(c).text);
        }
        return sb.toString();
    }

    /**
     * @return Index of the transcript row being spoken at {@code currentVideoTimeMs} (the last row
     *         whose {@code cueStartMs <= currentVideoTimeMs + 250ms}), {@code 0} before the first
     *         row, or {@code -1} if {@code lines} is empty.
     */
    public static int activeLineIndexAtTime(List<SearchHit> lines, long currentVideoTimeMs) {
        if (lines.isEmpty()) return -1;
        final long targetMs = Math.max(0L, currentVideoTimeMs) + 250L;
        int low = 0;
        int high = lines.size() - 1;
        int best = 0;
        while (low <= high) {
            final int mid = (low + high) >>> 1;
            if (lines.get(mid).cueStartMs <= targetMs) {
                best = mid;
                low = mid + 1;
            } else {
                high = mid - 1;
            }
        }
        return best;
    }

    /**
     * Builds a new search index preserving each cue's start time and duration while replacing its
     * text with machine-translated lines (using {@link Precision#LINE_START} since word order
     * differs across languages).
     */
    public TranscriptSearchIndex withTranslatedTexts(List<String> translatedCueTexts) {
        if (cues.isEmpty()) return this;
        List<Cue> translatedCues = new ArrayList<>(cues.size());
        final int givenSize = translatedCueTexts.size();
        for (int i = 0, size = cues.size(); i < size; i++) {
            Cue src = cues.get(i);
            String candidate = i < givenSize ? translatedCueTexts.get(i) : null;
            String cleaned = candidate == null ? "" : collapseLineBreaks(candidate).trim();
            String finalText = cleaned.isEmpty() ? src.text : cleaned;
            translatedCues.add(new Cue(
                    src.startMs,
                    src.durationMs,
                    finalText,
                    new int[]{0},
                    new long[]{src.startMs},
                    new boolean[]{false}
            ));
        }
        return buildIndex(translatedCues, truncated, truncatedAtMs, false);
    }

    public static TranscriptSearchIndex parseJson3Events(@Nullable JSONArray events) {
        return parseJson3Events(events, MAX_INDEXED_CHARS);
    }

    public static TranscriptSearchIndex parseJson3Events(@Nullable JSONArray events, int maxIndexedChars) {
        final int charCap = Math.max(1, maxIndexedChars);
        List<Cue> parsedCues = new ArrayList<>();
        boolean truncated = false;
        long truncatedAtMs = 0L;
        boolean anyWordOffsets = false;
        int totalChars = 0;

        if (events != null) {
            for (int i = 0, length = events.length(); i < length; i++) {
                JSONObject event = events.optJSONObject(i);
                if (event == null) continue;

                JSONArray segments = event.optJSONArray("segs");
                final long startMs = CaptionTrackRequest.readMilliseconds(event, "tStartMs", -1L);
                if (segments == null || startMs < 0L) continue;

                final int segCount = segments.length();
                boolean eventHasExplicitOffset = false;
                for (int j = 0; j < segCount; j++) {
                    JSONObject seg = segments.optJSONObject(j);
                    if (seg != null && seg.has("tOffsetMs") && CaptionTrackRequest.readMilliseconds(seg, "tOffsetMs", -1L) >= 0L) {
                        eventHasExplicitOffset = true;
                        break;
                    }
                }

                StringBuilder rawBuilder = new StringBuilder();
                int[] tmpStarts = new int[Math.max(1, segCount)];
                long[] tmpTimes = new long[Math.max(1, segCount)];
                boolean[] tmpTimed = new boolean[Math.max(1, segCount)];
                int keptSegments = 0;
                boolean pendingSpace = false;

                for (int j = 0; j < segCount; j++) {
                    JSONObject seg = segments.optJSONObject(j);
                    if (seg == null || !(seg.opt("utf8") instanceof String utf8) || utf8.isEmpty()) {
                        continue;
                    }

                    String cleaned = collapseLineBreaks(utf8);
                    final boolean leadingWs = isAsciiWhitespace(cleaned.charAt(0));
                    final boolean trailingWs = isAsciiWhitespace(cleaned.charAt(cleaned.length() - 1));
                    String trimmed = cleaned.trim();
                    if (trimmed.isEmpty()) {
                        if (rawBuilder.length() > 0) pendingSpace = true;
                        continue;
                    }

                    if (rawBuilder.length() > 0 && (pendingSpace || leadingWs)) {
                        rawBuilder.append(' ');
                    }
                    pendingSpace = trailingWs;

                    final int segStartInCue = rawBuilder.length();
                    rawBuilder.append(trimmed);

                    final long offsetMs = seg.has("tOffsetMs")
                            ? CaptionTrackRequest.readMilliseconds(seg, "tOffsetMs", -1L)
                            : -1L;
                    final boolean segTimed;
                    final long segTimeMs;
                    if (offsetMs >= 0L && startMs <= Long.MAX_VALUE - offsetMs) {
                        segTimeMs = startMs + offsetMs;
                        segTimed = true;
                        anyWordOffsets = true;
                    } else if (keptSegments == 0 && eventHasExplicitOffset) {
                        segTimeMs = startMs;
                        segTimed = true;
                        anyWordOffsets = true;
                    } else {
                        segTimeMs = startMs;
                        segTimed = false;
                    }

                    tmpStarts[keptSegments] = segStartInCue;
                    tmpTimes[keptSegments] = segTimeMs;
                    tmpTimed[keptSegments] = segTimed;
                    keptSegments++;
                }

                if (rawBuilder.length() == 0 || keptSegments == 0) {
                    continue;
                }

                if (!parsedCues.isEmpty() && totalChars + rawBuilder.length() > charCap) {
                    truncated = true;
                    truncatedAtMs = startMs;
                    break;
                }

                String cueText;
                if (parsedCues.isEmpty() && rawBuilder.length() > charCap) {
                    cueText = rawBuilder.substring(0, charCap);
                    truncated = true;
                    final long rawDuration = CaptionTrackRequest.readMilliseconds(event, "dDurationMs", DEFAULT_CUE_DURATION_MS);
                    truncatedAtMs = startMs + Math.max(0L, rawDuration);
                    int validSegs = 0;
                    while (validSegs < keptSegments && tmpStarts[validSegs] < charCap) {
                        validSegs++;
                    }
                    keptSegments = Math.max(1, validSegs);
                } else {
                    cueText = rawBuilder.toString();
                }

                long durationMs = CaptionTrackRequest.readMilliseconds(event, "dDurationMs", DEFAULT_CUE_DURATION_MS);
                if (durationMs <= 0L || startMs > Long.MAX_VALUE - durationMs) {
                    durationMs = DEFAULT_CUE_DURATION_MS;
                }
                if (startMs > Long.MAX_VALUE - durationMs) {
                    continue;
                }

                parsedCues.add(new Cue(
                        startMs,
                        durationMs,
                        cueText,
                        Arrays.copyOf(tmpStarts, keptSegments),
                        Arrays.copyOf(tmpTimes, keptSegments),
                        Arrays.copyOf(tmpTimed, keptSegments)
                ));
                totalChars += cueText.length();

                if (truncated) {
                    break;
                }
            }
        }

        return buildIndex(parsedCues, truncated, truncatedAtMs, anyWordOffsets);
    }

    private static TranscriptSearchIndex buildIndex(
            List<Cue> cues,
            boolean truncated,
            long truncatedAtMs,
            boolean hasWordOffsets
    ) {
        if (cues.isEmpty()) {
            return new TranscriptSearchIndex(
                    cues, truncated, truncatedAtMs, hasWordOffsets,
                    "", new int[0], new int[0], new int[0]);
        }

        int estimatedLen = 0;
        for (Cue cue : cues) {
            estimatedLen += cue.text.length() + 2;
        }

        StringBuilder stream = new StringBuilder(estimatedLen);
        IntBuffer cueBuf = new IntBuffer(estimatedLen);
        IntBuffer startBuf = new IntBuffer(estimatedLen);
        IntBuffer endBuf = new IntBuffer(estimatedLen);
        boolean lastWasSpaceOrBreak = true;

        for (int cueIdx = 0, cueCount = cues.size(); cueIdx < cueCount; cueIdx++) {
            Cue cue = cues.get(cueIdx);
            if (cueIdx > 0) {
                Cue prev = cues.get(cueIdx - 1);
                final long prevEndMs = prev.startMs + prev.durationMs;
                final long gapMs = cue.startMs - prevEndMs;
                final char boundary = gapMs > MAX_PHRASE_GAP_MS ? PHRASE_BREAK_SENTINEL : ' ';
                if (boundary == PHRASE_BREAK_SENTINEL) {
                    if (stream.length() > 0 && stream.charAt(stream.length() - 1) == ' ') {
                        stream.setCharAt(stream.length() - 1, PHRASE_BREAK_SENTINEL);
                    } else {
                        stream.append(PHRASE_BREAK_SENTINEL);
                        cueBuf.add(cueIdx);
                        startBuf.add(0);
                        endBuf.add(0);
                    }
                    lastWasSpaceOrBreak = true;
                } else if (!lastWasSpaceOrBreak) {
                    stream.append(' ');
                    cueBuf.add(cueIdx);
                    startBuf.add(0);
                    endBuf.add(0);
                    lastWasSpaceOrBreak = true;
                }
            }

            lastWasSpaceOrBreak = appendNormalizedWithMap(
                    cue.text, cueIdx, stream, cueBuf, startBuf, endBuf, lastWasSpaceOrBreak);
        }

        // Trim trailing space or break sentinel.
        while (stream.length() > 0) {
            final char tail = stream.charAt(stream.length() - 1);
            if (tail == ' ' || tail == PHRASE_BREAK_SENTINEL) {
                stream.setLength(stream.length() - 1);
                cueBuf.pop();
                startBuf.pop();
                endBuf.pop();
            } else {
                break;
            }
        }

        return new TranscriptSearchIndex(
                cues,
                truncated,
                truncatedAtMs,
                hasWordOffsets,
                stream.toString(),
                cueBuf.toArray(),
                startBuf.toArray(),
                endBuf.toArray()
        );
    }

    /**
     * Normalizes {@code query} using the exact same rules as indexed transcript text.
     */
    public static String normalizeQuery(@Nullable String query) {
        if (query == null || query.isEmpty()) return "";
        StringBuilder out = new StringBuilder(query.length());
        appendNormalizedWithMap(query, 0, out, null, null, null, true);
        while (out.length() > 0 && out.charAt(out.length() - 1) == ' ') {
            out.setLength(out.length() - 1);
        }
        return out.toString();
    }

    /**
     * Finds all occurrences of {@code rawQuery} across the transcript and coalesces consecutive
     * occurrences that fall within the same whole second ({@code timeMs / 1000}) into a single
     * {@link SearchHit} with all matched spans preserved.
     */
    public List<SearchHit> search(@Nullable String rawQuery) {
        String query = normalizeQuery(rawQuery);
        if (query.isEmpty() || normalizedStream.isEmpty()) {
            return List.of();
        }

        List<SearchHit> groupedHits = new ArrayList<>();
        final int queryLen = query.length();
        int fromIndex = 0;

        int groupStartCueIdx = -1;
        int groupEndCueIdx = -1;
        long groupTimeMs = 0L;
        long groupDisplaySecond = -1L;
        long groupCueStartMs = 0L;
        Precision groupPrecision = Precision.LINE_START;
        int groupRawStart = 0;
        int groupRawEnd = 0;
        List<MatchSpan> groupSpans = null;

        while (fromIndex <= normalizedStream.length() - queryLen) {
            final int matchStart = normalizedStream.indexOf(query, fromIndex);
            if (matchStart < 0) break;

            final int matchEndInclusive = matchStart + queryLen - 1;
            final int startCueIdx = normToCueIndex[matchStart];
            final int endCueIdx = normToCueIndex[matchEndInclusive];
            final int rawStart = normToRawStart[matchStart];
            final int rawEnd = normToRawEnd[matchEndInclusive];

            Cue startCue = cues.get(startCueIdx);
            final long hitTimeMs = startCue.timeAtRawOffset(rawStart);
            final Precision precision = startCue.precisionAtRawOffset(rawStart);
            final long displaySecond = Math.max(0L, hitTimeMs / 1000L);
            MatchSpan span = new MatchSpan(startCueIdx, rawStart, endCueIdx, rawEnd);

            if (groupSpans != null && displaySecond == groupDisplaySecond && endCueIdx >= groupEndCueIdx) {
                groupEndCueIdx = endCueIdx;
                groupRawEnd = rawEnd;
                groupSpans.add(span);
            } else {
                flushGroupHit(groupedHits, groupSpans, groupStartCueIdx, groupEndCueIdx,
                        groupTimeMs, groupCueStartMs, groupPrecision, groupRawStart, groupRawEnd);
                groupStartCueIdx = startCueIdx;
                groupEndCueIdx = endCueIdx;
                groupTimeMs = hitTimeMs;
                groupDisplaySecond = displaySecond;
                groupCueStartMs = startCue.startMs;
                groupPrecision = precision;
                groupRawStart = rawStart;
                groupRawEnd = rawEnd;
                groupSpans = new ArrayList<>(2);
                groupSpans.add(span);
            }

            fromIndex = matchStart + queryLen;
        }

        flushGroupHit(groupedHits, groupSpans, groupStartCueIdx, groupEndCueIdx,
                groupTimeMs, groupCueStartMs, groupPrecision, groupRawStart, groupRawEnd);

        return groupedHits;
    }

    private static void flushGroupHit(
            List<SearchHit> out,
            @Nullable List<MatchSpan> spans,
            int startCueIdx,
            int endCueIdx,
            long timeMs,
            long cueStartMs,
            Precision precision,
            int rawStart,
            int rawEnd
    ) {
        if (spans != null) {
            out.add(new SearchHit(startCueIdx, endCueIdx, timeMs, cueStartMs, precision, rawStart, rawEnd, spans));
        }
    }

    /**
     * @return Index of the hit at or immediately after {@code currentVideoTimeMs} (with a 1.5s tolerance),
     *         or the last hit if playback is past all hits, or {@code -1} if {@code hits} is empty.
     */
    public static int initialHitIndex(List<SearchHit> hits, long currentVideoTimeMs) {
        if (hits.isEmpty()) return -1;
        final long thresholdMs = Math.max(0L, currentVideoTimeMs - 1_500L);
        for (int i = 0, size = hits.size(); i < size; i++) {
            if (hits.get(i).timeMs >= thresholdMs) {
                return i;
            }
        }
        return hits.size() - 1;
    }

    /**
     * Builds a single-line snippet centered around {@code hit} with highlight bounds for every
     * visible occurrence grouped into {@code hit}.
     */
    public Snippet buildSnippet(SearchHit hit, int maxContextChars) {
        final int context = Math.max(8, maxContextChars);
        final int firstCueIdx = Math.max(0, Math.min(hit.cueIndex, cues.size() - 1));
        final int lastCueIdx = Math.max(firstCueIdx, Math.min(hit.endCueIndex, cues.size() - 1));

        String combinedText;
        int[] cueOffsets = new int[lastCueIdx - firstCueIdx + 1];
        if (firstCueIdx == lastCueIdx) {
            combinedText = cues.get(firstCueIdx).text;
            cueOffsets[0] = 0;
        } else {
            StringBuilder sb = new StringBuilder();
            for (int c = firstCueIdx; c <= lastCueIdx; c++) {
                if (c > firstCueIdx) {
                    sb.append(' ');
                }
                cueOffsets[c - firstCueIdx] = sb.length();
                sb.append(cues.get(c).text);
            }
            combinedText = sb.toString();
        }

        List<MatchSpan> spans = hit.spans();
        final int spanCount = spans.size();
        int[] mappedStarts = new int[spanCount];
        int[] mappedEnds = new int[spanCount];
        int validCount = 0;

        for (int i = 0; i < spanCount; i++) {
            MatchSpan span = spans.get(i);
            if (span.startCueIndex < firstCueIdx || span.startCueIndex > lastCueIdx
                    || span.endCueIndex < span.startCueIndex || span.endCueIndex > lastCueIdx) {
                continue;
            }
            Cue startCue = cues.get(span.startCueIndex);
            Cue endCue = cues.get(span.endCueIndex);
            final int s = cueOffsets[span.startCueIndex - firstCueIdx]
                    + Math.max(0, Math.min(span.rawStart, startCue.text.length()));
            final int e = cueOffsets[span.endCueIndex - firstCueIdx]
                    + Math.max(0, Math.min(span.rawEnd, endCue.text.length()));
            if (e > s) {
                mappedStarts[validCount] = s;
                mappedEnds[validCount] = Math.min(combinedText.length(), e);
                validCount++;
            }
        }

        if (validCount == 0) {
            final int fallbackStart = Math.max(0, Math.min(hit.rawStart, combinedText.length()));
            final int fallbackEnd = Math.max(fallbackStart, Math.min(hit.rawEnd, combinedText.length()));
            mappedStarts = new int[]{fallbackStart};
            mappedEnds = new int[]{fallbackEnd};
            validCount = 1;
        }

        return cropMultiSpanSnippet(combinedText, mappedStarts, mappedEnds, validCount, context);
    }

    private static Snippet cropMultiSpanSnippet(
            String text,
            int[] starts,
            int[] ends,
            int count,
            int contextChars
    ) {
        final int len = text.length();
        final int firstStart = starts[0];
        final int firstEnd = ends[0];
        final int lastEnd = ends[count - 1];

        int winStart = Math.max(0, firstStart - contextChars);
        final int maxWinSpan = Math.max(contextChars * 3, 140);
        int desiredEnd = Math.max(firstEnd + contextChars,
                Math.min(lastEnd + contextChars / 2, winStart + maxWinSpan));
        int winEnd = Math.min(len, desiredEnd);

        // Snap window edges toward nearby word spaces when possible so ASCII words are not sliced mid-letter.
        if (winStart > 0) {
            final int nextSpace = text.indexOf(' ', winStart);
            if (nextSpace >= 0 && nextSpace < firstStart && nextSpace - winStart <= 10) {
                winStart = nextSpace + 1;
            }
        }
        if (winEnd < len) {
            final int minProtectedEnd = lastEnd <= winEnd ? lastEnd : firstEnd;
            final int prevSpace = text.lastIndexOf(' ', winEnd - 1);
            if (prevSpace >= minProtectedEnd && winEnd - prevSpace <= 10) {
                winEnd = prevSpace;
            }
        }

        String prefix = winStart > 0 ? "\u2026" : "";
        String suffix = winEnd < len ? "\u2026" : "";
        String snippet = prefix + text.substring(winStart, winEnd) + suffix;
        final int prefixLen = prefix.length();

        int[] outStarts = new int[count];
        int[] outEnds = new int[count];
        int outCount = 0;
        for (int i = 0; i < count; i++) {
            final int clampedS = Math.max(winStart, starts[i]);
            final int clampedE = Math.min(winEnd, ends[i]);
            if (clampedE > clampedS) {
                outStarts[outCount] = prefixLen + (clampedS - winStart);
                outEnds[outCount] = prefixLen + (clampedE - winStart);
                outCount++;
            }
        }

        if (outCount != count) {
            outStarts = Arrays.copyOf(outStarts, outCount);
            outEnds = Arrays.copyOf(outEnds, outCount);
        }
        return new Snippet(snippet, outStarts, outEnds);
    }

    /**
     * Coalesces {@code hits} into at most {@link #MAX_SEEKBAR_BINS} horizontal seekbar bins.
     */
    public static SeekbarBins buildSeekbarBins(List<SearchHit> hits, long videoLengthMs, int activeHitIndex) {
        if (hits.isEmpty() || videoLengthMs <= 0L) {
            return SeekbarBins.EMPTY;
        }

        int[] binCounts = new int[MAX_SEEKBAR_BINS];
        int[] binFirstHits = new int[MAX_SEEKBAR_BINS];
        Arrays.fill(binFirstHits, -1);
        double[] binRatioSums = new double[MAX_SEEKBAR_BINS];
        int activeBinIndex = -1;

        for (int i = 0, size = hits.size(); i < size; i++) {
            SearchHit hit = hits.get(i);
            final float ratio = Math.max(0f, Math.min(1f, (float) hit.timeMs / (float) videoLengthMs));
            final int bin = Math.min(MAX_SEEKBAR_BINS - 1, Math.max(0, (int) (ratio * MAX_SEEKBAR_BINS)));
            if (binFirstHits[bin] < 0) {
                binFirstHits[bin] = i;
            }
            binCounts[bin]++;
            binRatioSums[bin] += ratio;
            if (i == activeHitIndex) {
                activeBinIndex = bin;
            }
        }

        int nonEmptyCount = 0;
        for (int count : binCounts) {
            if (count > 0) nonEmptyCount++;
        }
        if (nonEmptyCount == 0) {
            return SeekbarBins.EMPTY;
        }

        float[] centers = new float[nonEmptyCount];
        int[] counts = new int[nonEmptyCount];
        int[] primaryHits = new int[nonEmptyCount];
        int activeCompactIndex = -1;
        int outIdx = 0;

        for (int bin = 0; bin < MAX_SEEKBAR_BINS; bin++) {
            if (binCounts[bin] == 0) continue;
            centers[outIdx] = (float) (binRatioSums[bin] / binCounts[bin]);
            counts[outIdx] = binCounts[bin];
            primaryHits[outIdx] = binFirstHits[bin];
            if (bin == activeBinIndex) {
                activeCompactIndex = outIdx;
            }
            outIdx++;
        }

        return new SeekbarBins(nonEmptyCount, centers, counts, primaryHits, activeCompactIndex);
    }

    /**
     * Appends normalized characters of {@code raw} to {@code out} while recording raw character offsets.
     * Uses NFKC first so fullwidth forms and halfwidth katakana with voiced dakuten compose cleanly
     * without stripping Japanese dakuten, then strips Latin/Greek/Cyrillic combining accents.
     */
    private static boolean appendNormalizedWithMap(
            String raw,
            int cueIndex,
            StringBuilder out,
            @Nullable IntBuffer cueBuf,
            @Nullable IntBuffer startBuf,
            @Nullable IntBuffer endBuf,
            boolean lastWasSpace
    ) {
        final int length = raw.length();
        int i = 0;
        while (i < length) {
            final int rawStart = i;
            final int cp = raw.codePointAt(i);
            i += Character.charCount(cp);

            // Combine halfwidth katakana + voiced/semi-voiced sound mark (FF9E / FF9F) and
            // stacked combining marks before NFKC so e.g. 'ｶ' + 'ﾞ' normalizes into single 'ガ'.
            while (i < length) {
                final int nextCp = raw.codePointAt(i);
                if (nextCp == 0xFF9E || nextCp == 0xFF9F
                        || Character.getType(nextCp) == Character.NON_SPACING_MARK) {
                    i += Character.charCount(nextCp);
                } else {
                    break;
                }
            }
            final int rawEnd = i;

            String token = normalizeCluster(raw.substring(rawStart, rawEnd));
            for (int t = 0, tLen = token.length(); t < tLen; t++) {
                final char ch = token.charAt(t);
                if (ch == ' ') {
                    if (!lastWasSpace) {
                        out.append(' ');
                        if (cueBuf != null) {
                            cueBuf.add(cueIndex);
                            startBuf.add(rawStart);
                            endBuf.add(rawEnd);
                        }
                        lastWasSpace = true;
                    }
                } else {
                    out.append(ch);
                    if (cueBuf != null) {
                        cueBuf.add(cueIndex);
                        startBuf.add(rawStart);
                        endBuf.add(rawEnd);
                    }
                    lastWasSpace = false;
                }
            }
        }
        return lastWasSpace;
    }

    private static String normalizeCluster(String cluster) {
        String nfkc = Normalizer.normalize(cluster, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT)
                .replace("\u0307", "") // Combining dot above from Turkish capital I.
                .replace('\u0131', 'i') // Turkish dotless i.
                .replace("\u00DF", "ss"); // German sharp s.

        StringBuilder res = new StringBuilder(nfkc.length());
        int idx = 0;
        while (idx < nfkc.length()) {
            final int cp = nfkc.codePointAt(idx);
            idx += Character.charCount(cp);

            if (cp == '\'' || cp == '\u2019' || cp == '\u2018') {
                res.append('\'');
                continue;
            }
            if (cp == '+' || cp == '#') {
                res.append((char) cp);
                continue;
            }

            if (isAccentFoldableLatin(cp)) {
                String nfd = Normalizer.normalize(new String(Character.toChars(cp)), Normalizer.Form.NFD);
                for (int k = 0; k < nfd.length(); ) {
                    final int dcp = nfd.codePointAt(k);
                    k += Character.charCount(dcp);
                    if (Character.getType(dcp) != Character.NON_SPACING_MARK) {
                        res.appendCodePoint(dcp);
                    }
                }
                continue;
            }

            if (Character.isLetterOrDigit(cp)) {
                res.appendCodePoint(cp);
            } else {
                res.append(' ');
            }
        }
        return res.toString();
    }

    private static boolean isAccentFoldableLatin(int cp) {
        return (cp >= 0x00C0 && cp <= 0x024F) || (cp >= 0x1E00 && cp <= 0x1EFF);
    }

    private static String collapseLineBreaks(String s) {
        return s.replace("\r\n", " ").replace('\r', ' ').replace('\n', ' ');
    }

    private static boolean isAsciiWhitespace(char c) {
        return c <= ' ';
    }

    private static final class IntBuffer {
        private int[] data;
        private int size;

        IntBuffer(int initialCapacity) {
            data = new int[Math.max(16, initialCapacity)];
        }

        void add(int value) {
            if (size == data.length) {
                data = Arrays.copyOf(data, data.length * 2);
            }
            data[size++] = value;
        }

        void pop() {
            if (size > 0) size--;
        }

        int[] toArray() {
            return Arrays.copyOf(data, size);
        }
    }
}
