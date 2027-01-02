/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.misc;

import java.util.Locale;
import java.util.regex.Pattern;

public final class MediaTime {

    /**
     * Seconds, m:ss or h:mm:ss. Only the first part can be 60 or more.
     */
    private static final Pattern TIMESTAMP = Pattern.compile("[0-9]{1,6}(?::[0-5]?[0-9]){0,2}");

    /**
     * Invisible characters, such as the text direction marks apps add for right to left languages.
     */
    private static final Pattern FORMAT_CHARACTERS = Pattern.compile("\\p{Cf}+");

    /**
     * Enough for hh:mm:ss.
     */
    private static final int MAX_TYPED_DIGITS = 6;

    private MediaTime() {
    }

    /**
     * @return The time as the video player shows it, such as 0:05, 12:34 or 1:02:03.
     *         A negative time is shown as 0:00.
     */
    public static String format(long milliseconds) {
        final long seconds = Math.max(0, milliseconds) / 1000;
        final long hours = seconds / 3600;
        final long minutes = (seconds / 60) % 60;
        return hours > 0
                ? String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds % 60)
                : String.format(Locale.ROOT, "%d:%02d", minutes, seconds % 60);
    }

    /**
     * @return The time in milliseconds, or -1 if the text is not a valid timestamp.
     */
    public static long parse(CharSequence text) {
        String timestamp = FORMAT_CHARACTERS.matcher(text).replaceAll("").trim();
        if (!TIMESTAMP.matcher(timestamp).matches()) return -1;

        long seconds = 0;
        for (String part : timestamp.split(":")) {
            seconds = seconds * 60 + Long.parseLong(part);
        }
        return seconds * 1000;
    }

    /**
     * Groups typed digits from the right, so 123 is 1:23 and 12345 is 1:23:45.
     */
    public static String formatTyped(CharSequence text) {
        StringBuilder digits = new StringBuilder(text.toString().replaceAll("[^0-9]", ""));
        if (digits.length() > MAX_TYPED_DIGITS) digits.setLength(MAX_TYPED_DIGITS);
        for (int i = digits.length() - 2; i > 0; i -= 2) {
            digits.insert(i, ':');
        }
        return digits.toString();
    }
}
