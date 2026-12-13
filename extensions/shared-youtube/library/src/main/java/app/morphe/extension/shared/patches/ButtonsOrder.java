/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4374
 * https://github.com/MorpheApp/morphe-patches/pull/6332
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.patches;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.StringSetting;

/**
 * Order of the buttons of a bar, such as the navigation bar, set by the user.
 * The buttons are identified by ids, and the buttons seen in the bar are saved with their labels
 * so the order setting can list them.
 */
public final class ButtonsOrder {

    private ButtonsOrder() {
    }

    /**
     * @return The ids of the order setting. Empty to keep the order of the server.
     */
    public static List<String> parseOrder(StringSetting setting) {
        return setting.get().isEmpty()
                ? Collections.emptyList()
                : Arrays.asList(setting.get().split(","));
    }

    /**
     * @return The buttons saved by {@link #discover}, as id and label, in the order they were seen.
     *         Synchronized on itself.
     */
    public static Map<String, String> loadDiscovered(StringSetting setting) {
        Map<String, String> buttons = new LinkedHashMap<>();
        if (setting.get().isEmpty()) return buttons;

        try {
            JSONArray array = new JSONArray(setting.get());
            for (int i = 0, length = array.length(); i < length; i++) {
                JSONObject button = array.getJSONObject(i);
                buttons.put(button.getString("id"), button.getString("label"));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "loadDiscovered failure", ex);
        }
        return buttons;
    }

    /**
     * Saves a button that is seen for the first time, or whose label changed,
     * so the order setting can show it.
     *
     * @param buttons The map returned by {@link #loadDiscovered}.
     */
    public static void discover(StringSetting setting, Map<String, String> buttons,
                                String id, @Nullable String label) {
        if (label == null || label.isEmpty()) label = id;

        synchronized (buttons) {
            if (label.equals(buttons.get(id))) return;
            buttons.put(id, label);

            try {
                JSONArray array = new JSONArray();
                for (Map.Entry<String, String> button : buttons.entrySet()) {
                    array.put(new JSONObject().put("id", button.getKey()).put("label", button.getValue()));
                }
                setting.save(array.toString());
            } catch (Exception ex) {
                Logger.printException(() -> "discover failure", ex);
            }
        }
    }

    /**
     * Sorts the items in the order setting into the positions they take in the list.
     * Other items, such as the buttons of other patches, stay in their position.
     *
     * @param items Modified in place.
     * @param ids   The id of each item, or null for an item without one.
     * @return The ids of the items, in their new order, without the items that have no id.
     */
    public static <T> List<String> sort(List<T> items, String[] ids, List<String> order) {
        List<Integer> positions = new ArrayList<>(ids.length);
        for (int i = 0; i < ids.length; i++) {
            if (ids[i] != null && order.contains(ids[i])) {
                positions.add(i);
            }
        }

        List<String> sortedIds = new ArrayList<>(Arrays.asList(ids));
        if (!positions.isEmpty()) {
            List<Integer> sortedPositions = new ArrayList<>(positions);
            sortedPositions.sort(Comparator.comparingInt(i -> order.indexOf(ids[i])));

            List<T> original = new ArrayList<>(items);
            for (int i = 0, count = positions.size(); i < count; i++) {
                items.set(positions.get(i), original.get(sortedPositions.get(i)));
                sortedIds.set(positions.get(i), ids[sortedPositions.get(i)]);
            }
        }

        sortedIds.removeIf(Objects::isNull);
        return sortedIds;
    }
}
