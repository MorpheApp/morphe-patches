/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3851
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import androidx.annotation.Nullable;

/**
 * Reads a line of Han characters a word at a time, since a character alone cannot say which of its
 * readings the surrounding word wants, and a character at a time when no word is known. Kana are
 * read by rule and the rest is passed through, so a line that mixes scripts keeps its other half.
 *
 * <p>A line can often be split into words in more than one way. The split with the most characters
 * in a word is used, then the one with the fewest words, and then the one with the most common ones.
 */
final class HanRomanizer {

    private HanRomanizer() {
    }

    /** The readings with a space between them. */
    static String romanize(String line, Readings readings) {
        return romanize(line, line, readings);
    }

    /** {@code lookup} is the same length as {@code line}, used as the word-table key. */
    static String romanize(String line, String lookup, Readings readings) {
        return join(line, split(line, lookup, readings));
    }

    /** The reading of a word put together from the words it consists of, or null if one is unknown. */
    @Nullable
    static String romanizeWord(String word, Readings readings) {
        Split[] splits = split(word, word, readings);
        return splits[0].covered == word.length() ? join(word, splits) : null;
    }

    /**
     * How a line is read from one of its characters on.
     *
     * @param reading The reading of the first word, or null for a character nothing reads.
     * @param end     Where the first word ends.
     * @param covered How many characters are in a word.
     * @param pieces  How many words and single characters there are.
     * @param weight  How common the words are together.
     */
    private record Split(@Nullable String reading, int end, int covered, int pieces, double weight) {

        boolean isBetterThan(@Nullable Split other) {
            if (other == null) return true;
            if (covered != other.covered) return covered > other.covered;
            if (pieces != other.pieces) return pieces < other.pieces;
            return weight > other.weight;
        }
    }

    /** The best way to read a line from each of its characters on. */
    private static Split[] split(String line, String lookup, Readings readings) {
        final int length = line.length();
        Split[] splits = new Split[length + 1];
        splits[length] = new Split(null, length, 0, 0, 0);

        // Word lists have entries for single letters and for English words, and those would
        // replace the letters and words of English lyrics.
        int nonAscii = length;
        for (int start = length - 1; start >= 0; start--) {
            final char c = line.charAt(start);
            if (c > 0x7F) nonAscii = start;

            Split best = null;
            // The longest word first, as it is kept when a shorter one is not better.
            for (int end = Math.min(length, start + WordReadingTable.MAX_WORD_LENGTH);
                 end > nonAscii; end--) {
                String word = lookup.substring(start, end);
                String reading = readings.word(word);
                if (reading == null) continue;

                Split rest = splits[end];
                Split split = new Split(reading, end, rest.covered + end - start, rest.pieces + 1,
                        // Weights can be apart by orders of magnitude, and the most common word
                        // should not outweigh all others.
                        rest.weight + Math.log1p(readings.weight(word)));
                if (split.isBetterThan(best)) best = split;
            }

            Split rest = splits[start + 1];
            Split single = new Split(character(c, readings), start + 1, rest.covered,
                    rest.pieces + 1, rest.weight);
            splits[start] = single.isBetterThan(best) ? single : best;
        }
        return splits;
    }

    private static String join(String line, Split[] splits) {
        final int length = line.length();
        StringBuilder out = new StringBuilder(length * 3);
        int start = 0;
        while (start < length) {
            Split split = splits[start];
            int end = split.end;
            String reading = split.reading;
            if (reading == null) {
                // A line with too little kana to count as Japanese can still carry some, and kana
                // need no dictionary. Everything else is kept as it is.
                final boolean kana = ScriptDetector.isKana(line.charAt(start));
                while (end < length && splits[end].reading == null
                        && ScriptDetector.isKana(line.charAt(end)) == kana) {
                    end++;
                }
                String run = line.substring(start, end);
                reading = kana ? KanaRomanizer.romanize(run) : run.trim();
            }
            Romanizations.appendWord(out, reading);
            start = end;
        }
        return out.toString().trim();
    }

    @Nullable
    private static String character(char c, Readings readings) {
        return ScriptDetector.isHan(c) ? readings.character(c) : null;
    }

    interface Readings {
        @Nullable
        String word(String word);

        /** How common a word is, for a dictionary that says so. */
        default float weight(String word) {
            return WordReadingTable.DEFAULT_WEIGHT;
        }

        @Nullable
        String character(char c);
    }
}
