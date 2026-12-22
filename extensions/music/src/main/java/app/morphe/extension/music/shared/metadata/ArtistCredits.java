/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6868
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared.metadata;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/**
 * Splits a track credit such as "A, B & C feat. D" into the names of each artist.
 * <p>
 * What separates two artists depends on what the names are used for, so each use has its own rules.
 */
public final class ArtistCredits {

    /**
     * Only separators that are rarely part of a single artist name are used. "+", "and" and "with"
     * are left out on purpose: they appear in many band names ("Florence + the Machine").
     */
    private static final Pattern CREDIT_SEPARATOR = Pattern.compile(
            "(?iu)\\s*[,&]\\s*|\\s+(?:x|×|feat\\.?|ft\\.?|featuring|vs\\.?)\\s+");

    private static final Pattern CATALOG_SEPARATOR = Pattern.compile(
            "(?i)\\s*,\\s*|\\s*&\\s*|\\s+×\\s+|\\s+x\\s+|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bfeaturing\\b|\\bwith\\b");

    private static final Pattern LYRICS_SEPARATOR = Pattern.compile("\\s*(?:和|&|feat\\.?|ft\\.?|,|/|×)\\s*");
    private static final String[] LYRICS_FIRST_ARTIST_SEPARATORS =
            {" & ", ", ", " x ", " X ", " feat. ", " feat ", " ft. ", " ft ", " с ", " 和 ", "/", "×"};

    private ArtistCredits() {
    }

    /**
     * @return The non-blank artist names of the credit, in their original order.
     */
    public static List<String> split(String credit) {
        return split(CREDIT_SEPARATOR, credit, String::trim);
    }

    /**
     * @param normalizer Changes each name to the form the names of the catalog are compared in.
     * @return The normalized artist names that are not empty, in their original order.
     */
    public static List<String> splitForCatalog(String credit, UnaryOperator<String> normalizer) {
        return split(CATALOG_SEPARATOR, credit, normalizer);
    }

    /**
     * @return The non-blank artist names to search lyrics with, in their original order.
     */
    public static List<String> splitForLyrics(String credit) {
        return split(LYRICS_SEPARATOR, credit, String::trim);
    }

    /**
     * @return The first artist to search lyrics with, or the unchanged credit if it has only one.
     */
    public static String firstForLyrics(String credit) {
        int end = credit.length();
        for (String separator : LYRICS_FIRST_ARTIST_SEPARATORS) {
            final int index = credit.indexOf(separator);
            if (index > 0 && index < end) {
                end = index;
            }
        }
        return credit.substring(0, end);
    }

    private static List<String> split(Pattern separator, String credit, UnaryOperator<String> normalizer) {
        List<String> names = new ArrayList<>();
        for (String part : separator.split(credit)) {
            String name = normalizer.apply(part);
            if (!name.isEmpty()) {
                names.add(name);
            }
        }
        return names;
    }
}
