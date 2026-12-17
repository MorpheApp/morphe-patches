/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.utils;

import java.util.ArrayList;
import java.util.List;

public final class StringLists {

    private StringLists() {
    }

    /**
     * @return The trimmed items of a setting that keeps a list in one string, in their order,
     *         without empty items and repeats.
     */
    public static List<String> splitDistinct(String text, String separatorRegex) {
        List<String> items = new ArrayList<>();
        for (String item : text.split(separatorRegex)) {
            final String trimmed = item.trim();
            if (!trimmed.isEmpty() && !items.contains(trimmed)) {
                items.add(trimmed);
            }
        }
        return items;
    }
}
