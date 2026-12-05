/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 *
 * RTGS ported from PyThaiNLP transliterate.royin (Apache-2.0, Royal Institute of Thailand).
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Royal Thai General System of Transcription (RTGS / ISO 11940-2) for Thai, the official
 * Royal Institute of Thailand scheme. Ported from PyThaiNLP {@code royin} (Apache-2.0).
 *
 * <p>Pipeline per word: normalize (drop silent/tone letters), apply the ordered vowel table,
 * then assign consonants initial/final roles, inserting implicit vowels. Tone, vowel length
 * and silent letters are intentionally not rendered, matching RTGS. Segmentation is
 * {@link ThaiSegmenter}; word readings can be overridden by a local dictionary before this
 * rule-based reading is used.
 */
public final class ThaiRomanizer {

    private static final String THANTHAKHAT = "์"; // U+0E4C
    private static final String HO_HIP = "ห";
    private static final String RO_RUA = "ร";
    private static final String LO_LING = "ล";
    private static final String WO_WAEN = "ว";
    private static final String DOUBLE_RO_RUA = RO_RUA + RO_RUA;
    private static final String ROMANIZED_VOWELS = "aeiou";

    private static final String THAI_C = ThaiCharacterCluster.THAI_CONSONANTS;
    private static final Pattern CONSONANT = Pattern.compile("[" + THAI_C + "]");

    // จน์|มณ์|ณฑ์|ทร์|ตร์|C์|C[vowel]์|silent signs, ported from royin._RE_NORMALIZE.
    private static final Pattern NORMALIZE_RE = Pattern.compile(
            "จน์|มณ์|ณฑ์|ทร์|ตร์"
                    + "|[" + THAI_C + "]" + THANTHAKHAT
                    + "|[" + THAI_C + "][\\u0e30-\\u0e39]" + THANTHAKHAT
                    + "|[\\u0e2f\\u0e46\\u0e48-\\u0e4f\\u0e5a\\u0e5b]"
    );

    private static final Map<String, String[]> CONSONANTS = new HashMap<>();
    private static final List<String[]> VOWELS = new ArrayList<>();
    private static final Set<String> CLUSTER_SECOND = new HashSet<>(List.of(RO_RUA, LO_LING, WO_WAEN));

    private ThaiRomanizer() {
    }

    static {
        // พยัญชนะต้น / สะกด, ported from PyThaiNLP royin._CONSONANTS.
        put("ก", "k", "k"); put("ข", "kh", "k"); put("ฃ", "kh", "k"); put("ค", "kh", "k");
        put("ฅ", "kh", "k"); put("ฆ", "kh", "k"); put("ง", "ng", "ng"); put("จ", "ch", "t");
        put("ฉ", "ch", "t"); put("ช", "ch", "t"); put("ซ", "s", "t"); put("ฌ", "ch", "t");
        put("ญ", "y", "n"); put("ฎ", "d", "t"); put("ฏ", "t", "t"); put("ฐ", "th", "t");
        put("ฑ", "th", "t"); put("ฒ", "th", "t"); put("ณ", "n", "n"); put("ด", "d", "t");
        put("ต", "t", "t"); put("ถ", "th", "t"); put("ท", "th", "t"); put("ธ", "th", "t");
        put("น", "n", "n"); put("บ", "b", "p"); put("ป", "p", "p"); put("ผ", "ph", "p");
        put("ฝ", "f", "p"); put("พ", "ph", "p"); put("ฟ", "f", "p"); put("ภ", "ph", "p");
        put("ม", "m", "m"); put("ย", "y", ""); put("ร", "r", "n"); put("ฤ", "rue", "");
        put("ล", "l", "n"); put("ว", "w", ""); put("ศ", "s", "t"); put("ษ", "s", "t");
        put("ส", "s", "t"); put("ห", "h", ""); put("ฬ", "l", "n"); put("อ", "", ""); put("ฮ", "h", "");

        // Ordered vowel table ported from PyThaiNLP royin._vowel_patterns.
        // "*" -> ([consonants]); "#" -> ([คนพมห]); "$" -> ([กตทปศส]); backrefs \1 \2.
        addVowel("เ*ียว", "\\1iao");
        addVowel("แ*็ว", "\\1aeo");
        addVowel("เ*ือย", "\\1ueai");
        addVowel("แ*ว", "\\1aeo");
        addVowel("เ*็ว", "\\1eo");
        addVowel("เ*ว", "\\1eo");
        addVowel("*ิว", "\\1io");
        addVowel("*วย", "\\1uai");
        addVowel("เ*ย", "\\1oei");
        addVowel("*อย", "\\1oi");
        addVowel("โ*ย", "\\1oi");
        addVowel("*ุย", "\\1ui");
        addVowel("*าย", "\\1ai");
        addVowel("ไ*ย", "\\1ai");
        addVowel("*ัย", "\\1ai");
        addVowel("ไ**", "\\1\\2ai");
        addVowel("ไ*", "\\1ai");
        addVowel("ใ*", "\\1ai");
        addVowel("*ว*", "\\1ua\\2");
        addVowel("*ัวะ", "\\1ua");
        addVowel("*ัว", "\\1ua");
        addVowel("เ*ือะ", "\\1uea");
        addVowel("เ*ือ", "\\1uea");
        addVowel("เ*ียะ", "\\1ia");
        addVowel("เ*ีย", "\\1ia");
        addVowel("เ*อะ", "\\1oe");
        addVowel("เ*อ", "\\1oe");
        addVowel("เ*ิ", "\\1oe");
        addVowel("*อ", "\\1o");
        addVowel("เ*าะ", "\\1o");
        addVowel("เ*็", "\\1e");
        addVowel("โ*ะ", "\\1o");
        addVowel("โ*", "\\1o");
        addVowel("แ*ะ", "\\1ae");
        addVowel("แ*", "\\1ae");
        addVowel("เ*าะ", "\\1e"); // duplicate เ*าะ entry kept for parity
        addVowel("*าว", "\\1ao");
        addVowel("เ*า", "\\1ao");
        addVowel("เ*", "\\1e");
        addVowel("*ู", "\\1u");
        addVowel("*ุ", "\\1u");
        addVowel("*ื", "\\1ue");
        addVowel("*ึ", "\\1ue");
        addVowel("*ี", "\\1i");
        addVowel("*ิ", "\\1i");
        addVowel("*ำ", "\\1am");
        addVowel("*า", "\\1a");
        addVowel("*ั", "\\1a");
        addVowel("*ะ", "\\1a");
        addVowel("#ฤ", "\\1rue"); // # = [คนพมห]
        addVowel("$ฤ", "\\1ri");   // $ = [กตทปศส]
    }

    private static void put(String thai, String initial, String fin) {
        CONSONANTS.put(thai, new String[]{initial, fin});
    }

    private static void addVowel(String pattern, String replacement) {
        String p = pattern
                .replace("*", "([" + THAI_C + "])")
                .replace("#", "([คนพมห])")
                .replace("$", "([กตทปศส])");
        VOWELS.add(new String[]{p, replacement.replace("\\1", "$1").replace("\\2", "$2")});
    }

    /** {@return romanized line, syllables joined with a space; non-Thai text kept; unknown words passthrough} */
    public static String romanize(String text) {
        if (text == null || text.isEmpty()) return text == null ? "" : text;
        // Use the same syllable units as the display slots of CjkWordGroups, so one RTGS
        // token lands on one slot instead of a whole-word block pressing into its neighbours.
        List<String> units = ThaiSegmenter.syllables(text);
        List<String> out = new ArrayList<>();
        for (String unit : units) {
            String r = romanizeWord(unit);
            // Keep Latin/punctuation passthrough; a fully-silent Thai syllable has no RTGS
            // and stays a silent slot, which the reading allocator fills from its guide.
            if (!r.isEmpty()) out.add(r);
            else if (!isThaiOnly(unit)) out.add(unit);
        }
        return String.join(" ", out);
    }

    /** RTGS reading of a single (already segmented) Thai word; unknown letters stay. */
    public static String romanizeWord(String word) {
        if (word == null || word.isEmpty()) return "";
        if (word.equals(HO_HIP)) return ""; // a lone ห is silent
        if (!CONSONANT.matcher(word).find() && !containsThaiVowel(word)) {
            return word; // pure non-Thai token passes through
        }
        String w = replaceVowels(normalize(word));
        List<String> consonants = new ArrayList<>();
        for (int i = 0; i < w.length(); i++) {
            String ch = w.substring(i, i + 1);
            if (CONSONANTS.containsKey(ch)) consonants.add(ch);
        }
        // 2-character all-consonant word: insert implicit "o" in the middle (กร -> กอร).
        if (w.length() == 2 && consonants.size() == 2) {
            w = w.substring(0, 1) + "o" + w.substring(1);
        }
        return replaceConsonants(w, String.join("", consonants));
    }

    private static String normalize(String word) {
        return NORMALIZE_RE.matcher(word).replaceAll("");
    }

    private static boolean containsThaiVowel(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 0x0E30 && c <= 0x0E3A) || (c >= 0x0E40 && c <= 0x0E44)
                    || c == 0x0E47 || c == 0x0E33 || c == 0x0E45) {
                return true;
            }
        }
        return false;
    }

    private static boolean isThaiOnly(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x0E00 || c > 0x0E7F) return false;
        }
        return true;
    }

    private static String replaceVowels(String word) {
        String w = word;
        for (String[] v : VOWELS) {
            try {
                w = Pattern.compile(v[0]).matcher(w).replaceAll(v[1]);
            } catch (RuntimeException ex) {
                // a pattern that does not apply to this word is simply skipped
            }
        }
        return w;
    }

    private static String replaceConsonants(String word, String consonants) {
        if (consonants.isEmpty()) return word;
        StringBuilder mod = new StringBuilder();
        boolean skip = false;
        int j = 0;
        boolean vowelSeen = false;
        final int n = word.length();
        for (int i = 0; i < n; i++) {
            String ch = word.substring(i, i + 1);
            if (skip) {
                skip = false;
                j++;
                continue;
            }
            if (!CONSONANTS.containsKey(ch)) {
                vowelSeen = true;
                mod.append(ch);
                continue;
            }
            if (mod.length() == 0 && ch.equals(HO_HIP) && consonants.length() != 1) {
                j++; // skip leading ห (silent) unless it is the only consonant
                continue;
            }
            String[] ro = doubleRoRua(word, i);
            if (ro != null) {
                for (String s : ro) mod.append(s);
                skip = true;
                vowelSeen = true;
                j++;
                continue;
            }
            if (!vowelSeen) {
                InitialResult init = initialConsonant(word, i, consonants, j, mod);
                mod.append(init.text);
                vowelSeen = init.vowelSeen;
            } else {
                ConsonantAfterVowel cap = consonantAfterVowel(word, i, consonants, j);
                mod.append(cap.text);
                vowelSeen = cap.vowelSeen;
            }
            j++;
        }
        return mod.toString();
    }

    /** รร at i: at word end -> ["a","n"]; elsewhere -> ["a"]. */
    private static String[] doubleRoRua(String word, int i) {
        if (word.startsWith(DOUBLE_RO_RUA, i)) {
            if (word.substring(i).equals(DOUBLE_RO_RUA)) return new String[]{"a", "n"};
            return new String[]{"a"};
        }
        return null;
    }

    private static final class InitialResult {
        final String text; final boolean vowelSeen;
        InitialResult(String text, boolean vowelSeen) { this.text = text; this.vowelSeen = vowelSeen; }
    }

    private static final class ConsonantAfterVowel {
        final String text; final boolean vowelSeen;
        ConsonantAfterVowel(String text, boolean vowelSeen) { this.text = text; this.vowelSeen = vowelSeen; }
    }

    private static InitialResult initialConsonant(String word, int i, String consonants, int j, StringBuilder mod) {
        boolean hasConsonantRomanized = false;
        for (int k = 0; k < mod.length(); k++) {
            String s = String.valueOf(mod.charAt(k));
            if (!s.isEmpty() && !ROMANIZED_VOWELS.contains(s)) { hasConsonantRomanized = true; break; }
        }
        String cons = j < consonants.length() ? consonants.substring(j, j + 1) : "";
        String[] conEntry = CONSONANTS.getOrDefault(cons, new String[]{"", ""});
        if (!hasConsonantRomanized) {
            return new InitialResult(conEntry[0], false); // empty initial (e.g. อ) skipped
        }
        boolean isClusterConsonant = CLUSTER_SECOND.contains(word.substring(i, i + 1));
        boolean isLastChar = i + 1 >= word.length();
        if (isClusterConsonant && !isLastChar) {
            return new InitialResult(conEntry[0], false); // ร/ล/ว after first consonant is in the cluster
        }
        if (!isClusterConsonant && !isLastChar) {
            String initial = conEntry[0];
            return new InitialResult(initial.isEmpty() ? "a" : ("a" + initial), false); // close previous syllable with implicit "a"
        }
        return new InitialResult("o" + conEntry[1], true); // last char, no vowel: implicit "o" + final
    }

    private static ConsonantAfterVowel consonantAfterVowel(String word, int i, String consonants, int j) {
        String cons = j < consonants.length() ? consonants.substring(j, j + 1) : "";
        String[] conEntry = CONSONANTS.getOrDefault(cons, new String[]{"", ""});
        if (i + 1 < word.length() && !CONSONANTS.containsKey(word.substring(i + 1, i + 2))) {
            return new ConsonantAfterVowel(conEntry[0], false); // start of a new syllable
        }
        return new ConsonantAfterVowel(conEntry[1], true); // final consonant
    }
}
