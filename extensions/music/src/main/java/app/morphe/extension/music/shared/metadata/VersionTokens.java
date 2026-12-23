/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6868
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared.metadata;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Tells the recordings of a song apart by the words in their titles, such as "live" or "remix".
 */
public final class VersionTokens {

    private static final Set<String> VERSION_WORDS = Set.of(
            "acoustic", "cover", "extended", "instrumental", "karaoke", "live", "remix", "slowed", "sped"
    );

    private static final Pattern WORD_SEPARATOR = Pattern.compile("[^\\p{L}\\p{N}]+");

    private VersionTokens() {
    }

    /**
     * @param additionalWords Lowercase words that also make a different recording for the caller.
     * @return If both titles have the same version words, in any order.
     */
    public static boolean sameVersion(String title, String otherTitle, Set<String> additionalWords) {
        return versionWords(title, additionalWords).equals(versionWords(otherTitle, additionalWords));
    }

    private static Set<String> versionWords(String title, Set<String> additionalWords) {
        Set<String> words = new HashSet<>();
        for (String word : WORD_SEPARATOR.split(title.toLowerCase(Locale.ROOT))) {
            if (VERSION_WORDS.contains(word) || additionalWords.contains(word)) {
                words.add(word);
            }
        }
        return words;
    }
}
