/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.utils;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

public final class ListFilters {

    /**
     * @return The items that are not removed, or the same list if none is removed.
     */
    public static List<?> removeIf(List<?> list, Predicate<Object> remove) {
        List<Object> filtered = null;
        for (int i = 0, size = list.size(); i < size; i++) {
            Object item = list.get(i);
            if (remove.test(item)) {
                if (filtered == null) {
                    filtered = new ArrayList<>(list.subList(0, i));
                }
            } else if (filtered != null) {
                filtered.add(item);
            }
        }
        return filtered == null ? list : filtered;
    }
}
