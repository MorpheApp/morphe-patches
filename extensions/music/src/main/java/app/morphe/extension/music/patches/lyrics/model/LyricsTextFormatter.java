/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4002
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import app.morphe.extension.music.patches.lyrics.utils.CharactersConverter;

/** Final, display-only lyric cleanup, including an old-to-new UTF-16 offset map. */
public final class LyricsTextFormatter {
    /** Han-form direction: none, or follow the translation target language. */
    public static final int HAN_NONE = 0;
    /** Shapes a Han character Traditional. */
    public static final int HAN_TRADITIONAL = 1;
    /** Shapes a Han character Simplified. */
    public static final int HAN_SIMPLIFIED = -1;

    /** The pronoun "I" in its contracted forms, which no other language spells this way. */
    private static final Set<String> I_CONTRACTIONS = Set.of(
            "i'm", "i've", "i'll", "i'd", "i'ma", "i'd've", "i'll've");

    /**
     * A lone "i" is also a word in Polish, Czech, Croatian, Italian, Catalan and more, so it is
     * only taken for the pronoun on a line that also holds one of these English words.
     */
    private static final Set<String> ENGLISH_CUES = Set.of(
            "the", "you", "you're", "your", "and", "is", "not", "don't", "can't", "it's", "that",
            "what", "with", "know", "just", "when", "this", "want", "never", "love");

    private static final Set<String> KEEP_LOWERCASE = Set.of(
            "i.e", "e.g", "etc", "a.m", "p.m", "vs", "cf", "ej", "p.ej",
            "т.д", "т.п", "т.е", "н.э", "напр", "гг", "вв",
            "π.χ", "λ.χ", "μ.χ", "κ.λπ", "κλπ", "κ.ά", "κ.ο.κ",
            "κ.τ.λ", "δηλ", "βλ", "αρ", "σελ", "τ.μ", "π.μ", "μ.μ", "χλμ", "κεφ");

    private static final Set<String> UPPERCASE_TOKENS = Set.of(
            "tv", "tvs", "dj", "djs", "cd", "cds", "dvd", "dvds", "usb", "usbs",
            "ok", "usa", "u.s.a", "uk", "u.k", "nyc", "vip", "faq", "faqs",
            "pdf", "pdfs", "url", "urls", "gps", "dna",
            "otan", "oms", "fmi", "ong", "eua", "ceo",
            "тв", "сша", "рф", "оон", "ес", "нато", "фсб", "мвд", "мгу",
            "кгб", "нло", "снг", "ссср", "єс",
            "εε", "οηε", "νατο", "ηπα", "δντ", "ποε", "εκτ", "δεη", "ερτ", "ελτα");

    private LyricsTextFormatter() {
    }

    public static Result format(String input, boolean capitalize, boolean strip) {
        return format(input, capitalize, strip, HAN_NONE);
    }

    /**
     * Shaping of the final display text. {@code hanMode} converts each Han code point between the
     * two writing systems as the last step, so the returned offset table still maps the original.
     */
    public static Result format(String input, boolean capitalize, boolean strip, int hanMode) {
        final String text = input == null ? "" : input;
        final boolean[] remove = new boolean[text.length()];
        if (strip) {
            int lineStart = 0;
            while (lineStart <= text.length()) {
                int end = text.indexOf('\n', lineStart);
                if (end < 0) end = text.length();
                for (int at = end; at > lineStart; ) {
                    final int cp = text.codePointBefore(at);
                    final int start = at - Character.charCount(cp);
                    if (!isPunctuation(cp) && !Character.isWhitespace(cp)
                            && !Character.isSpaceChar(cp)) break;
                    if (isRedundant(cp) && !isEllipsisDot(text, start, at, cp)) {
                        for (int i = start; i < at; i++) remove[i] = true;
                    }
                    at = start;
                }
                if (end == text.length()) break;
                lineStart = end + 1;
            }
        }
        final StringBuilder out = new StringBuilder(text.length());
        final int[] offsets = new int[text.length() + 1];
        final boolean[] skipFirstCase = new boolean[text.length()];
        final boolean[] forceUpper = new boolean[text.length()];
        if (capitalize) {
            final List<int[]> tokens = tokens(text);
            boolean english = false;
            for (int[] token : tokens) {
                final String key = tokenKey(text.substring(token[0], token[1]));
                if (I_CONTRACTIONS.contains(key) || ENGLISH_CUES.contains(key)) {
                    english = true;
                    break;
                }
            }
            for (int[] token : tokens) {
                final int at = token[0];
                final int tokenEnd = token[1];
                final String word = text.substring(at, tokenEnd);
                final String key = tokenKey(word);
                if (KEEP_LOWERCASE.contains(key) || isMixedCase(word)) {
                    for (int i = at; i < tokenEnd; i++) skipFirstCase[i] = true;
                } else if (UPPERCASE_TOKENS.contains(key)) {
                    for (int i = at; i < tokenEnd; i++) forceUpper[i] = true;
                } else if (I_CONTRACTIONS.contains(key) || (english && key.equals("i"))) {
                    forceUpper[at] = true;
                }
            }
        }
        boolean firstCased = true;
        for (int at = 0; at < text.length(); ) {
            final int cp = text.codePointAt(at);
            final int end = at + Character.charCount(cp);
            for (int i = at; i < end; i++) offsets[i] = out.length();
            if (!remove[at]) {
                final String own = hanMode == HAN_NONE || !isHan(cp)
                        ? text.substring(at, end)
                        : hanMode == HAN_TRADITIONAL
                          ? CharactersConverter.toTraditional(text.substring(at, end))
                          : CharactersConverter.toSimplified(text.substring(at, end));
                final boolean casedHere = capitalize && firstCased
                        && (Character.isLowerCase(cp) || Character.isUpperCase(cp)
                            || Character.isTitleCase(cp));
                if ((casedHere && !skipFirstCase[at]) || forceUpper[at]) {
                    out.append(own.toUpperCase(Locale.ROOT));
                } else {
                    out.append(own);
                }
                if (casedHere) {
                    firstCased = false;
                }
            }
            if (cp == '\n') firstCased = true;
            offsets[end] = out.length();
            at = end;
        }
        return new Result(out.toString(), offsets);
    }

    /** The start and end of each word that begins with a letter. */
    private static List<int[]> tokens(String text) {
        final List<int[]> tokens = new ArrayList<>();
        for (int at = 0; at < text.length(); ) {
            final int cp = text.codePointAt(at);
            if (Character.isLetter(cp) && (at == 0 || !isTokenChar(text.codePointBefore(at)))) {
                final int tokenEnd = tokenEnd(text, at);
                tokens.add(new int[]{at, tokenEnd});
                at = tokenEnd;
            } else {
                at += Character.charCount(cp);
            }
        }
        return tokens;
    }

    private static boolean isTokenChar(int cp) {
        return Character.isLetterOrDigit(cp) || cp == '\'' || cp == '’';
    }

    private static int tokenEnd(String text, int at) {
        int end = at;
        while (end < text.length()) {
            final int cp = text.codePointAt(end);
            if (isTokenChar(cp)) {
                end += Character.charCount(cp);
            } else if (cp == '.' && end + 1 < text.length()
                    && Character.isLetter(text.codePointAt(end + 1))) {
                end++;
            } else {
                break;
            }
        }
        return end;
    }

    private static String tokenKey(String token) {
        return token.replace('’', '\'').toLowerCase(Locale.ROOT);
    }

    private static boolean isMixedCase(String token) {
        boolean upper = false;
        boolean lower = false;
        for (int i = 1; i < token.length(); i++) {
            final char c = token.charAt(i);
            if (Character.isUpperCase(c)) {
                upper = true;
            } else if (Character.isLowerCase(c)) {
                lower = true;
            }
        }
        return upper && lower;
    }

    private static boolean isHan(int cp) {
        return Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN;
    }

    /**
     * Whether the code point is punctuation in the Unicode sense, which is what both the stripped
     * line end and the version suffix look for.
     */
    public static boolean isPunctuation(int cp) {
        return switch (Character.getType(cp)) {
            case Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION,
                 Character.START_PUNCTUATION, Character.END_PUNCTUATION,
                 Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION,
                 Character.OTHER_PUNCTUATION -> true;
            default -> false;
        };
    }

    /** A conservative semantic allowlist within Unicode punctuation, not a \p{P} deletion. */
    private static boolean isRedundant(int cp) {
        if (Character.getType(cp) != Character.OTHER_PUNCTUATION
                || Character.isMirrored(cp) || cp == '\'' || cp == '"') return false;
        final String name = Character.getName(cp);
        if (name == null || name.contains("QUESTION") || name.contains("EXCLAMATION")
                || name.contains("INTERROBANG") || name.contains("ELLIPSIS")
                || name.contains("QUOTATION") || name.contains("APOSTROPHE")) return false;
        return name.contains("FULL STOP") || name.endsWith("COMMA")
                || name.endsWith("SEMICOLON") || name.endsWith("COLON")
                || name.endsWith("DANDA") || cp == 0x2024;
    }

    private static boolean isEllipsisDot(String text, int start, int end, int cp) {
        final String name = Character.getName(cp);
        if (cp != 0x2024 && (name == null || !name.contains("FULL STOP"))) return false;
        return (start > 0 && text.codePointBefore(start) == cp)
                || (end < text.length() && text.codePointAt(end) == cp);
    }

    /**
     * Formats the words of a line as one text, so the syllables of a word are not taken for words
     * of their own.
     *
     * @return The trimmed text of each word.
     */
    public static List<String> formatWords(List<Word> words, boolean capitalize, int hanMode) {
        final List<String> texts = new ArrayList<>(words.size());
        for (Word word : words) {
            final String text = word.text() == null ? "" : word.text();
            texts.add(word.endsWithSpace() ? text + ' ' : text);
        }
        return formatParts(texts, capitalize, hanMode);
    }

    /**
     * Same as {@link #formatWords}, for parts that contain the spaces between them.
     */
    public static List<String> formatParts(List<String> parts, boolean capitalize, int hanMode) {
        final Result formatted = format(String.join("", parts), capitalize, false, hanMode);
        final List<String> result = new ArrayList<>(parts.size());
        int start = 0;
        for (String part : parts) {
            final int end = start + part.length();
            result.add(formatted.text().substring(
                    formatted.offset(start), formatted.offset(end)).trim());
            start = end;
        }
        return result;
    }

    public record Result(String text, int[] offsets) {
        public int offset(int original) {
            return original < 0 ? original : offsets[Math.min(original, offsets.length - 1)];
        }
    }
}
