/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils;

import androidx.annotation.Nullable;

import java.util.regex.Pattern;

/**
 * Compares the shown text of a community post with the text of its element.
 */
public final class PostTexts {

    /** The shown text can join the lines of the post text, or show invisible format characters. */
    private static final Pattern WHITESPACE_PATTERN = Pattern.compile("[\\s\\p{Cf}]+");

    private PostTexts() {
    }

    public static String normalize(CharSequence text) {
        return WHITESPACE_PATTERN.matcher(text).replaceAll(" ").trim();
    }

    /**
     * @param minLength Length from which the start of a text is long enough to find the text.
     * @return The normalized start of a text cut off with an ellipsis, such as a long post text
     *         followed by Read more, or null if the text is not cut off.
     */
    @Nullable
    public static String getCutOffStart(String text, int minLength) {
        int index = text.indexOf("...");
        if (index < 0) {
            index = text.indexOf('…');
        }
        return index >= minLength ? normalize(text.substring(0, index)) : null;
    }
}
