/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6868
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared.metadata;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

public final class MetadataRules {

    public static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private static final Pattern REMASTERED = Pattern.compile(
            "(?i)\\s*[（(\\[](\\d{4}\\s+)?remaster(ed)?(\\s+\\d{4})?[）)\\]]");

    private static final Pattern[] TITLE_CLUTTER = {
            Pattern.compile("(?i)\\s*[（(\\[](official\\s+)?(video|audio|music\\s+video|lyric\\s+video|visualizer)[）)\\]]"),
            REMASTERED,
            Pattern.compile("(?i)\\s*[（(\\[]live(\\s+at\\s+.*|\\s+\\d{4})?[）)\\]]"),
            Pattern.compile("(?i)\\s*[（(\\[](mono|stereo|hq|hd)[）)\\]]")
    };

    private static final Pattern TOPIC_CHANNEL = Pattern.compile("(?i)\\s*-\\s*topic$");
    private static final Pattern BRACKETED_DECORATION = Pattern.compile("\\s*[(\\[].*?[)\\]]");
    private static final Pattern CHANNEL_TOPIC = Pattern.compile("(?i)\\s*-\\s*Topic\\s*$");
    private static final Pattern CHANNEL_VEVO = Pattern.compile("(?i)\\s*VEVO\\s*$");
    private static final Pattern DIACRITIC = Pattern.compile("\\p{Mn}+");
    private static final Pattern ASCII_NON_ALPHANUMERIC = Pattern.compile("[^a-z0-9]+");
    private static final Pattern UNICODE_NON_ALPHANUMERIC = Pattern.compile("[^\\p{L}\\p{N}]+");

    private MetadataRules() {
    }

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

    public static String stripBracketedDecorations(String value) {
        if (value == null) return "";
        return BRACKETED_DECORATION.matcher(value).replaceAll(" ");
    }

    public static String stripChannelSuffixes(String channel) {
        return CHANNEL_VEVO.matcher(CHANNEL_TOPIC.matcher(channel).replaceFirst("")).replaceFirst("").trim();
    }

    public static String normalizeForSearch(String value) {
        String text = stripBracketedDecorations(Normalizer.normalize(value, Normalizer.Form.NFKC))
                .toLowerCase(Locale.ROOT);
        text = text.replaceAll("[^\\p{L}\\p{N} ]+", " ");
        return collapseWhitespace(text);
    }

    /** Keeps letters of every script unless restricted to ASCII. */
    public static String normalizeForCatalog(String text, boolean asciiOnly) {
        String decomposed = Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFKD);
        String withoutDiacritics = DIACRITIC.matcher(decomposed).replaceAll("");
        Pattern nonAlphanumeric = asciiOnly ? ASCII_NON_ALPHANUMERIC : UNICODE_NON_ALPHANUMERIC;
        return nonAlphanumeric.matcher(withoutDiacritics).replaceAll(" ").trim();
    }
}
