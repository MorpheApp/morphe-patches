/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.learning;

import androidx.annotation.Nullable;

/**
 * The Snowball English stemmer, also called Porter2, written from the published description of the
 * algorithm, https://snowballstem.org/algorithms/english/stemmer.html. It follows the current revision
 * of the algorithm, and gives the same stems as the reference implementation for its whole published
 * test vocabulary, https://github.com/snowballstem/snowball-data/tree/master/english.
 * <p>
 * It cuts a lower case English word down to a stem, so that "movie" and "movies", or "make" and
 * "making", are learned as one word. A stem is not always a word: "movies" becomes "movi". That is
 * fine for matching, but a stem should not be shown to a person as if it were the word.
 * <p>
 * Input is expected in lower case. Digits and other characters are carried through unchanged.
 * No Android imports, so this can be unit tested.
 */
final class EnglishStemmer {

    private static final String[] STEP_1A_SUFFIXES = {"sses", "ied", "ies", "us", "ss", "s"};
    private static final String[] STEP_1B_SUFFIXES = {"eedly", "ingly", "edly", "eed", "ing", "ed"};
    private static final String[] STEP_2_SUFFIXES = {
            "ational", "fulness", "iveness", "ization", "ousness", "biliti", "lessli", "tional",
            "alism", "aliti", "ation", "entli", "fulli", "iviti", "ogist", "ousli", "abli", "alli",
            "anci", "enci", "izer", "ator", "bli", "ogi", "li"};
    private static final String[] STEP_3_SUFFIXES = {
            "ational", "tional", "alize", "icate", "iciti", "ative", "ical", "ness", "ful"};
    private static final String[] STEP_4_SUFFIXES = {
            "ement", "able", "ance", "ence", "ible", "ment", "ant", "ent", "ion", "ism", "ate", "iti",
            "ous", "ive", "ize", "al", "er", "ic"};
    private static final String[] DOUBLE_LETTERS = {"bb", "dd", "ff", "gg", "mm", "nn", "pp", "rr", "tt"};

    /** Words that start with one of these have their first region start after it. */
    private static final String[] REGION_PREFIXES = {
            "arsen", "commun", "emerg", "gener", "inter", "later", "organ", "past", "univers"};

    /** "exceed", "proceed" and "succeed" keep their "eed", other words lose it when it is a suffix. */
    private static final String[] KEEP_BEFORE_EED = {"succ", "proc", "exc"};

    /** "evening", "canning", "inning", "earring", "herring" and "outing" keep their "ing". */
    private static final String[] KEEP_BEFORE_ING = {"even", "cann", "inn", "earr", "herr", "out"};

    static String stem(String word) {
        if (word.length() <= 2) {
            return word;
        }
        final String exception = exceptionalStem(word);
        if (exception != null) {
            return exception;
        }

        final StringBuilder w = new StringBuilder(word);
        if (w.charAt(0) == '\'') {
            w.deleteCharAt(0);
        }
        markConsonantY(w);

        final int p1 = startOfFirstRegion(w);
        final int p2 = endOfRegion(w, p1);

        step0(w);
        step1a(w);
        step1b(w, p1);
        step1c(w);
        step2(w, p1);
        step3(w, p1, p2);
        step4(w, p2);
        step5(w, p1, p2);

        for (int i = 0; i < w.length(); i++) {
            if (w.charAt(i) == 'Y') {
                w.setCharAt(i, 'y');
            }
        }
        return w.toString();
    }

    @Nullable
    private static String exceptionalStem(String w) {
        switch (w) {
            case "skis": return "ski";
            case "skies": return "sky";
            case "dying": return "die";
            case "lying": return "lie";
            case "tying": return "tie";
            case "idly": return "idl";
            case "gently": return "gentl";
            case "ugly": return "ugli";
            case "early": return "earli";
            case "only": return "onli";
            case "singly": return "singl";
            case "sky":
            case "news":
            case "howe":
            case "atlas":
            case "cosmos":
            case "bias":
            case "andes":
                return w;
            default:
                return null;
        }
    }

    /** A "y" at the start, or after a vowel, is a consonant. It is written "Y" until the end. */
    private static void markConsonantY(StringBuilder w) {
        if (w.length() > 0 && w.charAt(0) == 'y') {
            w.setCharAt(0, 'Y');
        }
        for (int i = 1; i < w.length(); i++) {
            if (w.charAt(i) == 'y' && isVowel(w.charAt(i - 1))) {
                w.setCharAt(i, 'Y');
            }
        }
    }

    private static int startOfFirstRegion(CharSequence w) {
        for (String prefix : REGION_PREFIXES) {
            if (startsWith(w, prefix)) {
                return prefix.length();
            }
        }
        return endOfRegion(w, 0);
    }

    /**
     * The index after the first non-vowel that follows a vowel, looking from {@code from}.
     * The word length if there is none.
     */
    private static int endOfRegion(CharSequence w, int from) {
        final int length = w.length();
        int i = from;
        while (i < length && !isVowel(w.charAt(i))) {
            i++;
        }
        while (i < length && isVowel(w.charAt(i))) {
            i++;
        }
        return i < length ? i + 1 : length;
    }

    private static void step0(StringBuilder w) {
        if (endsWith(w, "'s'")) {
            cut(w, 3);
        } else if (endsWith(w, "'s")) {
            cut(w, 2);
        } else if (endsWith(w, "'")) {
            cut(w, 1);
        }
    }

    private static void step1a(StringBuilder w) {
        final String suffix = longestSuffix(w, STEP_1A_SUFFIXES);
        if (suffix == null) {
            return;
        }
        switch (suffix) {
            case "sses":
                cut(w, 2);
                break;
            case "ied":
            case "ies":
                // "cries" is "cri", but "ties" is "tie".
                cut(w, w.length() - suffix.length() > 1 ? 2 : 1);
                break;
            case "s":
                // Only if there is a vowel before the letter in front of the "s".
                if (containsVowel(w, w.length() - 2)) {
                    cut(w, 1);
                }
                break;
            default:
                break; // "us" and "ss" are not plurals.
        }
    }

    private static void step1b(StringBuilder w, int p1) {
        final String suffix = longestSuffix(w, STEP_1B_SUFFIXES);
        if (suffix == null) {
            return;
        }
        final int start = w.length() - suffix.length();
        if (suffix.equals("eed") || suffix.equals("eedly")) {
            if (start >= p1 && !equalsAny(w, start, KEEP_BEFORE_EED)) {
                cut(w, suffix.length() - 2); // Leaves "ee".
            }
            return;
        }
        if (suffix.equals("ing")) {
            if (equalsAny(w, start, KEEP_BEFORE_ING)) {
                return;
            }
            if (start == 2 && w.charAt(1) == 'y' && !isVowel(w.charAt(0))) {
                // "dying" is "die".
                cut(w, 4);
                w.append("ie");
                return;
            }
        }
        if (!containsVowel(w, start)) {
            return;
        }
        cut(w, suffix.length());
        if (endsWith(w, "at") || endsWith(w, "bl") || endsWith(w, "iz")) {
            w.append('e');
        } else if (endsWithAny(w, DOUBLE_LETTERS)) {
            // "added" is "add", "erred" is "err", but "hopping" is "hop".
            if (w.length() != 3 || "aeo".indexOf(w.charAt(0)) < 0) {
                cut(w, 1);
            }
        } else if (w.length() == p1 && endsInShortSyllable(w, w.length())) {
            w.append('e');
        }
    }

    private static void step1c(StringBuilder w) {
        final int last = w.length() - 1;
        if (last >= 2 && (w.charAt(last) == 'y' || w.charAt(last) == 'Y') && !isVowel(w.charAt(last - 1))) {
            w.setCharAt(last, 'i');
        }
    }

    private static void step2(StringBuilder w, int p1) {
        final String suffix = longestSuffix(w, STEP_2_SUFFIXES);
        if (suffix == null) {
            return;
        }
        final int start = w.length() - suffix.length();
        if (start < p1) {
            return;
        }
        switch (suffix) {
            case "tional": replaceSuffix(w, suffix, "tion"); break;
            case "enci": replaceSuffix(w, suffix, "ence"); break;
            case "anci": replaceSuffix(w, suffix, "ance"); break;
            case "abli": replaceSuffix(w, suffix, "able"); break;
            case "entli": replaceSuffix(w, suffix, "ent"); break;
            case "izer":
            case "ization": replaceSuffix(w, suffix, "ize"); break;
            case "ational":
            case "ation":
            case "ator": replaceSuffix(w, suffix, "ate"); break;
            case "alism":
            case "aliti":
            case "alli": replaceSuffix(w, suffix, "al"); break;
            case "fulness": replaceSuffix(w, suffix, "ful"); break;
            case "ousli":
            case "ousness": replaceSuffix(w, suffix, "ous"); break;
            case "iveness":
            case "iviti": replaceSuffix(w, suffix, "ive"); break;
            case "biliti":
            case "bli": replaceSuffix(w, suffix, "ble"); break;
            case "fulli": replaceSuffix(w, suffix, "ful"); break;
            case "lessli": replaceSuffix(w, suffix, "less"); break;
            case "ogist": replaceSuffix(w, suffix, "og"); break;
            case "ogi":
                if (start > 0 && w.charAt(start - 1) == 'l') {
                    cut(w, 1);
                }
                break;
            case "li":
                if (start > 0 && "cdeghkmnrt".indexOf(w.charAt(start - 1)) >= 0) {
                    cut(w, 2);
                }
                break;
            default:
                break;
        }
    }

    private static void step3(StringBuilder w, int p1, int p2) {
        final String suffix = longestSuffix(w, STEP_3_SUFFIXES);
        if (suffix == null) {
            return;
        }
        final int start = w.length() - suffix.length();
        if (start < p1) {
            return;
        }
        switch (suffix) {
            case "tional": replaceSuffix(w, suffix, "tion"); break;
            case "ational": replaceSuffix(w, suffix, "ate"); break;
            case "alize": replaceSuffix(w, suffix, "al"); break;
            case "icate":
            case "iciti":
            case "ical": replaceSuffix(w, suffix, "ic"); break;
            case "ful":
            case "ness": cut(w, suffix.length()); break;
            case "ative":
                if (start >= p2) {
                    cut(w, suffix.length());
                }
                break;
            default:
                break;
        }
    }

    private static void step4(StringBuilder w, int p2) {
        final String suffix = longestSuffix(w, STEP_4_SUFFIXES);
        if (suffix == null) {
            return;
        }
        final int start = w.length() - suffix.length();
        if (start < p2) {
            return;
        }
        if (suffix.equals("ion")) {
            if (start > 0 && (w.charAt(start - 1) == 's' || w.charAt(start - 1) == 't')) {
                cut(w, 3);
            }
            return;
        }
        cut(w, suffix.length());
    }

    private static void step5(StringBuilder w, int p1, int p2) {
        final int start = w.length() - 1;
        if (start < 0) {
            return;
        }
        final char last = w.charAt(start);
        if (last == 'e') {
            if (start >= p2 || (start >= p1 && !endsInShortSyllable(w, start))) {
                cut(w, 1);
            }
        } else if (last == 'l') {
            if (start >= p2 && start > 0 && w.charAt(start - 1) == 'l') {
                cut(w, 1);
            }
        }
    }

    /**
     * A short syllable is a vowel followed by a consonant that is not w, x or Y, and preceded by a
     * consonant. Or a vowel followed by a consonant, at the very start of the word. Or the ending "past".
     * Looks at the first {@code end} characters.
     */
    private static boolean endsInShortSyllable(CharSequence w, int end) {
        if (end >= 3) {
            final char last = w.charAt(end - 1);
            if (!isVowel(last) && last != 'w' && last != 'x' && last != 'Y'
                    && isVowel(w.charAt(end - 2)) && !isVowel(w.charAt(end - 3))) {
                return true;
            }
        }
        if (end == 2 && isVowel(w.charAt(0)) && !isVowel(w.charAt(1))) {
            return true;
        }
        return matchesAt(w, end - 4, "past");
    }

    private static boolean isVowel(char c) {
        return c == 'a' || c == 'e' || c == 'i' || c == 'o' || c == 'u' || c == 'y';
    }

    /** True if there is a vowel among the first {@code end} characters. */
    private static boolean containsVowel(CharSequence w, int end) {
        for (int i = 0; i < end; i++) {
            if (isVowel(w.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static boolean endsWith(CharSequence w, String suffix) {
        return matchesAt(w, w.length() - suffix.length(), suffix);
    }

    private static boolean matchesAt(CharSequence w, int offset, String s) {
        if (offset < 0 || offset + s.length() > w.length()) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (w.charAt(offset + i) != s.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private static boolean endsWithAny(CharSequence w, String[] suffixes) {
        for (String suffix : suffixes) {
            if (endsWith(w, suffix)) {
                return true;
            }
        }
        return false;
    }

    /** The suffixes must be listed longest first. */
    @Nullable
    private static String longestSuffix(CharSequence w, String[] suffixes) {
        for (String suffix : suffixes) {
            if (endsWith(w, suffix)) {
                return suffix;
            }
        }
        return null;
    }

    private static boolean startsWith(CharSequence w, String prefix) {
        return matchesAt(w, 0, prefix);
    }

    /** True if the first {@code end} characters are one of the words. */
    private static boolean equalsAny(CharSequence w, int end, String[] words) {
        for (String word : words) {
            if (word.length() == end && matchesAt(w, 0, word)) {
                return true;
            }
        }
        return false;
    }

    private static void cut(StringBuilder w, int count) {
        w.setLength(w.length() - count);
    }

    private static void replaceSuffix(StringBuilder w, String suffix, String replacement) {
        cut(w, suffix.length());
        w.append(replacement);
    }

    private EnglishStemmer() {
    }
}
