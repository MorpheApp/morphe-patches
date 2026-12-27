/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3851
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import androidx.annotation.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads a line of Han characters a word at a time, since a character alone cannot say which of its
 * readings the surrounding word wants, and a character at a time when no word is known. Kana are
 * read by rule and the rest is passed through, so a line that mixes scripts keeps its other half.
 *
 * <p>Segmented by dynamic programming, not greedy longest match (which can starve the following
 * word). Score is lexicographic: most covered characters, then highest total weight, then fewest
 * pieces; a percentage weight only breaks ties within one word form.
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
        int n = line.length();
        if (n == 0) return "";

        int[] covered = new int[n + 1];
        double[] weightScore = new double[n + 1];
        int[] pieces = new int[n + 1];
        int[] next = new int[n + 1];
        String[] reading = new String[n + 1];
        Map<String, List<WordReadingTable.Candidate>> cache = new HashMap<>();

        for (int i = n - 1; i >= 0; i--) {
            int bestCovered = -1;
            double bestWeight = 0;
            int bestPieces = Integer.MAX_VALUE;
            int bestNext = -1;
            String bestReading = null;

            // Word edges, longest first so an exact tie keeps the longest word.
            int longest = Math.min(WordReadingTable.MAX_WORD_LENGTH,
                    Math.min(n - i, lookup.length() - i));
            for (int length = longest; length >= 1; length--) {
                String key = lookup.substring(i, i + length);
                List<WordReadingTable.Candidate> candidates =
                        cache.computeIfAbsent(key, readings::candidates);
                for (WordReadingTable.Candidate candidate : candidates) {
                    int cov = length + covered[i + length];
                    double score = candidateScore(candidate) + weightScore[i + length];
                    int count = 1 + pieces[i + length];
                    if (isBetter(cov, score, count, bestCovered, bestWeight, bestPieces)) {
                        bestCovered = cov;
                        bestWeight = score;
                        bestPieces = count;
                        bestNext = i + length;
                        bestReading = candidate.reading();
                    }
                }
            }

            char c = line.charAt(i);
            String syllable = character(c, readings);
            if (syllable != null) {
                int cov = covered[i + 1];
                double score = weightScore[i + 1];
                int count = 1 + pieces[i + 1];
                if (isBetter(cov, score, count, bestCovered, bestWeight, bestPieces)) {
                    bestCovered = cov;
                    bestWeight = score;
                    bestPieces = count;
                    bestNext = i + 1;
                    bestReading = syllable;
                }
            } else if (ScriptDetector.isKana(c)) {
                int end = i + 1;
                while (end < n && ScriptDetector.isKana(line.charAt(end))) end++;
                int cov = covered[end];
                double score = weightScore[end];
                int count = 1 + pieces[end];
                if (isBetter(cov, score, count, bestCovered, bestWeight, bestPieces)) {
                    bestCovered = cov;
                    bestWeight = score;
                    bestPieces = count;
                    bestNext = end;
                    bestReading = KanaRomanizer.romanize(line.substring(i, end));
                }
            } else {
                // Everything else passes through as one run, stopping where a reading resumes.
                int end = i + 1;
                while (end < n && character(line.charAt(end), readings) == null
                        && !ScriptDetector.isKana(line.charAt(end))) {
                    end++;
                }
                int cov = covered[end];
                double score = weightScore[end];
                int count = 1 + pieces[end];
                if (isBetter(cov, score, count, bestCovered, bestWeight, bestPieces)) {
                    bestCovered = cov;
                    bestWeight = score;
                    bestPieces = count;
                    bestNext = end;
                    bestReading = line.substring(i, end).trim();
                }
            }

            covered[i] = Math.max(bestCovered, 0);
            weightScore[i] = bestWeight;
            pieces[i] = bestNext < 0 ? 0 : bestPieces;
            next[i] = bestNext < 0 ? i + 1 : bestNext;
            reading[i] = bestReading == null ? line.substring(i, i + 1) : bestReading;
        }

        StringBuilder out = new StringBuilder(n * 3);
        for (int i = 0; i < n; ) {
            Romanizations.appendWord(out, reading[i]);
            i = next[i];
        }
        return out.toString().trim();
    }

    /** Lexicographic comparison of (covered characters, weight score, piece count). */
    private static boolean isBetter(int covered, double score, int pieces,
                                    int bestCovered, double bestScore, int bestPieces) {
        if (covered != bestCovered) return covered > bestCovered;
        if (Math.abs(score - bestScore) > 1e-9) return score > bestScore;
        return pieces < bestPieces;
    }

    /** How much one candidate's weight counts, as decided in the class note. */
    private static double candidateScore(WordReadingTable.Candidate candidate) {
        if (!candidate.hasWeight()) return 0;
        if (candidate.percent()) return candidate.weight() * 0.001;
        return Math.log1p(candidate.weight());
    }

    @Nullable
    private static String character(char c, Readings readings) {
        return ScriptDetector.isHan(c) ? readings.character(c) : null;
    }

    interface Readings {
        @Nullable
        String word(String word);

        /** Every reading of a word, best first; by default the single {@link #word} reading. */
        default List<WordReadingTable.Candidate> candidates(String word) {
            String reading = word(word);
            return reading == null ? List.of()
                    : List.of(new WordReadingTable.Candidate(reading, 0f, false, false));
        }

        @Nullable
        String character(char c);
    }
}
