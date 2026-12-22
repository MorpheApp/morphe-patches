/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6868
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared.metadata;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

public final class VersionTokens {

    private static final Set<String> VERSION_WORDS = Set.of(
            "acoustic", "cover", "demo", "edit", "extended", "instrumental", "karaoke", "live",
            "dj", "remaster", "remastered", "nightcore", "remix", "slowed", "sped"
    );

    private VersionTokens() {
    }

    /** Words of other recordings of a song, such as a live version. */
    public static Set<String> words(String title) {
        Set<String> words = new LinkedHashSet<>();
        for (String word : title.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (VERSION_WORDS.contains(word)) words.add(word);
        }
        return words;
    }
}
