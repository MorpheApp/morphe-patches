/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared;

import app.morphe.extension.music.shared.metadata.MetadataRules;

/**
 * Removes common clutter from track titles, artist names and album names,
 * such as "(Official Video)", "(Remastered 2011)" and "- Topic".
 */
public final class TrackMetadataCleanup {

    private TrackMetadataCleanup() {
    }

    public static String removeTitleClutter(String title) {
        return MetadataRules.removeTitleClutter(title);
    }

    public static String removeArtistClutter(String artist) {
        return MetadataRules.removeArtistClutter(artist);
    }

    public static String removeAlbumClutter(String album) {
        return MetadataRules.removeAlbumClutter(album);
    }

    /**
     * Collapses whitespace runs to single spaces and trims the ends.
     */
    public static String normalizeWhitespace(String text) {
        return MetadataRules.collapseWhitespace(text);
    }
}
