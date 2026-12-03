/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.learning;

import java.text.BreakIterator;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Splits a title into the words that say what a video is about, in any language.
 * <ul>
 * <li>A word is a run of letters, digits and combining marks. The marks matter: Hindi, Bengali, Tamil,
 * Thai, Arabic and many more write vowels as marks, so dropping them shreds every word.
 * <li>Text is folded with NFKC, so full width and compatibility forms match the plain ones.
 * <li>Arabic vowel marks and the elongation stroke are removed, because writers use them inconsistently.
 * <li>Chinese and Japanese have no spaces, so they are split into overlapping pairs of characters.
 * <li>Thai, Lao, Khmer and Burmese are split with the dictionary of the platform, with pairs as the fallback.
 * <li>Only words in plain Latin letters are stemmed, with {@link EnglishStemmer}, because the stemmer only
 * knows English.
 * </ul>
 * No Android imports, so this can be unit tested.
 */
final class Tokenizer {

    /** In code points, so a word of the Hindi alphabet is not measured by its marks. */
    static final int MIN_TOKEN_LENGTH = 3;

    private static final int ZERO_WIDTH_NON_JOINER = 0x200C;
    private static final int ZERO_WIDTH_JOINER = 0x200D;

    static List<String> tokenize(String text) {
        final List<String> result = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return result;
        }
        final String folded = Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        final StringBuilder word = new StringBuilder();
        final int length = folded.length();
        for (int i = 0; i < length; ) {
            final int cp = folded.codePointAt(i);
            i += Character.charCount(cp);
            if (isIgnorable(cp)) {
                continue;
            }
            if (Character.isLetterOrDigit(cp) || (word.length() > 0 && (isMark(cp) || isJoiner(cp)))) {
                word.appendCodePoint(cp);
            } else if (word.length() > 0) {
                addWord(word.toString(), result);
                word.setLength(0);
            }
        }
        if (word.length() > 0) {
            addWord(word.toString(), result);
        }
        return result;
    }

    private static boolean isIgnorable(int cp) {
        return cp == 0x0640 // Arabic elongation stroke.
                || (cp >= 0x064B && cp <= 0x065F) // Arabic vowel marks.
                || cp == 0x0670;
    }

    private static boolean isMark(int cp) {
        final int type = Character.getType(cp);
        return type == Character.NON_SPACING_MARK
                || type == Character.COMBINING_SPACING_MARK
                || type == Character.ENCLOSING_MARK;
    }

    private static boolean isJoiner(int cp) {
        return cp == ZERO_WIDTH_JOINER || cp == ZERO_WIDTH_NON_JOINER;
    }

    private enum Kind { NORMAL, PAIRS, DICTIONARY }

    private static Kind kindOf(int cp) {
        switch (Character.UnicodeScript.of(cp)) {
            case HAN:
            case HIRAGANA:
            case KATAKANA:
                return Kind.PAIRS;
            case THAI:
            case LAO:
            case KHMER:
            case MYANMAR:
                return Kind.DICTIONARY;
            default:
                return Kind.NORMAL;
        }
    }

    /** A word can hold text of more than one script, such as "iPhone手机", so it is cut where the kind changes. */
    private static void addWord(String word, List<String> out) {
        int start = 0;
        Kind kind = null;
        for (int i = 0; i < word.length(); ) {
            final int cp = word.codePointAt(i);
            final Kind current = kindOf(cp);
            // Marks and joiners belong to the letter before them.
            final boolean attached = i > start && (isMark(cp) || isJoiner(cp));
            if (kind == null) {
                kind = current;
            } else if (!attached && current != kind) {
                addSegment(word.substring(start, i), kind, out);
                start = i;
                kind = current;
            }
            i += Character.charCount(cp);
        }
        if (kind != null) {
            addSegment(word.substring(start), kind, out);
        }
    }

    private static void addSegment(String segment, Kind kind, List<String> out) {
        switch (kind) {
            case PAIRS:
                addPairs(segment, out);
                return;
            case DICTIONARY:
                addDictionaryWords(segment, out);
                return;
            default:
                addPlainWord(segment, out);
        }
    }

    private static void addPairs(String segment, List<String> out) {
        final int[] cps = segment.codePoints().toArray();
        if (cps.length == 1) {
            out.add(segment);
        }
        for (int i = 0; i + 1 < cps.length; i++) {
            out.add(new String(cps, i, 2));
        }
    }

    private static void addDictionaryWords(String segment, List<String> out) {
        if (segment.codePointCount(0, segment.length()) < 2 * MIN_TOKEN_LENGTH) {
            addPlainWord(segment, out); // Too short to hold two words.
            return;
        }
        final int before = out.size();
        final BreakIterator breaker = BreakIterator.getWordInstance(dictionaryLocale(segment));
        breaker.setText(segment);
        int start = breaker.first();
        for (int end = breaker.next(); end != BreakIterator.DONE; start = end, end = breaker.next()) {
            addPlainWord(segment.substring(start, end), out);
        }
        if (out.size() == before) {
            addPairs(segment, out); // The platform has no dictionary for this text.
        }
    }

    /** Some platforms only use the dictionary of a script when asked for the language that writes it. */
    private static Locale dictionaryLocale(String segment) {
        switch (Character.UnicodeScript.of(segment.codePointAt(0))) {
            case THAI:
                return Locale.forLanguageTag("th");
            case LAO:
                return Locale.forLanguageTag("lo");
            case KHMER:
                return Locale.forLanguageTag("km");
            case MYANMAR:
                return Locale.forLanguageTag("my");
            default:
                return Locale.ROOT;
        }
    }

    private static void addPlainWord(String word, List<String> out) {
        if (word.codePointCount(0, word.length()) < MIN_TOKEN_LENGTH || StopWords.contains(word)) {
            return;
        }
        final String token = isPlainLatin(word) ? EnglishStemmer.stem(word) : word;
        if (token.length() >= MIN_TOKEN_LENGTH && !StopWords.contains(token) && !isNumber(token)) {
            out.add(token);
        }
    }

    private static boolean isPlainLatin(String word) {
        for (int i = 0; i < word.length(); i++) {
            final char c = word.charAt(i);
            if ((c < 'a' || c > 'z') && (c < '0' || c > '9')) {
                return false;
            }
        }
        return true;
    }

    private static boolean isNumber(String s) {
        for (int i = 0; i < s.length(); ) {
            final int cp = s.codePointAt(i);
            if (!Character.isDigit(cp)) return false;
            i += Character.charCount(cp);
        }
        return true;
    }

    private Tokenizer() {
    }
}
