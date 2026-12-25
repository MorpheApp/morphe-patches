/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7079
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.smartdownloads;

/**
 * A song that is similar to the songs the user plays.
 *
 * @param seedArtist   Artist of the played song this one was found with, or an empty string for a song
 *                     that was played already.
 * @param matchPercent How well the song matches the taste of the user.
 */
record SmartRecommendation(String videoId, String title, String artist, String seedArtist, int matchPercent) {
}
