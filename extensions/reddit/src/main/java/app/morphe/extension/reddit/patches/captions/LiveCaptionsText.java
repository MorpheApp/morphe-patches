/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches.captions;

import java.util.Locale;

final class LiveCaptionsText {

    private static final int MIN_WORDS_FOR_FULL_STOP = 4;

    private LiveCaptionsText() {
    }

    static boolean isFillerOnly(String raw) {
        if (raw == null || raw.isEmpty()) {
            return false;
        }
        boolean foundWord = false;
        StringBuilder word = new StringBuilder();
        final int len = raw.length();
        for (int i = 0; i <= len; ) {
            final int cp = i < len ? raw.codePointAt(i) : ' ';
            if (Character.isWhitespace(cp)) {
                if (word.length() > 0) {
                    String normalized = word.toString().toLowerCase(Locale.ROOT);
                    if (!isFillerWord(normalized)) {
                        return false;
                    }
                    foundWord = true;
                    word.setLength(0);
                }
            } else if (Character.isLetterOrDigit(cp)) {
                word.appendCodePoint(cp);
            }
            i += i < len ? Character.charCount(cp) : 1;
        }
        return foundWord;
    }

    private static boolean isFillerWord(String word) {
        return switch (word) {
            case "uh", "um", "uhm", "er", "erm", "hmm", "hm", "mm" -> true;
            default -> false;
        };
    }

    static String formatFinal(String raw) {
        String formatted = formatCore(raw, true);
        if (formatted.isEmpty()) {
            return formatted;
        }
        if (shouldAppendFullStop(formatted)) {
            return formatted + ".";
        }
        return formatted;
    }

    static String formatPartial(String raw, boolean startsSentence) {
        return formatCore(raw, startsSentence);
    }

    private static String formatCore(String raw, boolean startsSentence) {
        if (raw == null) {
            return "";
        }
        String collapsed = collapseWhitespace(raw);
        if (collapsed.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(collapsed.length() + 8);
        final int len = collapsed.length();
        boolean capNext = startsSentence;

        for (int i = 0; i < len; ) {
            final int cp = collapsed.codePointAt(i);
            final int charCount = Character.charCount(cp);

            if (isPunctuation(cp)) {
                while (out.length() > 0 && out.charAt(out.length() - 1) == ' ') {
                    out.deleteCharAt(out.length() - 1);
                }
                out.appendCodePoint(cp);
                final int nextIdx = i + charCount;
                if (nextIdx < len) {
                    final int nextCp = collapsed.codePointAt(nextIdx);
                    if ((cp == '.' || cp == '!' || cp == '?') && Character.isWhitespace(nextCp)) {
                        capNext = true;
                    }
                    if (cp != '.' && Character.isLetter(nextCp)) {
                        out.append(' ');
                    }
                }
                i = nextIdx;
                continue;
            }

            if (capNext && Character.isLetter(cp)) {
                out.appendCodePoint(Character.toUpperCase(cp));
                capNext = false;
            } else {
                out.appendCodePoint(cp);
                if (Character.isLetterOrDigit(cp)) {
                    capNext = false;
                }
            }
            i += charCount;
        }
        return out.toString().trim();
    }

    private static String collapseWhitespace(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        boolean inSpace = true;
        final int len = raw.length();
        for (int i = 0; i < len; ) {
            final int cp = raw.codePointAt(i);
            final int charCount = Character.charCount(cp);
            if (Character.isWhitespace(cp)) {
                if (!inSpace) {
                    sb.append(' ');
                    inSpace = true;
                }
            } else {
                sb.appendCodePoint(cp);
                inSpace = false;
            }
            i += charCount;
        }
        int end = sb.length();
        while (end > 0 && sb.charAt(end - 1) == ' ') {
            end--;
        }
        sb.setLength(end);
        return sb.toString();
    }

    private static boolean isPunctuation(int cp) {
        return cp == ',' || cp == '.' || cp == '!' || cp == '?' || cp == ';' || cp == ':';
    }

    private static boolean shouldAppendFullStop(String text) {
        if (countWords(text) < MIN_WORDS_FOR_FULL_STOP) {
            return false;
        }
        final int len = text.length();
        final int lastCp = text.codePointBefore(len);
        if (!Character.isLetterOrDigit(lastCp)) {
            return false;
        }
        int lastLetterCp = -1;
        for (int i = len; i > 0; ) {
            final int cp = text.codePointBefore(i);
            if (Character.isLetter(cp)) {
                lastLetterCp = cp;
                break;
            }
            i -= Character.charCount(cp);
        }
        if (lastLetterCp < 0) {
            return false;
        }
        Character.UnicodeScript script = Character.UnicodeScript.of(lastLetterCp);
        return script == Character.UnicodeScript.LATIN
                || script == Character.UnicodeScript.CYRILLIC
                || script == Character.UnicodeScript.GREEK;
    }

    private static int countWords(String text) {
        int words = 0;
        boolean inWord = false;
        final int len = text.length();
        for (int i = 0; i < len; ) {
            final int cp = text.codePointAt(i);
            if (Character.isWhitespace(cp)) {
                inWord = false;
            } else if (!inWord) {
                words++;
                inWord = true;
            }
            i += Character.charCount(cp);
        }
        return words;
    }
}
