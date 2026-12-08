/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.languagelearning;

import androidx.annotation.Nullable;

/**
 * Where one word ends and the next begins.
 *
 * <p>Shared so that the word a tap defines and the word a colour is drawn on are the same word.
 */
final class Words {

    /**
     * Characters that belong to a word beyond letters and digits, so that a word is not cut at an
     * apostrophe or a hyphen inside it.
     */
    private static final String WORD_CHARACTERS = "'’-";

    private Words() {
    }

    static boolean isWordCharacter(char c) {
        return Character.isLetterOrDigit(c) || WORD_CHARACTERS.indexOf(c) >= 0;
    }

    /**
     * @return The first character of the word containing {@code offset}, or -1 if that character is
     * not part of a word.
     */
    static int startOfWord(CharSequence text, int offset) {
        if (offset < 0 || offset >= text.length() || !isWordCharacter(text.charAt(offset))) {
            return -1;
        }

        int start = offset;
        while (start > 0 && isWordCharacter(text.charAt(start - 1))) {
            start--;
        }
        return start;
    }

    /**
     * @return One past the last character of the word starting at {@code start}.
     */
    static int endOfWord(CharSequence text, int start) {
        int end = start;
        while (end < text.length() && isWordCharacter(text.charAt(end))) {
            end++;
        }
        return end;
    }

    /**
     * Trims the characters that only count as part of a word in the middle of one.
     *
     * @return The word between {@code start} and {@code end}, or null if nothing is left of it.
     */
    @Nullable
    static String trimmed(CharSequence text, int start, int end) {
        while (start < end && !Character.isLetterOrDigit(text.charAt(start))) {
            start++;
        }
        while (end > start && !Character.isLetterOrDigit(text.charAt(end - 1))) {
            end--;
        }

        return end > start ? text.subSequence(start, end).toString() : null;
    }
}
