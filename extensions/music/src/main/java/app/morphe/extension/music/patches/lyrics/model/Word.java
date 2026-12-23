/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2625
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.model;

import androidx.annotation.Nullable;

import java.util.List;

public record Word(long startMs, long endMs, String text, @Nullable String romaji,
                   boolean endsWithSpace, @Nullable String ruby) {

    public Word(long startMs, long endMs, String text, @Nullable String romaji, boolean endsWithSpace) {
        this(startMs, endMs, text, romaji, endsWithSpace, null);
    }

    public Word(long startMs, long endMs, String text) {
        this(startMs, endMs, text, null, false, null);
    }

    /**
     * @return The text of the words, with a space after each word that ends with one.
     */
    public static String join(List<Word> words) {
        StringBuilder text = new StringBuilder();
        for (int i = 0, last = words.size() - 1; i <= last; i++) {
            Word word = words.get(i);
            text.append(word.text());
            if (word.endsWithSpace() && i < last) {
                text.append(' ');
            }
        }
        return text.toString();
    }

    public Word withEndMs(long endMs) {
        return new Word(startMs, endMs, text, romaji, endsWithSpace, ruby);
    }

    public Word withText(String text) {
        return new Word(startMs, endMs, text, romaji, endsWithSpace, ruby);
    }

    public Word withRomaji(@Nullable String romaji) {
        return new Word(startMs, endMs, text, romaji, endsWithSpace, ruby);
    }

    public Word withEndsWithSpace(boolean endsWithSpace) {
        return new Word(startMs, endMs, text, romaji, endsWithSpace, ruby);
    }

    public Word withRuby(@Nullable String ruby) {
        return new Word(startMs, endMs, text, romaji, endsWithSpace, ruby);
    }
}
