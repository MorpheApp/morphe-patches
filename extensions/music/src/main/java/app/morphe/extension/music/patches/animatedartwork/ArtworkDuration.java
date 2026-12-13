/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/issues/6155
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.animatedartwork;

/**
 * Tells if a catalog match can be the played song, by comparing durations.
 * <p>
 * The catalogs are searched by title and artist only, so a podcast episode
 * that shares its title and artist with a song matches that song. The
 * duration is the one signal that tells them apart: an episode is usually
 * much longer than any song with the same name.
 */
public final class ArtworkDuration {

    /**
     * How far the catalog duration may differ from the played song. Catalog
     * durations are rounded, and the player metadata can differ by a second.
     */
    private static final long TOLERANCE_MS = 5000;

    private ArtworkDuration() {}

    /**
     * @param expectedMs  Duration of the played song, or 0 if unknown.
     * @param candidateMs Duration of the catalog match, or 0 if unknown.
     * @return If the candidate can be the played song. Unknown durations never reject a match,
     * because not every catalog returns one for every song.
     */
    public static boolean matches(long expectedMs, long candidateMs) {
        return expectedMs <= 0
                || candidateMs <= 0
                || Math.abs(expectedMs - candidateMs) <= TOLERANCE_MS;
    }
}
