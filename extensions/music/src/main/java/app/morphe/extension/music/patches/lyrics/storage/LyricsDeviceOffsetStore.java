/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7173
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.storage;

import app.morphe.extension.music.patches.lyrics.derive.LyricsOutputDevice;
import app.morphe.extension.shared.Utils;

/**
 * The timing offset of every audio output the user set one for. Only means something on this
 * phone, so it is not part of the settings export.
 */
public final class LyricsDeviceOffsetStore {

    public static final int MAX_OFFSET_MS = 5000;

    private static final String PREFERENCES_NAME = "morphe_lyrics_device_offsets";
    private static final int MAX_ENTRIES = 50;

    private LyricsDeviceOffsetStore() {
    }

    /** {@return how many devices have an offset saved} */
    public static int count() {
        return TrackLruPrefs.count(PREFERENCES_NAME);
    }

    public static void clear() {
        TrackLruPrefs.clear(PREFERENCES_NAME);
    }

    public static int get(LyricsOutputDevice device) {
        return TrackLruPrefs.getOffset(PREFERENCES_NAME, device.key());
    }

    public static void put(LyricsOutputDevice device, int ms) {
        TrackLruPrefs.putOffset(PREFERENCES_NAME, device.key(),
                Utils.clamp(ms, -MAX_OFFSET_MS, MAX_OFFSET_MS), MAX_ENTRIES);
    }
}
