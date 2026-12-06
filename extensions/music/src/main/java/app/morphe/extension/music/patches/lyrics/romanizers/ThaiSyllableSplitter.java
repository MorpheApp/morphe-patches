/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5757
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 *
 * Dictionary syllable tokenizer mirroring PyThaiNLP's `dict` engine (Apache-2.0).
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Splits Thai words into syllables. With the downloaded {@code syllables_th.txt} this is a
 * longest dictionary match constrained to {@link ThaiCharacterCluster} boundaries, the same
 * approach as PyThaiNLP's {@code syllable_tokenize(engine='dict')} (Apache-2.0). Constraining
 * to TCC boundaries is essential: without it, the longest match over the word phasa (language)
 * picks a syllable that ends inside a cluster instead of pha and sa.
 *
 * <p>When the dictionary is not loaded, a TCC-anchored orthographic rule splitter keeps the
 * common greetings correct so the display still expands per syllable.
 */
public final class ThaiSyllableSplitter {

    private static final String PREPOSED = "เแโใไ";
    private static final String VOWELS = "ะาิีุูั็ำฤฦฺ";
    private static final String TONE_MARKS = "่้๊๋";
    private static final String SILENT = "์ํๆฯ";
    private static final Set<Character> CLUSTER_SECOND = new HashSet<>(List.of('ร', 'ล', 'ว'));

    @Nullable
    private final WordReadingTable syllables;

    public ThaiSyllableSplitter(@Nullable WordReadingTable syllables) {
        this.syllables = syllables;
    }

    /** {@return the syllables of one Thai word; unknown clusters are kept, never dropped} */
    public List<String> split(String word) {
        List<String> out = new ArrayList<>();
        if (word == null || word.isEmpty()) return out;
        List<String> clusters = ThaiCharacterCluster.segment(word);
        if (syllables != null) {
            int m = clusters.size();
            int i = 0;
            while (i < m) {
                int best = -1;
                for (int k = m; k > i; k--) {
                    StringBuilder sb = new StringBuilder();
                    for (int j = i; j < k; j++) sb.append(clusters.get(j));
                    if (syllables.reading(sb.toString()) != null) {
                        best = k;
                        break;
                    }
                }
                if (best > i) {
                    StringBuilder sb = new StringBuilder();
                    for (int j = i; j < best; j++) sb.append(clusters.get(j));
                    out.add(sb.toString());
                    i = best;
                } else {
                    // Keep unknown clusters so nothing is dropped.
                    out.add(clusters.get(i));
                    i++;
                }
            }
            return out;
        }
        return splitByRule(clusters);
    }

    /** TCC-anchored orthographic fallback for when the dictionary has not been downloaded. */
    private static List<String> splitByRule(List<String> clusters) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean initial = false;
        boolean cluster = false;
        boolean vowel = false;
        boolean finalCons = false;
        for (String unit : clusters) {
            if (unit.isEmpty()) continue;
            char first = unit.charAt(0);
            boolean hasVowel = false;
            char lead = 0;
            for (int i = 0; i < unit.length(); i++) {
                char c = unit.charAt(i);
                if (isVowelChar(c)) hasVowel = true;
                if (lead == 0 && ThaiCharacterCluster.THAI_CONSONANTS.indexOf(c) >= 0) lead = c;
            }
            boolean leadingPreposed = PREPOSED.indexOf(first) >= 0;

            if (leadingPreposed && vowel) {
                flush(cur, out);
                initial = cluster = vowel = finalCons = false;
            }

            if (!hasVowel && lead != 0) {
                // dead consonant (final or the second letter of a cluster)
                if (cur.length() == 0) {
                    cur.append(unit);
                    initial = true;
                } else if (!vowel) {
                    if (CLUSTER_SECOND.contains(lead) && !cluster) {
                        cur.append(unit);
                        cluster = true;
                    } else {
                        cur.append(unit);
                        finalCons = true;
                    }
                } else if (!finalCons) {
                    cur.append(unit);
                    finalCons = true;
                } else {
                    flush(cur, out);
                    cur.append(unit);
                    initial = true;
                    vowel = finalCons = cluster = false;
                }
                continue;
            }

            if (hasVowel) {
                if (cur.length() > 0 && vowel) {
                    flush(cur, out);
                    initial = cluster = vowel = finalCons = false;
                }
                cur.append(unit);
                if (lead != 0) initial = true;
                vowel = true;
                continue;
            }

            // tone/silent marks attach to the current syllable
            cur.append(unit);
            if (cur.length() == unit.length()) initial = true;
        }
        flush(cur, out);
        return out;
    }

    private static void flush(StringBuilder cur, List<String> out) {
        if (cur.length() > 0) {
            out.add(cur.toString());
            cur.setLength(0);
        }
    }

    private static boolean isVowelChar(char c) {
        return PREPOSED.indexOf(c) >= 0 || VOWELS.indexOf(c) >= 0
                || TONE_MARKS.indexOf(c) >= 0 || SILENT.indexOf(c) >= 0;
    }
}
