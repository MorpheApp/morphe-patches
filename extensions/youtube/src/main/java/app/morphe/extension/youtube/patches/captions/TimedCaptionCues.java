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
import java.util.List;
import java.util.TreeMap;
import java.util.TreeSet;

/** Bounded plain-text cue normalization on the media timeline. */
final class TimedCaptionCues {
    static final int MAX_BYTES = 1024 * 1024;
    private static final int MAX_END_MS = Integer.MAX_VALUE - 600_000;
    static final int MAX_CUES = 10_000;
    private static final int MAX_OVERLAP = 8;

    record Timeline(List<Long> starts, List<Long> ends, List<String> text) {}
    record Cue(long start, long end, String text) {}
    private record Edge(int index, boolean starts) {}

    private final List<Cue> cues;

    private TimedCaptionCues(List<Cue> cues) { this.cues = cues; }

    @Nullable
    static TimedCaptionCues fromCues(List<Cue> cues) {
        if (cues.isEmpty() || cues.size() > MAX_CUES) return null;
        for (Cue cue : cues) {
            if (cue.start < 0 || cue.end <= cue.start || cue.end > MAX_END_MS
                    || cue.text.length() > 8192 || cue.text.indexOf('\0') >= 0 || cue.text.trim().isEmpty()) return null;
        }

        // Normalize overlapping cues into disjoint native intervals while retaining source order.
        var edges = new TreeMap<Long, List<Edge>>();
        for (int i = 0; i < cues.size(); i++) {
            Cue cue = cues.get(i);
            edges.computeIfAbsent(cue.start, ignored -> new ArrayList<>()).add(new Edge(i, true));
            edges.computeIfAbsent(cue.end, ignored -> new ArrayList<>()).add(new Edge(i, false));
        }
        var active = new TreeSet<Integer>();
        var intervals = new ArrayList<Cue>();
        long previous = 0;
        long outputCharacters = 0;
        for (var boundary : edges.entrySet()) {
            long next = boundary.getKey();
            if (!active.isEmpty()) {
                var text = new StringBuilder();
                for (int index : active) {
                    if (text.length() != 0) text.append('\n');
                    text.append(cues.get(index).text);
                }
                outputCharacters += text.length();
                if (outputCharacters > MAX_BYTES * 2L) return null;
                intervals.add(new Cue(previous, next, text.toString()));
            }
            for (Edge edge : boundary.getValue()) {
                if (edge.starts) active.add(edge.index);
                else active.remove(edge.index);
            }
            if (active.size() > MAX_OVERLAP) return null;
            previous = next;
        }
        return new TimedCaptionCues(List.copyOf(intervals));
    }

    Timeline timeline() {
        var starts = new ArrayList<Long>();
        var ends = new ArrayList<Long>();
        var text = new ArrayList<String>();
        for (Cue cue : cues) {
            starts.add(cue.start);
            ends.add(cue.end);
            text.add(cue.text);
        }
        return new Timeline(List.copyOf(starts), List.copyOf(ends), List.copyOf(text));
    }
}
