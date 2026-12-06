/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.languagelearning;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.Logger;

/**
 * Which words around a tapped one belong together.
 *
 * <p>The dictionary already answers this. It carries entries for the constructions a learner
 * cannot work out from the words themselves - {@code auf dem Laufenden}, {@code kick the bucket},
 * {@code se rendre compte} - and nothing for the groups of words that mean what they say. So the
 * groups around the tapped word are offered to it, longest first, and the first one it recognises
 * is the phrase.
 *
 * <p>Only when the phrase button is pressed, never while subtitles are being drawn: this is a
 * handful of requests, and a line has a handful of words.
 */
final class PhraseFinder {

    /**
     * The longest group of words offered to the dictionary. Past four words a construction is a
     * sentence, and a sentence is not something to keep in a word bank.
     */
    private static final int LONGEST_PHRASE_WORDS = 4;

    /**
     * How many groups are offered before giving up, so that a tap costs a known small number of
     * requests rather than however many the line happens to allow.
     */
    private static final int MOST_CANDIDATES = 8;

    private PhraseFinder() {
    }

    /**
     * A run of the line, as character offsets into it.
     */
    static final class Range {
        final int start;
        final int end;

        Range(int start, int end) {
            this.start = start;
            this.end = end;
        }
    }

    /**
     * @return Where each word of {@code text} begins and ends, in order.
     */
    static List<Range> words(CharSequence text) {
        List<Range> words = new ArrayList<>();
        if (text == null) {
            return words;
        }

        int index = 0;
        while (index < text.length()) {
            if (!Words.isWordCharacter(text.charAt(index))) {
                index++;
                continue;
            }

            final int end = Words.endOfWord(text, index);
            if (Words.trimmed(text, index, end) != null) {
                words.add(new Range(index, end));
            }
            index = end;
        }
        return words;
    }

    /**
     * @return Which word of {@code words} contains {@code offset}, or -1 when none does.
     */
    static int indexOfWordAt(List<Range> words, int offset) {
        for (int i = 0; i < words.size(); i++) {
            Range word = words.get(i);
            if (offset >= word.start && offset < word.end) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Asks the dictionary about the groups of words around the tapped one. Blocks on the network,
     * so never call this from the main thread.
     *
     * @param text     The line the word was read from.
     * @param offset   Where in that line the tapped word begins.
     * @param language The language the line is in.
     * @return The longest group the dictionary lists as an entry of its own, or null when it
     * recognises none of them and the viewer has to say where the phrase ends themselves.
     */
    @Nullable
    static Range find(CharSequence text, int offset, @Nullable String language) {
        if (language == null || text == null) {
            return null;
        }

        List<Range> words = words(text);
        final int tapped = indexOfWordAt(words, offset);
        if (tapped < 0) {
            return null;
        }

        int asked = 0;

        // Longest first: a phrase that contains a shorter phrase is the more specific answer, and
        // the shorter one would otherwise always win by being tried before it.
        for (int length = LONGEST_PHRASE_WORDS; length >= 2; length--) {
            for (int first = tapped - length + 1; first <= tapped; first++) {
                final int last = first + length - 1;
                if (first < 0 || last >= words.size()) {
                    continue;
                }

                if (asked++ >= MOST_CANDIDATES) {
                    Logger.printDebug(() -> "Stopped looking for a phrase after "
                            + MOST_CANDIDATES + " candidates");
                    return null;
                }

                final int start = words.get(first).start;
                final int end = words.get(last).end;
                String candidate = text.subSequence(start, end).toString();

                if (Lemmatizer.hasEntry(candidate, language)) {
                    Logger.printDebug(() -> "The dictionary knows the phrase \"" + candidate + "\"");
                    return new Range(start, end);
                }
            }
        }

        return null;
    }
}
