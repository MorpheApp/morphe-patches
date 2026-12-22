/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6868
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared.metadata;

import androidx.annotation.Nullable;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Cleans and normalizes track titles, artist names and album names,
 * such as removing "(Official Video)", "(Remastered 2011)" and "- Topic".
 */
public final class MetadataRules {

    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private static final Pattern REMASTERED = Pattern.compile(
            "(?i)\\s*[（(\\[](\\d{4}\\s+)?remaster(ed)?(\\s+\\d{4})?[）)\\]]");

    private static final Pattern[] TITLE_CLUTTER = {
            Pattern.compile("(?i)\\s*[（(\\[](official\\s+)?(video|audio|music\\s+video|lyric\\s+video|visualizer)[）)\\]]"),
            REMASTERED,
            Pattern.compile("(?i)\\s*[（(\\[]live(\\s+at\\s+.*|\\s+\\d{4})?[）)\\]]"),
            Pattern.compile("(?i)\\s*[（(\\[](mono|stereo|hq|hd)[）)\\]]")
    };

    /** Auto-generated YouTube channels are named "Artist - Topic". */
    private static final Pattern TOPIC_CHANNEL = Pattern.compile("(?i)\\s*-\\s*topic\\s*$");
    private static final Pattern VEVO_CHANNEL = Pattern.compile("(?i)\\s*vevo\\s*$");

    private static final Pattern BRACKETED_TEXT = Pattern.compile("\\s*[(\\[].*?[)\\]]");
    private static final Pattern DIACRITICS = Pattern.compile("\\p{Mn}+");
    private static final Pattern NOT_ASCII_ALPHANUMERIC = Pattern.compile("[^a-z0-9]+");
    private static final Pattern NOT_ALPHANUMERIC = Pattern.compile("[^\\p{L}\\p{N}]+");

    private MetadataRules() {
    }

    /**
     * Collapses whitespace runs to single spaces and trims the ends.
     */
    public static String collapseWhitespace(String text) {
        return WHITESPACE.matcher(text).replaceAll(" ").trim();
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
     * @return The channel name without "- Topic" or "VEVO" at its end.
     */
    public static String removeChannelSuffixes(String channel) {
        return VEVO_CHANNEL.matcher(removeArtistClutter(channel)).replaceAll("").trim();
    }

    /**
     * @return The text without anything in brackets, or an empty string if the text is null.
     */
    public static String removeBracketedText(@Nullable String text) {
        return text == null ? "" : BRACKETED_TEXT.matcher(text).replaceAll(" ");
    }

    /**
     * @return The text in lowercase letters and digits of every script, without anything in brackets.
     *         Accents are kept.
     */
    public static String normalizeForSearch(String text) {
        String withoutBrackets = removeBracketedText(Normalizer.normalize(text, Normalizer.Form.NFKC));
        return replaceWithSpaces(NOT_ALPHANUMERIC, withoutBrackets.toLowerCase(Locale.ROOT));
    }

    /**
     * @param asciiOnly If letters of other scripts are removed. Otherwise letters of every script are kept.
     * @return The text in lowercase letters and digits without accents, with single spaces between words.
     */
    public static String normalizeForCatalog(String text, boolean asciiOnly) {
        String decomposed = Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFKD);
        return replaceWithSpaces(asciiOnly ? NOT_ASCII_ALPHANUMERIC : NOT_ALPHANUMERIC,
                DIACRITICS.matcher(decomposed).replaceAll(""));
    }

    private static String replaceWithSpaces(Pattern pattern, String text) {
        return pattern.matcher(text).replaceAll(" ").trim();
    }
}
