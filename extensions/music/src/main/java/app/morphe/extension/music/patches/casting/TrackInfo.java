/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4891
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.casting;

import androidx.annotation.Nullable;

/**
 * The current track, as shown in the speaker apps.
 *
 * @param remainingSeconds How long the rest of the track is, or 0 if unknown or if the stream does not
 *                         end with the track.
 */
record TrackInfo(String title, String artist, @Nullable String albumArtUrl, double remainingSeconds) {
}
