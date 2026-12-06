/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.languagelearning;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Where a phrase kept in the word bank sits in a line of subtitles.
 *
 * <p>A phrase is the part of a language a word list cannot hold: {@code auf dem Laufenden} is not
 * what {@code Laufenden} means, and looking the words up one at a time is exactly how a learner
 * fails to understand it. So a phrase is saved whole and, from then on, recognised whole - drawn
 * in one colour across all of its words, and answering a tap anywhere inside it with the card for
 * the phrase rather than the card for whichever word was under the finger.
 */
final class Phrases {

    /**
     * One phrase found in a line.
     */
    static final class Span {
        final int start;
        final int end;

        /**
         * The phrase as the bank holds it, which is what the bank is asked about.
         */
        final String phrase;

        Span(int start, int end, String phrase) {
            this.start = start;
            this.end = end;
            this.phrase = phrase;
        }

        boolean covers(int offset) {
            return offset >= start && offset < end;
        }
    }

    private Phrases() {
    }

    /**
     * @return Every phrase of the bank that appears in {@code text}, in the order they appear and
     * never overlapping. Longer phrases are matched first, so a phrase that contains a shorter one
     * is not broken up by it.
     */
    static List<Span> in(CharSequence text, WordBank bank) {
        List<String> phrases = bank.phrases();
        if (phrases.isEmpty() || text == null || text.length() == 0) {
            return List.of();
        }

        String haystack = text.toString().toLowerCase();
        final boolean[] taken = new boolean[haystack.length()];
        List<Span> found = new ArrayList<>();

        for (String phrase : phrases) {
            int from = haystack.indexOf(phrase);
            while (from >= 0) {
                final int end = from + phrase.length();

                if (isWholeWords(text, from, end) && !anyTaken(taken, from, end)) {
                    found.add(new Span(from, end, phrase));
                    Arrays.fill(taken, from, end, true);
                }

                from = haystack.indexOf(phrase, from + 1);
            }
        }

        found.sort(Comparator.comparingInt(span -> span.start));
        return found;
    }

    /**
     * @return The phrase drawn over {@code offset}, or null when that character belongs to no
     * phrase.
     */
    @Nullable
    static Span at(CharSequence text, int offset, WordBank bank) {
        for (Span span : in(text, bank)) {
            if (span.covers(offset)) {
                return span;
            }
        }
        return null;
    }

    /**
     * @return Whether the match sits on word boundaries, so that a phrase is not found inside the
     * middle of longer words.
     */
    private static boolean isWholeWords(CharSequence text, int start, int end) {
        return (start == 0 || !Words.isWordCharacter(text.charAt(start - 1)))
                && (end == text.length() || !Words.isWordCharacter(text.charAt(end)));
    }

    private static boolean anyTaken(boolean[] taken, int start, int end) {
        for (int i = start; i < end; i++) {
            if (taken[i]) {
                return true;
            }
        }
        return false;
    }
}
