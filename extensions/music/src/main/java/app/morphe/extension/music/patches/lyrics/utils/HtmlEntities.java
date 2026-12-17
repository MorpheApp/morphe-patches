/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.utils;

import androidx.annotation.Nullable;

import java.util.Locale;

/**
 * Decodes common HTML and XML character references in raw lyric text without double-unescaping
 * escaped sequences such as {@code &amp;apos;}.
 */
public final class HtmlEntities {

    private static final int MAX_ENTITY_BODY_LENGTH = 12;

    private HtmlEntities() {
    }

    /** Returns {@code text} with named and numeric HTML/XML entities decoded, or {@code null} when null. */
    @Nullable
    public static String decode(@Nullable String text) {
        if (text == null || text.isEmpty() || text.indexOf('&') < 0) {
            return text;
        }
        final int length = text.length();
        StringBuilder out = null;
        int copied = 0;
        int i = 0;
        while (i < length) {
            final int amp = text.indexOf('&', i);
            if (amp < 0) {
                break;
            }
            final int semi = text.indexOf(';', amp + 1);
            if (semi < 0) {
                break;
            }
            final int bodyLen = semi - (amp + 1);
            if (bodyLen <= 0 || bodyLen > MAX_ENTITY_BODY_LENGTH || hasBreakChar(text, amp + 1, semi)) {
                i = amp + 1;
                continue;
            }
            final String decoded = resolveEntity(text.substring(amp + 1, semi));
            if (decoded == null) {
                i = semi + 1;
                continue;
            }
            if (out == null) {
                out = new StringBuilder(length);
            }
            out.append(text, copied, amp).append(decoded);
            copied = semi + 1;
            i = semi + 1;
        }
        if (out == null) {
            return text;
        }
        out.append(text, copied, length);
        return out.toString();
    }

    private static boolean hasBreakChar(String text, int start, int end) {
        for (int i = start; i < end; i++) {
            final char c = text.charAt(i);
            if (c == '&' || Character.isWhitespace(c)) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    private static String resolveEntity(String body) {
        if (body.charAt(0) == '#') {
            return decodeNumericEntity(body);
        }
        return switch (body.toLowerCase(Locale.ROOT)) {
            case "apos" -> "'";
            case "quot" -> "\"";
            case "amp" -> "&";
            case "lt" -> "<";
            case "gt" -> ">";
            case "nbsp" -> "\u00A0";
            case "rsquo" -> "\u2019";
            case "lsquo" -> "\u2018";
            case "rdquo" -> "\u201D";
            case "ldquo" -> "\u201C";
            case "ndash" -> "\u2013";
            case "mdash" -> "\u2014";
            case "hellip" -> "\u2026";
            default -> null;
        };
    }

    @Nullable
    private static String decodeNumericEntity(String body) {
        if (body.length() < 2) {
            return null;
        }
        final int radix;
        final String digits;
        final char second = body.charAt(1);
        if (second == 'x' || second == 'X') {
            if (body.length() < 3) {
                return null;
            }
            radix = 16;
            digits = body.substring(2);
        } else {
            radix = 10;
            digits = body.substring(1);
        }
        final char firstDigit = digits.charAt(0);
        if (firstDigit == '+' || firstDigit == '-') {
            return null;
        }
        try {
            final int codePoint = Integer.parseInt(digits, radix);
            if (codePoint <= 0
                    || !Character.isValidCodePoint(codePoint)
                    || (codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE)) {
                return null;
            }
            return new String(Character.toChars(codePoint));
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
