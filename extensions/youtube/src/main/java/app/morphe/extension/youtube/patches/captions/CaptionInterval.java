/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/4149
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import java.util.List;

/** A source rendition occupies [start, end) in host media milliseconds. Lists are ordered and disjoint. */
interface CaptionInterval {
    long start();
    long end();
    String text();

    record Text(long start, long end, String text) implements CaptionInterval {}

    static int firstEndingAfter(List<? extends CaptionInterval> cues, long time) {
        int low = 0, high = cues.size();
        while (low < high) {
            final int mid = (low + high) >>> 1;
            if (cues.get(mid).end() <= time) low = mid + 1;
            else high = mid;
        }
        return low;
    }

    static int indexAt(List<? extends CaptionInterval> cues, long time) {
        final int index = firstEndingAfter(cues, time);
        return index < cues.size() && cues.get(index).start() <= time ? index : -1;
    }
}
