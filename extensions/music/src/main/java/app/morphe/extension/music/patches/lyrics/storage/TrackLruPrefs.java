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
 * Shared storage of timing offsets in SharedPreferences, which drops the oldest entries.
 */
final class TrackLruPrefs {
    private static final String KEY_ORDER = "__order";
    private static final String SEPARATOR = ",";

    private TrackLruPrefs() {
    }

    @Nullable
    private static SharedPreferences open(String name) {
        try {
            Context context = Utils.getContext();
            return context == null ? null : context.getSharedPreferences(name, Context.MODE_PRIVATE);
        } catch (Exception ex) {
            Logger.printException(() -> "Could not open preferences: " + name, ex);
            return null;
        }
    }

    /** {@return how many offsets are saved} */
    static int count(String name) {
        SharedPreferences preferences = open(name);
        if (preferences == null) {
            return 0;
        }
        int items = 0;
        for (String key : preferences.getAll().keySet()) {
            if (!KEY_ORDER.equals(key)) {
                items++;
            }
        }
        return items;
    }

    static void clear(String name) {
        SharedPreferences preferences = open(name);
        if (preferences != null) {
            preferences.edit().clear().apply();
        }
    }

    /** Safe on the main thread: only the first read of the file touches disk. */
    static int getOffset(String name, String key) {
        SharedPreferences preferences = open(name);
        return preferences == null ? 0 : preferences.getInt(key, 0);
    }

    /** A 0 drops the entry, so an offset dragged back to 0 stops holding a slot. */
    static void putOffset(String name, String key, int ms, int maxEntries) {
        SharedPreferences preferences = open(name);
        if (preferences == null) {
            return;
        }
        SharedPreferences.Editor editor = preferences.edit();
        if (ms == 0) {
            editor.remove(key);
        } else {
            editor.putInt(key, ms);
        }
        // Eviction shares the editor, so it cannot outlive the entry it belongs to.
        updateOrder(preferences, editor, key, ms != 0, maxEntries);
        editor.apply();
    }

    /** Updates insertion order in {@code editor}, removing keys beyond the maximum. */
    private static void updateOrder(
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
