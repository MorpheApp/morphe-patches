/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared;

import java.util.regex.Pattern;

/**
 * Removes common clutter from track titles, artist names and album names,
 * such as "(Official Video)", "(Remastered 2011)" and "- Topic".
 */
public final class TrackMetadataCleanup {

    private static final Pattern REMASTERED = Pattern.compile(
            "(?i)\\s*[（(\\[](\\d{4}\\s+)?remaster(ed)?(\\s+\\d{4})?[）)\\]]");

    private static final Pattern[] TITLE_CLUTTER = {
            Pattern.compile("(?i)\\s*[（(\\[](official\\s+)?(video|audio|music\\s+video|lyric\\s+video|visualizer)[）)\\]]"),
            REMASTERED,
            Pattern.compile("(?i)\\s*[（(\\[]live(\\s+at\\s+.*|\\s+\\d{4})?[）)\\]]"),
            Pattern.compile("(?i)\\s*[（(\\[](mono|stereo|hq|hd)[）)\\]]")
    };

    private static final Pattern TOPIC_CHANNEL = Pattern.compile("(?i)\\s*-\\s*topic$");

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private TrackMetadataCleanup() {
    }

    public static String removeTitleClutter(String title) {
        String clean = title;
        for (Pattern pattern : TITLE_CLUTTER) {
            clean = pattern.matcher(clean).replaceAll("");
        }
        return clean;
    }

    public static String removeArtistClutter(String artist) {
        return TOPIC_CHANNEL.matcher(artist).replaceAll("");
    }

    public static String removeAlbumClutter(String album) {
        return REMASTERED.matcher(album).replaceAll("");
    }

    /**
     * Collapses whitespace runs to single spaces and trims the ends.
     */
    public static String normalizeWhitespace(String text) {
        return WHITESPACE.matcher(text).replaceAll(" ").trim();
    }
}
