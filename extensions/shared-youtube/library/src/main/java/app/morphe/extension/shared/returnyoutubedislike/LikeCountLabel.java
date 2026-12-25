/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.returnyoutubedislike;

/**
 * The like count in the accessibility label of a like button.
 */
final class LikeCountLabel {

    /**
     * The label has no number, because the creator hides the likes.
     */
    static final long HIDDEN = -1;

    /**
     * The number is not a whole count, such as a compact "2,5K".
     */
    static final long UNKNOWN = -2;

    private LikeCountLabel() {
    }

    /**
     * Reads the like count from a label such as "like this video along with 2,589 other people".
     *
     * @return The count, {@link #HIDDEN} or {@link #UNKNOWN}.
     */
    static long parse(String label) {
        final int length = label.length();
        int index = 0;
        while (index < length && !Character.isDigit(label.charAt(index))) {
            index++;
        }
        if (index == length) {
            return HIDDEN;
        }

        long count = 0;
        int digitsSinceSeparator = 0;
        boolean hasSeparator = false;
        for (; index < length; index++) {
            final char c = label.charAt(index);
            if (Character.isDigit(c)) {
                if (count > Long.MAX_VALUE / 10) {
                    return UNKNOWN;
                }
                count = count * 10 + Character.digit(c, 10);
                digitsSinceSeparator++;
                continue;
            }
            // Swiss style grouping uses either apostrophe.
            final boolean isSeparator = c == ',' || c == '.' || c == '\'' || c == '’'
                    || Character.isSpaceChar(c);
            if (!isSeparator || index + 1 >= length || !Character.isDigit(label.charAt(index + 1))) {
                break;
            }
            // Grouping separators always split groups of three, anything else is a decimal.
            if (hasSeparator && digitsSinceSeparator != 3) {
                return UNKNOWN;
            }
            hasSeparator = true;
            digitsSinceSeparator = 0;
        }

        if (hasSeparator && digitsSinceSeparator != 3) {
            return UNKNOWN;
        }
        return count;
    }
}
