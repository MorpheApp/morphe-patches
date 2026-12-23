/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.animatedartwork;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Makes the names of a catalog comparable with the names of YouTube Music.
 */
final class CatalogNames {

    private static final Pattern ARTIST_SEPARATOR_PATTERN = Pattern.compile(
            "(?i)\\s*,\\s*|\\s*&\\s*|\\s+×\\s+|\\s+x\\s+|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bfeaturing\\b|\\bwith\\b");
    private static final Pattern DIACRITIC_PATTERN = Pattern.compile("\\p{Mn}+");

    private CatalogNames() {
    }

    /**
     * @param ignoredCharacters Characters that are replaced with a space.
     * @return The text in lowercase without accents, with single spaces between words.
     */
    static String normalize(String text, Pattern ignoredCharacters) {
        String decomposed = Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFKD);
        String withoutDiacritics = DIACRITIC_PATTERN.matcher(decomposed).replaceAll("");
        return ignoredCharacters.matcher(withoutDiacritics).replaceAll(" ").trim();
    }

    /**
     * @return The normalized name of each artist.
     */
    static List<String> splitArtists(String artists, Pattern ignoredCharacters) {
        List<String> list = new ArrayList<>();
        for (String artist : ARTIST_SEPARATOR_PATTERN.split(artists)) {
            String normalized = normalize(artist, ignoredCharacters);
            if (!normalized.isEmpty()) {
                list.add(normalized);
            }
        }
        return list;
    }
}
