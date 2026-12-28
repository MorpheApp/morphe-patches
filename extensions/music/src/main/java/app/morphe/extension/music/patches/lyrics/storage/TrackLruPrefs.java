/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.storage;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Shared LRU eviction helpers for bounded per-track SharedPreferences stores.
 */
final class TrackLruPrefs {
    static final int MAX_ENTRIES = 1000;
    static final String KEY_ORDER = "__order";
    private static final String SEPARATOR = ",";

    private TrackLruPrefs() {
    }

    @Nullable
    static SharedPreferences open(String name) {
        try {
            Context context = Utils.getContext();
            return context == null ? null : context.getSharedPreferences(name, Context.MODE_PRIVATE);
        } catch (Exception ex) {
            Logger.printException(() -> "Could not open preferences: " + name, ex);
            return null;
        }
    }

    /** Updates insertion order in {@code editor}, removing keys beyond {@link #MAX_ENTRIES}. */
    static void updateOrder(
            SharedPreferences prefs,
            SharedPreferences.Editor editor,
            String key,
            boolean present) {
        updateOrder(prefs, editor, key, present, MAX_ENTRIES);
    }

    static void updateOrder(
            SharedPreferences prefs,
            SharedPreferences.Editor editor,
            String key,
            boolean present,
            int maxEntries) {
        List<String> order = new ArrayList<>();
        String stored = prefs.getString(KEY_ORDER, null);
        if (stored != null) {
            for (String entry : stored.split(SEPARATOR)) {
                if (!entry.isEmpty() && !entry.equals(key)) {
                    order.add(entry);
                }
            }
        }
        if (present) {
            order.add(key);
        }
        while (order.size() > maxEntries) {
            editor.remove(order.remove(0));
        }
        editor.putString(KEY_ORDER, String.join(SEPARATOR, order));
    }
}
