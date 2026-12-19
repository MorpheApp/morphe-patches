/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Bounded plain-text cue normalization on the media timeline. */
final class TimedCaptionCues {
    static final int MAX_BYTES = 1024 * 1024;
    private static final int MAX_END_MS = Integer.MAX_VALUE - 600_000;
    static final int MAX_CUES = 10_000;
    private static final int MAX_OVERLAP = 8;

    // High word: nonnegative millisecond. Low word: end before start, then input ordinal.
    private static final long START_EDGE = 1L << 31;

    final List<CaptionInterval.Text> intervals;

    private TimedCaptionCues(List<CaptionInterval.Text> intervals) { this.intervals = intervals; }

    @Nullable
    static TimedCaptionCues fromCues(List<CaptionInterval.Text> cues) {
        if (cues.isEmpty() || cues.size() > MAX_CUES) return null;
        boolean ordered = true;
        long previousEnd = 0;
        long inputCharacters = 0;
        for (CaptionInterval.Text cue : cues) {
            if (cue.start() < 0 || cue.end() <= cue.start() || cue.end() > MAX_END_MS
                    || cue.text().length() > 8192 || cue.text().indexOf('\0') >= 0 || cue.text().trim().isEmpty()) return null;
            if (cue.start() < previousEnd) ordered = false;
            previousEnd = cue.end();
            inputCharacters += cue.text().length();
        }
        // Every input cue appears at least once in the normalized output.
        if (inputCharacters > MAX_BYTES * 2L) return null;
        if (ordered) return new TimedCaptionCues(List.copyOf(cues));

        return normalizeOverlaps(cues);
    }

    @Nullable
    private static TimedCaptionCues normalizeOverlaps(List<CaptionInterval.Text> cues) {
        long[] edges = new long[cues.size() * 2];
        for (int i = 0; i < cues.size(); i++) {
            CaptionInterval.Text cue = cues.get(i);
            edges[2 * i] = (cue.start() << Integer.SIZE) | START_EDGE | i;
            edges[2 * i + 1] = (cue.end() << Integer.SIZE) | i;
        }
        Arrays.sort(edges);
        int[] active = new int[MAX_OVERLAP];
        int count = 0;
        var intervals = new ArrayList<CaptionInterval.Text>();
        long previous = 0;
        long outputCharacters = 0;
        for (int i = 0; i < edges.length;) {
            final long time = edges[i] >>> Integer.SIZE;
            if (count > 0) {
                String text = cues.get(active[0]).text();
                if (count > 1) {
                    var joined = new StringBuilder(text);
                    for (int j = 1; j < count; j++) joined.append('\n').append(cues.get(active[j]).text());
                    text = joined.toString();
                }
                outputCharacters += text.length();
                if (outputCharacters > MAX_BYTES * 2L) return null;
                intervals.add(new CaptionInterval.Text(previous, time, text));
            }
            do {
                final long edge = edges[i++];
                final int ordinal = (int) (edge & Integer.MAX_VALUE);
                int slot = Arrays.binarySearch(active, 0, count, ordinal);
                if ((edge & START_EDGE) != 0) {
                    if (count == MAX_OVERLAP) return null;
                    slot = -slot - 1;
                    System.arraycopy(active, slot, active, slot + 1, count - slot);
                    active[slot] = ordinal;
                    count++;
                } else {
                    // Input validation ensures every end closes an already active cue.
                    count--;
                    System.arraycopy(active, slot + 1, active, slot, count - slot);
                }
            } while (i < edges.length && (edges[i] >>> Integer.SIZE) == time);
            previous = time;
        }
        return new TimedCaptionCues(List.copyOf(intervals));
    }

    /** Index of the active [start, end) interval, or -1 during a gap. */
    int cueAt(long millis) {
        return CaptionInterval.indexAt(intervals, millis);
    }
}
