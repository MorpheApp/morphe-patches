/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3851
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import androidx.annotation.Nullable;

import java.util.List;

/**
 * The reading of a line of Han characters in the romanization language's script: {@link
 * RimeDictionaryStore#word()} reads it a word at a time, and {@link RimeDictionaryStore#reading(char)} reads
 * the rest a character at a time. A character neither has is kept as it is, since dropping it
 * would lose the surrounding characters.
 */
public final class RimeRomanizer {

    private RimeRomanizer() {
    }

    public static String romanize(String line) {
        WordReadingTable table = RimeDictionaryStore.word();
        return HanRomanizer.romanize(line, new HanRomanizer.Readings() {
            @Nullable
            @Override
            public String word(String word) {
                return table != null ? table.reading(word) : null;
            }

            @Override
            public List<WordReadingTable.Candidate> candidates(String word) {
                return table != null ? table.readings(word) : List.of();
            }

            @Nullable
            @Override
            public String character(char c) {
                return RimeDictionaryStore.reading(c);
            }
        });
    }
}
