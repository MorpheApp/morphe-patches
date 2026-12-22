/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6868
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared.metadata;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

public final class ArtistCredits {

    private static final String[] LYRICS_SEPARATORS =
            {" & ", ", ", " x ", " X ", " feat. ", " feat ", " ft. ", " ft ", " с ", " 和 ", "/", "×"};
    private static final Pattern LYRICS_SPLIT = Pattern.compile("\\s*(?:和|&|feat\\.?|ft\\.?|,|/|×)\\s*");
    private static final Pattern CATALOG_SEPARATOR = Pattern.compile(
            "(?i)\\s*,\\s*|\\s*&\\s*|\\s+×\\s+|\\s+x\\s+|\\bfeat\\.?\\b|\\bft\\.?\\b|\\bfeaturing\\b|\\bwith\\b");
    private static final Pattern ARTIST_SPLIT = Pattern.compile(
            "(?iu)\\s*[,&]\\s*|\\s+(?:x|×|feat\\.?|ft\\.?|featuring|vs\\.?)\\s+");


    private ArtistCredits() {
    }

    public static String firstForLyrics(String artist) {
        int result = -1;
        for (String separator : LYRICS_SEPARATORS) {
            int index = artist.indexOf(separator);
            if (index > 0 && (result < 0 || index < result)) {
                result = index;
            }
        }
        return result > 0 ? artist.substring(0, result) : artist;
    }

    public static String[] splitForLyrics(String artist) {
        String[] raw = artist.split(LYRICS_SPLIT.pattern());
        List<String> parts = new ArrayList<>();
        for (String part : raw) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                parts.add(trimmed);
            }
        }
        return parts.toArray(new String[0]);
    }

    public static String firstCommaSeparated(String artists) {
        return artists.split(",")[0].trim();
    }

    public static List<String> splitForCatalog(String artists, Function<String, String> normalizer) {
        List<String> list = new ArrayList<>();
        for (String artist : CATALOG_SEPARATOR.split(artists)) {
            String normalized = normalizer.apply(artist);
            if (!normalized.isEmpty()) {
                list.add(normalized);
            }
        }
        return list;
    }

    public static List<String> split(String credit) {
        List<String> artistNames = new ArrayList<>();
        for (String part : ARTIST_SPLIT.split(credit)) {
            String artistName = part.trim();
            if (!artistName.isEmpty()) {
                artistNames.add(artistName);
            }
        }
        return artistNames;
    }

    public static Set<String> splitToSet(String artists, String regex, Function<String, String> normalizer) {
        Set<String> names = new HashSet<>();
        for (String name : artists.split(regex)) {
            names.add(normalizer.apply(name));
        }
        return names;
    }
}
