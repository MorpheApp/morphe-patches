/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2625
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.model;

import androidx.annotation.Nullable;

/** Carries a hidden link alongside a credit line, opened when that line is tapped. */
public final class CreditLink {

    private static final String MARKER = "\u200B\u200B";

    private CreditLink() {
    }

    /** The credit text with a hidden URL attached, opened when that line is tapped. */
    public static String withUrl(String text, String url) {
        return text + MARKER + url;
    }

    /** The visible text, with the marker and hidden URL removed. */
    public static String strip(@Nullable String line) {
        if (line == null) {
            return null;
        }
        int index = line.indexOf(MARKER);
        return index < 0 ? line : line.substring(0, index);
    }

    /** Decodes a line, or returns {@code null} when it carries no usable link. */
    @Nullable
    public static Decoded decode(@Nullable String line) {
        if (line == null) {
            return null;
        }
        int index = line.indexOf(MARKER);
        if (index < 0) {
            return null;
        }
        final String text = line.substring(0, index);
        final String url = line.substring(index + MARKER.length()).trim();
        if (text.isEmpty() || !(url.startsWith("https://") || url.startsWith("http://"))) {
            return null;
        }
        return new Decoded(text, url);
    }

    public record Decoded(String text, String url) {
    }
}
