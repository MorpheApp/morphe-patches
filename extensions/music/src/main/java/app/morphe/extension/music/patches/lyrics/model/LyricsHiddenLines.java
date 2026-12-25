/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7091
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.model;

/**
 * Lines that are hidden around the currently playing line.
 */
public enum LyricsHiddenLines {
    NONE,
    PLAYED,
    UNPLAYED,
    PLAYED_AND_UNPLAYED;

    public boolean hidesPlayed() {
        return this == PLAYED || this == PLAYED_AND_UNPLAYED;
    }

    public boolean hidesUnplayed() {
        return this == UNPLAYED || this == PLAYED_AND_UNPLAYED;
    }
}
