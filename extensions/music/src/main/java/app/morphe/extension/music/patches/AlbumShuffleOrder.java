/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6166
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

    static boolean sameItems(List<String> left, List<String> right) {
        Set<String> unique = new HashSet<>(left);
        return left.size() == right.size() && unique.size() == left.size() &&
                unique.equals(new HashSet<>(right));
    }

    static boolean awaitingReplacement(List<String> before, List<String> after, boolean canWait) {
        return after == null || !sameItems(before, after) || canWait && before.equals(after);
    }

    static List<String> excludeStarted(List<String> original, List<String> shuffled, String current, Set<String> started) {
        if (!sameItems(original, shuffled) || !original.contains(current)) {
            return shuffled;
        }
        List<String> desired = new ArrayList<>(shuffled.size());
        for (String item : original) {
            if (!item.equals(current) && started.contains(item)) {
                desired.add(item);
            }
        }
        desired.add(current);
        for (String item : shuffled) {
            if (!item.equals(current) && !started.contains(item)) {
                desired.add(item);
            }
        }
        return desired;
    }

    /**
     * Finds the next move while leaving the playing item under native player control.
     * When that item blocks the desired prefix, move its desired predecessor instead.
     */
    static int[] nextMove(List<String> actual, List<String> desired, String current) {
        for (int to = 0; to < desired.size(); to++) {
            String target = desired.get(to);
            if (actual.get(to).equals(target)) {
                continue;
            }
            if (target.equals(current)) {
                int currentIndex = actual.indexOf(current);
                return new int[]{to, currentIndex};
            }
            return new int[]{actual.indexOf(target), to};
        }
        return null;
    }
}
