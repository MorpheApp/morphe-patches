/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7091
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.model;

/**
 * How the lyrics scroll to the next line.
 */
public enum LyricsScrollAnimation {
    SIMPLE,
    /** Spring physics, and each line moves a little after the one above it. */
    SPRING,
    /** Slower than {@link #SPRING}, and the inactive lines stay full size. */
    RELAXED;

    public boolean isSpring() {
        return this != SIMPLE;
    }
}
