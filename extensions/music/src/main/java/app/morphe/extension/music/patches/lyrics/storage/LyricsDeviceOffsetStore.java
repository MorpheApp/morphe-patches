/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7173
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.storage;

import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

import androidx.annotation.Nullable;

import app.morphe.extension.music.patches.lyrics.derive.LyricsOutputDevice;

/** Per-output-device manual timing offsets, kept outside the lyrics cache and import/export. */
public final class LyricsDeviceOffsetStore {

    private static final String PREFERENCES_NAME = "morphe_lyrics_device_offsets";
    public static final int MAX_OFFSET_MS = 5000;
    private static final int MAX_ENTRIES = 50;

    private LyricsDeviceOffsetStore() {
    }

    public static int clamp(int ms) {
        return Math.max(-MAX_OFFSET_MS, Math.min(MAX_OFFSET_MS, ms));
    }

    public static int count() {
        SharedPreferences preferences = TrackLruPrefs.open(PREFERENCES_NAME);
        if (preferences == null) {
            return 0;
        }
        int items = 0;
        for (String key : preferences.getAll().keySet()) {
            if (!TrackLruPrefs.KEY_ORDER.equals(key)) {
                items++;
            }
        }
        return items;
    }

    public static List<Entry> entries() {
        List<Entry> out = new ArrayList<>();
        SharedPreferences preferences = TrackLruPrefs.open(PREFERENCES_NAME);
        if (preferences == null) {
            return out;
        }
        String order = preferences.getString(TrackLruPrefs.KEY_ORDER, null);
        if (order != null) {
            String[] keys = order.split(",");
            for (int i = keys.length - 1; i >= 0; i--) {
                String key = keys[i];
                if (!key.isEmpty() && preferences.contains(key)) {
                    out.add(new Entry(key, preferences.getInt(key, 0)));
                }
            }
        }
        return out;
    }

    public record Entry(String key, int offsetMs) {
    }

    public static void clear() {
        SharedPreferences preferences = TrackLruPrefs.open(PREFERENCES_NAME);
        if (preferences != null) {
            preferences.edit().clear().apply();
        }
    }

    public static int get(@Nullable String key) {
        if (key == null || key.isEmpty()) {
            return 0;
        }
        SharedPreferences preferences = TrackLruPrefs.open(PREFERENCES_NAME);
        if (preferences == null) {
            return 0;
        }
        return clamp(preferences.getInt(key, 0));
    }

    /** Zero removes the entry so uncalibrated devices do not occupy a bounded slot. */
    public static void put(@Nullable String key, int ms) {
        if (key == null || key.isEmpty()) {
            return;
        }
        SharedPreferences preferences = TrackLruPrefs.open(PREFERENCES_NAME);
        if (preferences == null) {
            return;
        }
        final int clamped = clamp(ms);
        SharedPreferences.Editor editor = preferences.edit();
        if (clamped == 0) {
            editor.remove(key);
        } else {
            editor.putInt(key, clamped);
        }
        TrackLruPrefs.updateOrder(preferences, editor, key, clamped != 0, MAX_ENTRIES);
        editor.apply();
    }
}
