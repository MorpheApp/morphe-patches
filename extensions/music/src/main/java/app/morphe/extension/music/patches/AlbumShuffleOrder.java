/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class AlbumShuffleOrder {
    private AlbumShuffleOrder() {}

    static boolean sameItems(List<Long> left, List<Long> right) {
        Set<Long> unique = new HashSet<>(left);
        return left.size() == right.size() && unique.size() == left.size() &&
                unique.equals(new HashSet<>(right));
    }

    static List<Long> excludeStarted(List<Long> original, List<Long> shuffled, long current, Set<Long> started) {
        if (!sameItems(original, shuffled) || !original.contains(current)) {
            return shuffled;
        }
        List<Long> desired = new ArrayList<>(shuffled.size());
        for (long item : original) {
            if (item != current && started.contains(item)) {
                desired.add(item);
            }
        }
        desired.add(current);
        for (long item : shuffled) {
            if (item != current && !started.contains(item)) {
                desired.add(item);
            }
        }
        return desired;
    }

    /**
     * Finds the next move while leaving the playing item under native player control.
     * When that item blocks the desired prefix, move its desired predecessor instead.
     */
    static int[] nextMove(List<Long> actual, List<Long> desired, long current) {
        for (int to = 0; to < desired.size(); to++) {
            long target = desired.get(to);
            if (actual.get(to) == target) {
                continue;
            }
            if (target == current) {
                int currentIndex = actual.indexOf(current);
                return new int[]{to, currentIndex};
            }
            return new int[]{actual.indexOf(target), to};
        }
        return null;
    }
}
