/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * Thai word segmentation by maximum matching ({@code newmm}, PyThaiNLP's dictionary tokenizer),
 * constrained to {@link ThaiCharacterCluster} boundaries, over a local {@code words_th.txt}
 * word list in a {@link WordReadingTable}. Unknown Thai stretches stay as one cluster run and
 * are never dropped; non-Thai characters pass through. Unlike Han, a Thai word is not one
 * syllable per character, and Thai has no spaces, so boundaries come from the dictionary + TCC,
 * not from one-char-one-slot.
 */
public final class ThaiSegmenter {

    private ThaiSegmenter() {
    }

    /** {@return segmented words using the downloaded dictionary, or a TCC fallback when not loaded} */
    public static List<String> segment(String text) {
        if (text == null || text.isEmpty()) return List.of();
        try (WordReadingTable table = ThaiDictionaryStore.words()) {
            return segment(text, table);
        }
    }

    /** {@return segmented words; null table falls back to cluster-run segmentation} */
    public static List<String> segment(String text, @Nullable WordReadingTable table) {
        if (text == null || text.isEmpty()) return List.of();
        List<String> out = new ArrayList<>();
        int n = text.length();
        int i = 0;
        while (i < n) {
            char c = text.charAt(i);
            if (!ScriptDetector.isThai(c)) {
                int j = i + 1;
                while (j < n && !ScriptDetector.isThai(text.charAt(j))) j++;
                out.add(text.substring(i, j));
                i = j;
                continue;
            }
            int runEnd = i + 1;
            while (runEnd < n && ScriptDetector.isThai(text.charAt(runEnd))) runEnd++;
            String run = text.substring(i, runEnd);
            segmentThaiRun(run, table, out);
            i = runEnd;
        }
        return out;
    }

    /** newmm over a Thai run, restricted to TCC boundaries. */
    private static void segmentThaiRun(String run, @Nullable WordReadingTable table, List<String> out) {
        List<String> tccs = ThaiCharacterCluster.segment(run);
        int m = tccs.size();
        if (m == 0) return;
        if (table == null) {
            // No dictionary: emit the whole run (TCCs stay inside; RTGS still reads per syllable).
            out.add(run);
            return;
        }
        int[] starts = new int[m + 1];
        for (int k = 0; k < m; k++) starts[k + 1] = starts[k] + tccs.get(k).length();

        int i = 0;
        while (i < m) {
            int bestEnd = -1;
            int maxK = m;
            // Longest dictionary match ending on a TCC boundary, bound by MAX_WORD_LENGTH.
            for (int k = i + 1; k <= maxK; k++) {
                int s = starts[i];
                int e = starts[k];
                if (e - s > WordReadingTable.MAX_WORD_LENGTH) break;
                String candidate = run.substring(s, e);
                if (table.reading(candidate) != null) bestEnd = k;
            }
            if (bestEnd > i) {
                out.add(run.substring(starts[i], starts[bestEnd]));
                i = bestEnd;
            } else {
                // Unknown clusters stay as a single TCC so nothing is dropped.
                out.add(tccs.get(i));
                i++;
            }
        }
    }

    /**
     * {@return the display units of {@code text}, syllable by syllable when the syllable
     * dictionary is loaded, otherwise word by word}
     *
     * <p>Thai is unspaced, so without a syllable split a whole word (e.g. {@code สวัสดี})
     * becomes one display slot and its whole RTGS reading ({@code swatdi}) is drawn over a
     * compact Thai run, pressing into the neighbouring romanization. One syllable per slot
     * gives the same horizontal expansion CJK gets, one short reading per character.
     */
    public static List<String> syllables(String text) {
        if (text == null || text.isEmpty()) return List.of();
        // A null table still gives a rule-based splitter, so the display expands per
        // syllable before the dictionary download completes (and in JVM tests).
        return syllables(text, new ThaiSyllableSplitter(ThaiSyllableStore.table()));
    }

    /** {@return display units; null splitter falls back to word segmentation} */
    public static List<String> syllables(String text, @Nullable ThaiSyllableSplitter splitter) {
        if (text == null || text.isEmpty()) return List.of();
        List<String> words = segment(text);
        if (splitter == null) return words;
        List<String> out = new ArrayList<>(words.size());
        for (String word : words) {
            boolean thai = !word.isEmpty() && ScriptDetector.isThai(word.charAt(0));
            if (!thai || word.length() == 1) {
                out.add(word);
                continue;
            }
            List<String> parts = splitter.split(word);
            if (parts.isEmpty()) {
                out.add(word);
            } else {
                out.addAll(parts);
            }
        }
        return out;
    }

    /**
     * {@return one group id per UTF-16 char in {@code line}, -1 for non-Thai, like {@link JiebaSegmenter#wordGroups};
     * null when no dictionary is loaded}
     */
    @Nullable
    public static int[] wordGroups(String line) {
        try (WordReadingTable table = ThaiDictionaryStore.words()) {
            return table == null ? null : wordGroups(line, table);
        }
    }

    @Nullable
    public static int[] wordGroups(String line, WordReadingTable table) {
        if (line == null || line.isEmpty() || table == null) return null;
        ThaiSyllableSplitter splitter = new ThaiSyllableSplitter(ThaiSyllableStore.table());
        int[] groups = new int[line.length()];
        Arrays.fill(groups, -1);
        int group = 0;
        int offset = 0;
        for (String word : segment(line, table)) {
            List<String> units = ScriptDetector.isThai(word.charAt(0))
                    ? splitter.split(word) : List.of(word);
            if (units.isEmpty()) units = List.of(word);
            for (String unit : units) {
                boolean anyThai = false;
                int len = unit.length();
                for (int k = 0; k < len; k++) {
                    if (ScriptDetector.isThai(unit.charAt(k))) {
                        groups[offset + k] = group;
                        anyThai = true;
                    }
                }
                if (anyThai) group++;
                offset += len;
            }
        }
        return groups;
    }

    /** exposed for tests: TCC end positions, no dictionary. */
    public static Set<Integer> tccEndPositions(String text) {
        return ThaiCharacterCluster.endPositions(text);
    }
}
