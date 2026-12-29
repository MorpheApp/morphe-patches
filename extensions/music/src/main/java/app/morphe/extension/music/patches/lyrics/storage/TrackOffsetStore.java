/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2625
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.storage;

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
    private static final int MAX_ENTRIES = 1000;

    private TrackOffsetStore() {
    }

    /** {@return how many tracks have an offset saved} */
    public static int count() {
        return TrackLruPrefs.count(PREFERENCES_NAME);
    }

    public static void clear() {
        TrackLruPrefs.clear(PREFERENCES_NAME);
    }

    public static int get(TrackInfo track) {
        return TrackLruPrefs.getOffset(PREFERENCES_NAME, key(track));
    }

    public static void put(TrackInfo track, int ms) {
        TrackLruPrefs.putOffset(PREFERENCES_NAME, key(track), ms, MAX_ENTRIES);
    }

    private static String key(TrackInfo track) {
        return Integer.toHexString(track.cacheKey().hashCode());
    }
}
