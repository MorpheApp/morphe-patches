/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7052
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.casting;

/**
 * How a speaker goes from one track to the next.
 */
public enum TrackChange {
    /**
     * Each track has its own stream, and the speaker gets the next one while it plays the end of
     * the track before it.
     */
    QUEUE,
    /**
     * Each track has its own stream, and the speaker loads the next one once it played the track
     * before it. For speakers that do not support {@link #QUEUE}.
     */
    LOAD,
    /**
     * One stream for all tracks. A UPnP speaker loads it again for each track, and a Cast device
     * keeps showing the first track.
     */
    CONTINUOUS;

    boolean splitsStream() {
        return this != CONTINUOUS;
    }
}
