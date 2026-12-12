/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

/**
 * How far the keyboard seek shortcuts move.
 */
public enum SeekLength {
    SECONDS_5(5),
    SECONDS_10(10),
    SECONDS_15(15),
    SECONDS_30(30),
    SECONDS_60(60);

    public final long milliseconds;

    SeekLength(int seconds) {
        milliseconds = seconds * 1000L;
    }
}
