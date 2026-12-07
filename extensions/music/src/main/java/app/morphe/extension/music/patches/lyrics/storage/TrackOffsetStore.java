/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2625
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.storage;

import android.content.SharedPreferences;

import androidx.annotation.NonNull;

import app.morphe.extension.music.patches.lyrics.model.TrackInfo;

/**
 * The timing offset the user dragged out for one track, kept so a loop, a trip to another song
 * and a restart all find it again.
 *
 * <p>Keyed by the track alone: a different provider or a refreshed cache must not silently drop
 * a value the user dialed in. Kept apart from the lyrics on purpose, since those are trimmed to
 * a fixed number of entries.
 */
public final class TrackOffsetStore {

    private static final String PREFERENCES_NAME = "morphe_lyrics_offsets";

    private TrackOffsetStore() {
    }

    /** {@return how many tracks have an offset saved} */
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

    public static void clear() {
        SharedPreferences preferences = TrackLruPrefs.open(PREFERENCES_NAME);
        if (preferences != null) {
            preferences.edit().clear().apply();
        }
    }

    /** Safe on the main thread: only the first read of the file touches disk. */
    public static int get(@NonNull TrackInfo track) {
        SharedPreferences preferences = TrackLruPrefs.open(PREFERENCES_NAME);
        if (preferences == null) {
            return 0;
        }
        return preferences.getInt(key(track), 0);
    }

    /** A 0 drops the entry, so a track dragged back to square stops holding a slot. */
    public static void put(@NonNull TrackInfo track, int ms) {
        SharedPreferences preferences = TrackLruPrefs.open(PREFERENCES_NAME);
        if (preferences == null) {
            return;
        }
        final String key = key(track);
        SharedPreferences.Editor editor = preferences.edit();
        if (ms == 0) {
            editor.remove(key);
        } else {
            editor.putInt(key, ms);
        }
        // Eviction shares the editor, so it cannot outlive the entry it belongs to.
        TrackLruPrefs.updateOrder(preferences, editor, key, ms != 0);
        editor.apply();
    }

    private static String key(@NonNull TrackInfo track) {
        return Integer.toHexString(track.cacheKey().hashCode());
    }
}
