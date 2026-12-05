/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 *
 * TCC rules proposed by Theeramunkong et al. 2000; grammar from PyThaiNLP (Apache-2.0).
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Thai Character Cluster (TCC) boundaries, ported from PyThaiNLP {@code tcc} (Apache-2.0,
 * Theeramunkong et al. 2000 grammar). A cluster is the smallest Thai unit that can be split
 * without breaking a base letter from its vowel/tone/sign, so word segmentation and any
 * syllable split never cut inside one. All Thai letters are in the BMP, so offsets are UTF-16
 * indices that equal character indices.
 */
public final class ThaiCharacterCluster {

    /** Thai consonants U+0E01-U+0E2E (44 letters), as in PyThaiNLP {@code thai_consonants}. */
    static final String THAI_CONSONANTS =
            "กขฃคฅฆงจฉชซฌญฎฏฐฑฒณดตถทธนบปผฝพฟภมยรลวศษสหฬอฮ";

    private static final Pattern TCC_PATTERN = buildPattern();

    private ThaiCharacterCluster() {
    }

    /** {@return the Thai character clusters of {@code text} in order; non-Thai chars are their own cluster} */
    public static List<String> segment(String text) {
        List<String> out = new ArrayList<>();
        if (text == null || text.isEmpty()) return out;
        int p = 0;
        final int len = text.length();
        while (p < len) {
            int n = matchLength(text, p);
            out.add(text.substring(p, p + n));
            p += n;
        }
        return out;
    }

    /** {@return the set of legal cluster end positions (exclusive) in {@code text}} */
    public static Set<Integer> endPositions(String text) {
        Set<Integer> ends = new HashSet<>();
        if (text == null || text.isEmpty()) return ends;
        int p = 0;
        final int len = text.length();
        while (p < len) {
            p += matchLength(text, p);
            ends.add(p);
        }
        return ends;
    }

    /** {@return length in UTF-16 units of the cluster at {@code p}, or 1 when nothing matches} */
    private static int matchLength(String text, int p) {
        Matcher m = TCC_PATTERN.matcher(text);
        m.region(p, text.length());
        if (m.lookingAt()) {
            int end = m.end();
            return Math.max(1, end - p);
        }
        return 1;
    }

    private static Pattern buildPattern() {
        // Ported verbatim from PyThaiNLP tcc._RE_TCC. k -> optional tail cluster, c -> consonant,
        // t -> optional tone mark, d -> lower vowel, then joined with |.
        String[] raw = ("""
                c[ั]([่-๋]c)?
                c[ั]([่-๋]c)?k
                เc็ck
                เcctาะk
                เccีtยะk
                เccีtย(?=[เ-ไก-ฮ]|$)k
                เc[ิีุู]tย(?=[เ-ไก-ฮ]|$)k
                เcc็ck
                เcิc์ck
                เcิtck
                เcีtยะ?k
                เcืtอะk
                เcื
                เctา?ะ?k
                c[ึื]tck
                c[ะ-ู]tk
                c[ิุู]์
                cรรc์
                c็
                ct[ะาำ]?k
                แc็ck
                แcc์k
                แctะk
                แcc็ck
                แccc์k
                โctะk
                [เ-ไ]ctk
                ก็
                อึ
                หึ
                """).split("\\s+");

        String c = "[ก-ฮ]";
        String t = "[่-๋]?";
        String d = "ูุ"; // DSara lower vowel (PyThaiNLP: "อูอุ".replace("อ",""))
        String kTail = "(cc?[d|ิ]?[์])?"
                .replace("c", c).replace("d", d);

        StringBuilder sb = new StringBuilder();
        for (String pat : raw) {
            if (pat.isEmpty()) continue;
            String expanded = pat
                    .replace("k", kTail)
                    .replace("c", c)
                    .replace("t", t)
                    .replace("d", d);
            if (sb.length() > 0) sb.append('|');
            sb.append(expanded);
        }
        return Pattern.compile(sb.toString());
    }
}
