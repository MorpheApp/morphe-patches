/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.Word;
import app.morphe.extension.music.patches.lyrics.romanizers.ReadingSlotAligner.AlignedChunk;

/**
 * Splits Hepburn/Kunrei Japanese romaji words into moraic units and aligns compound readings
 * across per-character Kanji + Okurigana slots without shifting romaji rightward or compressing
 * multi-character sweeps onto a single kanji.
 */
public final class JapaneseMoraSplitter {

    private JapaneseMoraSplitter() {
    }

    /**
     * Splits a single Japanese romaji token (e.g. {@code "Toomawari"}, {@code "shite"},
     * {@code "kitte"}, {@code "unmei"}) into Japanese moras / CV syllables while preserving the
     * original casing of each slice.
     *
     * <p>Examples:
     * <ul>
     *   <li>{@code "Toomawari"} -> {@code ["Too", "ma", "wa", "ri"]} (coalesces long vowel onto CV
     *       when needed, or {@link #splitMorasRaw} keeps {@code ["To", "o", "ma", "wa", "ri"]})</li>
     *   <li>{@code "shite"} -> {@code ["shi", "te"]}</li>
     *   <li>{@code "demo"} -> {@code ["de", "mo"]}</li>
     *   <li>{@code "unmei"} -> {@code ["u", "n", "me", "i"]}</li>
     *   <li>{@code "gakkou"} -> {@code ["ga", "kko", "u"]}</li>
     * </ul>
     */
    public static List<String> splitMorasRaw(String token) {
        if (token == null || token.isEmpty()) {
            return Collections.emptyList();
        }
        final int n = token.length();
        // Verify token contains only Latin letters, macrons, apostrophes, or trailing punctuation.
        int letterCount = 0;
        for (int i = 0; i < n; i++) {
            char c = token.charAt(i);
            if (isRomajiLetter(c)) {
                letterCount++;
            } else if (c != '\'' && c != '-' && isMiddleIndex(token, i)) {
                return List.of(token);
            }
        }
        if (letterCount == 0) {
            return List.of(token);
        }

        List<String> moras = new ArrayList<>(Math.max(2, n / 2));
        int i = 0;
        // Include any leading non-letter marks with the first mora.
        int prefixStart = 0;
        while (i < n && !isRomajiLetter(token.charAt(i))) {
            i++;
        }

        while (i < n) {
            int start = prefixStart >= 0 ? prefixStart : i;
            prefixStart = -1;

            char c0 = lowerAscii(token.charAt(i));
            if (!isRomajiLetter(token.charAt(i))) {
                // Attach trailing punctuation to the last mora.
                if (!moras.isEmpty()) {
                    int last = moras.size() - 1;
                    moras.set(last, moras.get(last) + token.substring(i));
                } else {
                    moras.add(token.substring(start));
                }
                break;
            }

            // 1. Standalone vowel (including macron vowels ā ē ī ō ū).
            if (isVowelOrMacron(token.charAt(i))) {
                i++;
                i = consumeApostrophe(token, i);
                moras.add(token.substring(start, i));
                continue;
            }

            // 2. Syllabic 'n' / 'm' (ん):
            //    - 'n' followed by apostrophe/hyphen ("n'ai")
            //    - 'n' at end of word ("un", "kimi-n")
            //    - 'n' followed by a consonant OTHER than 'y' ("unmei", "kantan", "konnichiwa" -> ko-n-ni-chi-wa)
            //    - 'm' before 'b', 'p', 'm' ("shimbun", "sampo", "unmei")
            if (c0 == 'n') {
                if (i + 1 >= n || !isRomajiLetter(token.charAt(i + 1))) {
                    i++;
                    moras.add(token.substring(start, i));
                    continue;
                }
                char c1 = token.charAt(i + 1);
                if (c1 == '\'' || c1 == '-') {
                    i += 2;
                    moras.add(token.substring(start, i));
                    continue;
                }
                char lc1 = lowerAscii(c1);
                if (!isVowelOrMacron(c1) && lc1 != 'y') {
                    i++;
                    moras.add(token.substring(start, i));
                    continue;
                }
            } else if (c0 == 'm' && i + 1 < n) {
                char lc1 = lowerAscii(token.charAt(i + 1));
                if (lc1 == 'b' || lc1 == 'p' || lc1 == 'm') {
                    i++;
                    moras.add(token.substring(start, i));
                    continue;
                }
            }

            // 3. Geminate sokuon consonant ('kk', 'ss', 'tt', 'pp', 'tch', 'ssh', 'dd', 'gg', 'zz', 'jj'):
            //    Keep the sokuon as its own mora ("kitte" -> ["ki", "t", "te"]) so per-character kana
            //    slots match 1:1 and multi-kanji compounds can coalesce ["ga"+"k" -> "gak", "ko"+"u" -> "kou"].
            if (i + 1 < n && isRomajiLetter(token.charAt(i + 1))) {
                char lc1 = lowerAscii(token.charAt(i + 1));
                if ((c0 == lc1 && !isVowelOrMacron(token.charAt(i)) && c0 != 'n')
                        || (c0 == 't' && lc1 == 'c' && i + 2 < n && lowerAscii(token.charAt(i + 2)) == 'h')) {
                    i++;
                    moras.add(token.substring(start, i));
                    continue;
                }
            }

            // 4. Consonant onset + vowel:
            //    3-char onsets: "tsu", "chi", "shi", "sha", "shu", "sho", "cha", "chu", "cho",
            //                   "kya", "kyu", "kyo", "gya", "gyu", "gyo", "nya", "nyu", "nyo",
            //                   "hya", "hyu", "hyo", "bya", "byu", "byo", "pya", "pyu", "pyo",
            //                   "mya", "myu", "myo", "rya", "ryu", "ryo", "dzu", "jya", "jyu", "jyo"
            int onsetLen = onsetLength(token, i);
            int afterOnset = i + onsetLen;
            if (afterOnset < n && isVowelOrMacron(token.charAt(afterOnset))) {
                i = afterOnset + 1;
                i = consumeApostrophe(token, i);
                moras.add(token.substring(start, i));
            } else {
                // Non-standard cluster (e.g. loanword or English fragment): consume up to next vowel + 1.
                i++;
                while (i < n && isRomajiLetter(token.charAt(i)) && !isVowelOrMacron(token.charAt(i))) {
                    i++;
                }
                if (i < n && isVowelOrMacron(token.charAt(i))) {
                    i++;
                }
                moras.add(token.substring(start, i));
            }
        }

        // Attach any trailing punctuation that remained at the end of token.
        if (i < n && !moras.isEmpty()) {
            int last = moras.size() - 1;
            moras.set(last, moras.get(last) + token.substring(i));
        }
        return moras;
    }

    /**
     * Groups raw moras into syllable-sized units by merging standalone coda/long-vowel pieces
     * ({@code ["To", "o", "ma", "wa", "ri"] -> ["Too", "ma", "wa", "ri"]},
     * {@code ["u", "n", "me", "i"] -> ["un", "mei"]}) when reducing down toward {@code targetCount}.
     */
    public static List<String> partitionMorasToSlots(
            String token,
            int targetSlots,
            @Nullable List<String> slotGuides,
            @Nullable String[] slotTexts) {
        if (targetSlots <= 0) {
            return Collections.emptyList();
        }
        if (targetSlots == 1 || token == null || token.isEmpty()) {
            return List.of(token != null ? token : "");
        }

        // First: strip matching trailing okurigana slots from the right!
        // Example: token="Toomawari", slots=["遠", "回", "り"], slotGuides=["", "", "ri"]
        //   -> slot 2 gets "ri" directly! Remaining token="Toomawa" across 2 kanji ["遠", "回"]!
        // Example: token="mitsuketa", slots=["見", "つ", "け", "た"], slotGuides=["", "tsu", "ke", "ta"]
        //   -> slots 1, 2, 3 get "tsu", "ke", "ta"; slot 0 ("見") gets "mi"!
        String[] result = new String[targetSlots];
        int rightSlot = targetSlots - 1;
        int tokenEnd = token.length();

        // Separate trailing punctuation from token so okurigana suffix matching isn't blocked by '!' or ','
        int punctStart = tokenEnd;
        while (punctStart > 0 && !isRomajiLetter(token.charAt(punctStart - 1))) {
            punctStart--;
        }
        String trailingPunct = token.substring(punctStart);
        String cleanToken = token.substring(0, punctStart);
        int cleanEnd = cleanToken.length();

        while (rightSlot > 0 && cleanEnd > 0) {
            String slotText = slotTexts != null && rightSlot < slotTexts.length ? slotTexts[rightSlot] : "";
            String guide = slotGuides != null && rightSlot < slotGuides.size() ? slotGuides.get(rightSlot) : "";
            boolean isKanaSlot = !slotText.isEmpty() && isAllKanaOrPunct(slotText);
            if (!isKanaSlot || guide == null || guide.isEmpty()) {
                break;
            }
            String normGuide = normalizeLetters(guide);
            if (normGuide.isEmpty()) {
                break;
            }
            int matchStart = endsWithNormalized(cleanToken, cleanEnd, normGuide);
            if (matchStart <= 0) {
                break;
            }
            String piece = cleanToken.substring(matchStart, cleanEnd);
            if (rightSlot == targetSlots - 1 && !trailingPunct.isEmpty()) {
                piece = piece + trailingPunct;
                trailingPunct = "";
            }
            result[rightSlot] = piece;
            cleanEnd = matchStart;
            rightSlot--;
        }

        // Also strip matching leading kana prefix slots from the left (e.g. "お祝い" -> "o" + "iwai").
        int leftSlot = 0;
        int cleanStart = 0;
        while (leftSlot < rightSlot && cleanStart < cleanEnd) {
            String slotText = slotTexts != null && leftSlot < slotTexts.length ? slotTexts[leftSlot] : "";
            String guide = slotGuides != null && leftSlot < slotGuides.size() ? slotGuides.get(leftSlot) : "";
            boolean isKanaSlot = !slotText.isEmpty() && isAllKanaOrPunct(slotText);
            if (!isKanaSlot || guide == null || guide.isEmpty()) {
                break;
            }
            String normGuide = normalizeLetters(guide);
            if (normGuide.isEmpty()) {
                break;
            }
            int matchEnd = startsWithNormalized(cleanToken, cleanStart, cleanEnd, normGuide);
            if (matchEnd < 0 || matchEnd >= cleanEnd) {
                break;
            }
            result[leftSlot] = cleanToken.substring(cleanStart, matchEnd);
            cleanStart = matchEnd;
            leftSlot++;
        }

        String middle = cleanToken.substring(cleanStart, cleanEnd)
                + (rightSlot == targetSlots - 1 ? trailingPunct : "");
        int remSlots = rightSlot - leftSlot + 1;

        if (remSlots == 1) {
            result[leftSlot] = middle;
        } else {
            List<String> moras = splitMorasRaw(middle);
            List<String> grouped = fitMorasToCount(moras, middle, remSlots,
                    slotGuides != null ? slotGuides.subList(
                            Math.min(leftSlot, slotGuides.size()),
                            Math.min(rightSlot + 1, slotGuides.size())) : null);
            for (int k = 0; k < remSlots; k++) {
                result[leftSlot + k] = k < grouped.size() ? grouped.get(k) : "";
            }
        }

        List<String> out = new ArrayList<>(targetSlots);
        for (String s : result) {
            out.add(s != null ? s : "");
        }
        return out;
    }

    /** Appends moras of one letter to the mora before them, until only {@code count} moras are left. */
    private static void mergeSingleLetters(List<String> moras, int count, Predicate<Character> letter) {
        for (int i = 1; i < moras.size() && moras.size() > count; i++) {
            String mora = moras.get(i);
            if (mora.length() == 1 && letter.test(mora.charAt(0))) {
                moras.set(i - 1, moras.get(i - 1) + mora);
                moras.remove(i);
                i--;
            }
        }
    }

    /** Joins the moras to {@code count} parts with about the same number of moras. */
    private static List<String> distribute(List<String> moras, int count) {
        List<String> parts = new ArrayList<>(count);
        final int size = moras.size();
        int start = 0;
        for (int i = 0; i < count; i++) {
            int end = i == count - 1 ? size : Math.max(start + 1, (i + 1) * size / count);
            // Every later part needs a mora too.
            end = Math.min(end, size - (count - 1 - i));
            parts.add(joinList(moras, start, end));
            start = end;
        }
        return parts;
    }

    private static List<String> fitMorasToCount(
            List<String> rawMoras,
            String original,
            int count,
            @Nullable List<String> guides) {
        if (count <= 0) {
            return Collections.emptyList();
        }
        if (count == 1) {
            return List.of(original);
        }
        if (rawMoras.isEmpty()) {
            List<String> fallback = new ArrayList<>(count);
            fallback.add(original);
            for (int i = 1; i < count; i++) fallback.add("");
            return fallback;
        }
        if (rawMoras.size() == count) {
            return rawMoras;
        }

        // First coalesce dependent moras (geminate consonant onto preceding/following kanji,
        // syllabic 'n'/'m' and long vowels onto preceding CV) until size == count or no more dependent moras.
        List<String> units = new ArrayList<>(rawMoras);
        // Merge standalone geminate consonant (e.g. ["ga", "k", "ko", "u"] -> ["gak", "ko", "u"])
        mergeSingleLetters(units, count, c -> !isVowelOrMacron(c) && lowerAscii(c) != 'n');
        // Merge syllabic 'n'/'m' onto preceding CV ("u"+"n" -> "un", "ka"+"n" -> "kan")
        mergeSingleLetters(units, count, c -> lowerAscii(c) == 'n' || lowerAscii(c) == 'm');
        // Merge long/diphthong single vowel onto preceding CV ("To"+"o" -> "Too", "me"+"i" -> "mei", "ko"+"u" -> "kou")
        mergeSingleLetters(units, count, JapaneseMoraSplitter::isVowelOrMacron);

        if (units.size() == count) {
            return units;
        }

        // If guides exist and the first guide matches a prefix of units, anchor it!
        if (guides != null && !guides.isEmpty() && units.size() > count) {
            String g0 = normalizeLetters(guides.get(0));
            if (!g0.isEmpty()) {
                StringBuilder acc = new StringBuilder();
                for (int take = 1; take <= units.size() - (count - 1); take++) {
                    acc.append(normalizeLetters(units.get(take - 1)));
                    if (acc.toString().equals(g0)) {
                        List<String> out = new ArrayList<>(count);
                        StringBuilder first = new StringBuilder();
                        for (int j = 0; j < take; j++) first.append(units.get(j));
                        out.add(first.toString());
                        List<String> tail = fitMorasToCount(
                                units.subList(take, units.size()),
                                joinList(units, take, units.size()),
                                count - 1,
                                guides.size() > 1 ? guides.subList(1, guides.size()) : null);
                        out.addAll(tail);
                        return out;
                    }
                }
            }
        }

        if (units.size() > count) {
            // Distribute units evenly across `count` slots (e.g. 3 moras ["ma", "wa"] across 1 kanji -> "mawa",
            // or ["to", "ma", "do"] across 2 kanji ["戸", "惑"] -> ["to", "mado"] or ["toma", "do"]).
            // In Japanese 2-kanji kunyomi compounds (遠回 = too-mawa, 戸惑 = toma-do / to-mado, 足音 = ashi-oto),
            // even distribution `Math.round(i * M / count)` places moras balanced across each kanji!
            return distribute(units, count);
        }

        // Fewer moras than slots (e.g. 1-mora reading "hi" across 2 kanji "日" + silent/iteration, or "kyou" ["kyo","u"] vs 2 slots):
        // Note: if rawMoras had enough moras (e.g. "kyou" -> rawMoras=["kyo", "u"], count=2), use rawMoras!
        if (rawMoras.size() >= count) {
            return distribute(rawMoras, count);
        }

        // Truly fewer moras than slots (e.g. "ki" for 2 chars): place on the FIRST slot, leave rest empty
        // so romaji starts directly under the first kanji and never shifts right!
        List<String> out = new ArrayList<>(count);
        for (int s = 0; s < count; s++) {
            out.add(s < units.size() ? units.get(s) : "");
        }
        return out;
    }

    /** @return one chunk per slot, or null when the line cannot be aligned. */
    @Nullable
    public static AlignedChunk[] alignJapaneseLineToSlots(
            String wholeRoman,
            String[] ownWords,
            boolean[] isLatinWord,
            @Nullable List<String> guides) {
        return alignJapaneseLineToSlots(wholeRoman, ownWords, isLatinWord, guides, false);
    }

    @Nullable
    static AlignedChunk[] alignJapaneseLineToSlots(
            String wholeRoman,
            String[] ownWords,
            boolean[] isLatinWord,
            @Nullable List<String> guides,
            boolean allowHanOnly) {
        if (wholeRoman == null || ownWords == null || ownWords.length == 0) {
            return null;
        }
        if (!(allowHanOnly ? hasJapaneseScript(ownWords, true) : hasJapaneseScript(ownWords))) {
            return null;
        }
        JapaneseSlotAligner aligner = new JapaneseSlotAligner(wholeRoman, ownWords, isLatinWord, guides);
        if (!aligner.canAlign()) {
            return null;
        }
        return aligner.tokens.length == 1 ? aligner.alignSingleToken() : aligner.align();
    }

    /**
     * Splits the reading of a word between the parts of the word.
     *
     * @param parts   The parts, which are replaced by parts with a reading.
     * @param texts   The text of each part.
     * @param guides  The expected reading of each part, or an empty text. Used for a part
     *                that gets nothing of the reading.
     */
    static void assignReading(List<Word> parts, String reading, String[] texts, List<String> guides) {
        final int count = parts.size();
        String[] readings = new String[count];
        AlignedChunk[] aligned = alignJapaneseLineToSlots(reading, texts, new boolean[count], guides);
        if (aligned != null && aligned.length == count) {
            for (int i = 0; i < count; i++) {
                String text = aligned[i].text() == null ? "" : aligned[i].text().trim();
                readings[i] = aligned[i].trailingSpace() && !text.isEmpty() ? text + " " : text;
            }
        } else {
            List<String> split = partitionMorasToSlots(reading, count, guides, texts);
            for (int i = 0; i < count && i < split.size(); i++) {
                readings[i] = split.get(i) == null ? "" : split.get(i).trim();
            }
        }

        for (int i = 0; i < count; i++) {
            String partReading = readings[i] == null || readings[i].isEmpty() ? guides.get(i) : readings[i];
            if (!partReading.isEmpty()) {
                parts.set(i, parts.get(i).withRomaji(partReading));
            }
        }
    }

    private static final class JapaneseSlotAligner extends ReadingSlotAligner {

        private final String[] normTokens;
        private final int[] tokenMoraCounts;
        private final String[] slotNormGuides;
        private final boolean[] slotIsKanaOrLatin;
        private final StringBuilder scratch = new StringBuilder(32);

        JapaneseSlotAligner(String reading, String[] ownWords, boolean[] isLatinWord,
                            @Nullable List<String> guides) {
            super(reading, ownWords, isLatinWord, guides, JapaneseMoraSplitter::hasLettersOrKanaOrHan);

            normTokens = new String[tokens.length];
            tokenMoraCounts = new int[tokens.length];
            for (int t = 0; t < tokens.length; t++) {
                normTokens[t] = normalizeLetters(tokens[t]);
                tokenMoraCounts[t] = Math.max(1, splitMorasRaw(tokens[t]).size());
            }

            final int slotCount = readableSlotCount();
            slotNormGuides = new String[slotCount];
            slotIsKanaOrLatin = new boolean[slotCount];
            for (int s = 0; s < slotCount; s++) {
                String word = readableWord(s);
                String guide = readableGuide(s);
                slotIsKanaOrLatin[s] = isLatinSlot(s) || isAllKanaOrPunct(word);
                if (isLatinSlot(s)) {
                    slotNormGuides[s] = normalizeLetters(word);
                } else if (slotIsKanaOrPunct(word)) {
                    String cleanGuide = normalizeLetters(guide);
                    if (!cleanGuide.isEmpty() && isParticleGuideOverride(word, cleanGuide)) {
                        slotNormGuides[s] = cleanGuide;
                    } else {
                        String kanaRom = KanaRomanizer.romanize(word);
                        slotNormGuides[s] = normalizeLetters(!kanaRom.isEmpty() ? kanaRom : guide);
                    }
                } else {
                    slotNormGuides[s] = normalizeLetters(guide);
                }
                slotUnits[s] = Math.max(1, countSpokenChars(word, isLatinSlot(s)));
            }
        }

        @Override
        protected int maxSlotsOfToken(int token, int slotEnd) {
            return Math.max(6, tokenMoraCounts[token] + 2);
        }

        @Override
        protected double costOfToken(int token, int slotStart, int slotEnd, int units) {
            String normToken = normTokens[token];
            final int span = slotEnd - slotStart;
            boolean allGuided = true;
            boolean anyGuided = false;
            scratch.setLength(0);
            for (int s = slotStart; s < slotEnd; s++) {
                String g = slotNormGuides[s];
                if (g.isEmpty()) {
                    allGuided = false;
                } else {
                    anyGuided = true;
                    scratch.append(g);
                }
            }

            if (allGuided) {
                double edit = editCost(normToken, scratch.toString());
                // Strongly reward exact kana/guide boundary matches (e.g. "shite" == "shi"+"te" -> 0.0!).
                if (edit == 0.0) {
                    return 0.0;
                }
                // Heavy penalty if every slot is deterministic kana/Latin and the token doesn't match them!
                boolean allDeterministic = true;
                for (int s = slotStart; s < slotEnd; s++) {
                    if (!slotIsKanaOrLatin[s]) {
                        allDeterministic = false;
                        break;
                    }
                }
                return allDeterministic ? edit * 2.2 : edit;
            }

            // Mixed unguided kanji + guided okurigana (e.g. ["遠","回","り"] -> ["", "", "ri"] with "toomawari"):
            double cost = Math.abs(tokenMoraCounts[token] - units) * 1.1 + (span - 1) * 0.15;
            if (anyGuided) {
                // Check suffix okurigana match ("toomawari" ends with "ri" -> bonus!)
                int suffixCheck = slotEnd - 1;
                int tokEnd = normToken.length();
                boolean suffixMatched = true;
                while (suffixCheck >= slotStart && !slotNormGuides[suffixCheck].isEmpty()) {
                    String g = slotNormGuides[suffixCheck];
                    if (tokEnd >= g.length() && normToken.regionMatches(tokEnd - g.length(), g, 0, g.length())) {
                        tokEnd -= g.length();
                        suffixCheck--;
                    } else {
                        suffixMatched = false;
                        break;
                    }
                }
                if (suffixMatched && suffixCheck < slotEnd - 1 && tokEnd > 0) {
                    // Exact okurigana suffix match with non-empty kanji stem remaining!
                    int remKanjiSlots = suffixCheck - slotStart + 1;
                    int remStemMoras = Math.max(1, splitMorasRaw(normToken.substring(0, tokEnd)).size());
                    return Math.abs(remStemMoras - remKanjiSlots) * 0.6;
                }
                if (!suffixMatched) {
                    cost += 6.0;
                }
            }
            return cost;
        }

        @Override
        protected int maxTokensOfSlot(int slot) {
            return Math.max(4, slotUnits[slot] + 2);
        }

        @Override
        protected double costOfSharedSlot(int tokenStart, int tokenEnd, int slot) {
            final int count = tokenEnd - tokenStart;
            String guide = slotNormGuides[slot];
            final double matchCost;
            if (guide.isEmpty()) {
                matchCost = Math.abs(count - slotUnits[slot]) * 1.8;
            } else {
                scratch.setLength(0);
                for (int t = tokenStart; t < tokenEnd; t++) {
                    scratch.append(normTokens[t]);
                }
                matchCost = editCost(scratch.toString(), guide);
            }
            return matchCost + (count - 1) * 0.6;
        }

        @Override
        protected String fallbackGuide(String word) {
            String guide = slotIsKanaOrPunct(word) ? KanaRomanizer.romanize(word) : null;
            return guide == null ? "" : guide;
        }

        @Override
        protected List<String> splitToken(String token, String[] words, List<String> slotGuides) {
            return partitionMorasToSlots(token, words.length, slotGuides, words);
        }

        private double editCost(String a, String b) {
            if (a.equals(b)) return 0.0;
            if (("o".equals(a) && "wo".equals(b)) || ("wo".equals(a) && "o".equals(b))) {
                return 0.1;
            }
            // Equivalence between Hepburn long vowels ("oo"/"ou"/"uu") for low-cost matching.
            if (collapseLongVowels(a).equals(collapseLongVowels(b))) return 0.25;
            return levenshteinCost(a, b, 1.3, 0.3);
        }
    }

    private static boolean isParticleGuideOverride(String kanaSlot, String normGuide) {
        String trimmed = kanaSlot.trim();
        return ("は".equals(trimmed) && ("wa".equals(normGuide) || "ha".equals(normGuide)))
                || ("へ".equals(trimmed) && ("e".equals(normGuide) || "he".equals(normGuide)))
                || ("を".equals(trimmed) && ("o".equals(normGuide) || "wo".equals(normGuide)));
    }

    private static String collapseLongVowels(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (i > 0) {
                char p = sb.charAt(sb.length() - 1);
                if ((p == 'o' && (c == 'u' || c == 'o')) || (p == 'u' && c == 'u')
                        || (p == 'e' && (c == 'i' || c == 'e')) || (p == 'a' && c == 'a')
                        || (p == 'i' && c == 'i')) {
                    continue;
                }
            }
            sb.append(c);
        }
        return sb.toString();
    }

    public static boolean hasJapaneseScript(String[] words) {
        return hasJapaneseScript(words, false) || (hasJapaneseScript(words, true)
                && (KuromojiDictStore.isReady() || JapaneseDictionaryStore.isReady()));
    }

    private static boolean hasJapaneseScript(String[] words, boolean allowHanOnly) {
        boolean hasKana = false;
        boolean hasHan = false;
        boolean hasHangul = false;
        for (String w : words) {
            if (w == null) continue;
            for (int i = 0; i < w.length(); i++) {
                char c = w.charAt(i);
                if (ScriptDetector.isKana(c)) hasKana = true;
                else if (ScriptDetector.isHan(c)) hasHan = true;
                else if (ScriptDetector.isHangul(c)) hasHangul = true;
            }
        }
        return hasKana || (hasHan && !hasHangul && allowHanOnly);
    }

    /**
     * Rejoins provider romanizations shipped split syllable-by-syllable with spaces
     * (such as QQ Music QRC {@code "ka ze no ko e hi ka ri no tsu bu"}) into natural
     * Japanese words aligned against the original lyrics while preserving provider readings.
     */
    @Nullable
    public static List<LyricsLine> normalizeMoraSplitLines(
            @Nullable List<LyricsLine> originalLines,
            @Nullable List<LyricsLine> embedded) {
        return normalizeMoraSplitLines(
                originalLines, embedded, null, KuromojiDictStore.tokenizer());
    }

    @Nullable
    public static List<LyricsLine> normalizeMoraSplitLines(
            @Nullable List<LyricsLine> originalLines,
            @Nullable List<LyricsLine> embedded,
            @Nullable List<LyricsLine> timingReferenceLines) {
        return normalizeMoraSplitLines(
                originalLines, embedded, timingReferenceLines, KuromojiDictStore.tokenizer());
    }

    @Nullable
    public static List<LyricsLine> normalizeMoraSplitLines(
            @Nullable List<LyricsLine> originalLines,
            @Nullable List<LyricsLine> embedded,
            @Nullable KuromojiTokenizer tokenizer) {
        return normalizeMoraSplitLines(originalLines, embedded, null, tokenizer);
    }

    @Nullable
    public static List<LyricsLine> normalizeMoraSplitLines(
            @Nullable List<LyricsLine> originalLines,
            @Nullable List<LyricsLine> embedded,
            @Nullable List<LyricsLine> timingReferenceLines,
            @Nullable KuromojiTokenizer tokenizer) {
        if (originalLines == null || embedded == null
                || originalLines.isEmpty() || embedded.size() != originalLines.size()) {
            return embedded;
        }
        if (!isMoraSplitJapanese(originalLines, embedded)) {
            return embedded;
        }

        List<LyricsLine> sortedRefs = null;
        if (tokenizer == null && timingReferenceLines != null && !timingReferenceLines.isEmpty()) {
            sortedRefs = new ArrayList<>(timingReferenceLines);
            sortedRefs.sort(Comparator.comparingLong(LyricsLine::startTimeMs));
        }

        int refCursor = 0;
        List<LyricsLine> out = null;
        for (int i = 0; i < embedded.size(); i++) {
            LyricsLine orig = originalLines.get(i);
            LyricsLine emb = embedded.get(i);
            LyricsLine timedRef = null;
            if (sortedRefs != null && orig.hasWords()) {
                int matchedIdx = findMatchingTimingReference(emb, sortedRefs, refCursor);
                if (matchedIdx >= 0) {
                    timedRef = sortedRefs.get(matchedIdx);
                    refCursor = matchedIdx + 1;
                }
            }
            LyricsLine normalized = normalizeMoraSplitLine(orig, emb, timedRef, tokenizer);
            if (normalized != emb) {
                if (out == null) {
                    out = new ArrayList<>(embedded);
                }
                out.set(i, normalized);
            }
        }
        return out != null ? out : embedded;
    }

    static boolean isMoraSplitJapanese(
            List<LyricsLine> originalLines,
            List<LyricsLine> embedded) {
        boolean trackHasKana = false;
        for (LyricsLine line : originalLines) {
            if (line.text() != null && ScriptDetector.containsKana(line.text())) {
                trackHasKana = true;
                break;
            }
        }
        if (!trackHasKana) {
            return false;
        }

        int totalLatinTokens = 0;
        int singleMoraTokens = 0;
        int moraSplitLines = 0;
        for (int i = 0; i < embedded.size(); i++) {
            String origText = originalLines.get(i).text();
            String embText = embedded.get(i).text();
            if (origText == null || embText == null) {
                continue;
            }
            if (!ScriptDetector.containsHanOrKana(origText)
                    || ScriptDetector.contains(origText, Character.UnicodeScript.HANGUL)) {
                continue;
            }
            MoraLineStats stats = measureMoraTokens(embText);
            if (stats.latinTokens > 0) {
                totalLatinTokens += stats.latinTokens;
                singleMoraTokens += stats.singleMoraTokens;
                if (stats.isMoraSplit()) {
                    moraSplitLines++;
                }
            }
        }
        return moraSplitLines > 0
                && singleMoraTokens >= 4
                && singleMoraTokens * 10 >= totalLatinTokens * 6;
    }

    private record MoraLineStats(int latinTokens, int singleMoraTokens) {
        boolean isMoraSplit() {
            return singleMoraTokens >= 4 && singleMoraTokens * 10 >= latinTokens * 7;
        }
    }

    private static MoraLineStats measureMoraTokens(String text) {
        int latinTokens = 0;
        int singleMora = 0;
        String[] rawTokens = text.trim().split("\\s+");
        for (String raw : rawTokens) {
            String core = trimOuterPunctuation(raw);
            if (core.isEmpty() || !hasLatinLetter(core) || ScriptDetector.containsHanOrKana(core)) {
                continue;
            }
            latinTokens++;
            if (core.length() <= 4 && splitMorasRaw(core).size() <= 1) {
                singleMora++;
            }
        }
        return new MoraLineStats(latinTokens, singleMora);
    }

    private static LyricsLine normalizeMoraSplitLine(
            LyricsLine origLine,
            LyricsLine embLine,
            @Nullable LyricsLine timedRomaLine,
            @Nullable KuromojiTokenizer tokenizer) {
        String origRaw = origLine.text();
        String romaRaw = embLine.text();
        if (origRaw == null || romaRaw == null) {
            return embLine;
        }
        String origTrim = origRaw.trim();
        String romaTrim = romaRaw.trim();
        if (origTrim.isEmpty() || romaTrim.isEmpty()
                || !ScriptDetector.containsHanOrKana(origTrim)
                || ScriptDetector.contains(origTrim, Character.UnicodeScript.HANGUL)
                || !measureMoraTokens(romaTrim).isMoraSplit()) {
            return embLine;
        }

        String wrapOpen = "";
        String wrapClose = "";
        if (isParenthesized(origTrim) && isParenthesized(romaTrim)) {
            wrapOpen = origTrim.substring(0, 1);
            wrapClose = origTrim.substring(origTrim.length() - 1);
            origTrim = origTrim.substring(1, origTrim.length() - 1).trim();
            romaTrim = romaTrim.substring(1, romaTrim.length() - 1).trim();
            if (origTrim.isEmpty() || romaTrim.isEmpty()) {
                return embLine;
            }
        }

        AtomicSlots slots = extractAtomicSlots(origTrim);
        if (slots.count == 0) {
            return embLine;
        }

        List<String> guides = buildSlotGuides(origTrim, slots, tokenizer);
        if (tokenizer == null && timedRomaLine != null) {
            applyTimedQrcGuides(origTrim, origLine, slots, timedRomaLine, guides);
        }
        AlignedChunk[] aligned = alignJapaneseLineToSlots(
                romaTrim, slots.texts, slots.isLatin, guides, true);
        if (aligned == null || aligned.length != slots.count) {
            return embLine;
        }

        boolean[] bunsetsuBreaks = tokenizer != null
                ? KuromojiRomanizer.bunsetsuBreakAfterChar(origTrim, tokenizer)
                : null;

        String rebuilt = rebuildWordSpacedReading(slots, aligned, bunsetsuBreaks);
        if (rebuilt.isEmpty() || !lettersMatch(rebuilt, romaTrim)) {
            return embLine;
        }

        String finalText = wrapOpen + rebuilt + wrapClose;
        if (finalText.equals(romaRaw) && embLine.words().isEmpty()) {
            return embLine;
        }
        // Drop per-mora words so downstream animators split syllables cleanly along real word bounds.
        return origLine.withText(finalText, Collections.emptyList());
    }

    private static final class AtomicSlots {
        final int count;
        final int[] starts;
        final int[] ends;
        final String[] texts;
        final boolean[] isLatin;
        final boolean[] spaceAfter;

        AtomicSlots(int count, int[] starts, int[] ends, String[] texts,
                    boolean[] isLatin, boolean[] spaceAfter) {
            this.count = count;
            this.starts = starts;
            this.ends = ends;
            this.texts = texts;
            this.isLatin = isLatin;
            this.spaceAfter = spaceAfter;
        }
    }

    private static AtomicSlots extractAtomicSlots(String text) {
        final int len = text.length();
        List<Integer> starts = new ArrayList<>(len);
        List<Integer> ends = new ArrayList<>(len);
        List<String> texts = new ArrayList<>(len);
        List<Boolean> isLatin = new ArrayList<>(len);
        List<Boolean> spaceAfter = new ArrayList<>(len);

        int i = 0;
        while (i < len) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                if (!spaceAfter.isEmpty()) {
                    spaceAfter.set(spaceAfter.size() - 1, true);
                }
                i++;
                continue;
            }
            if (isLatinWordChar(c)) {
                int start = i;
                i++;
                while (i < len) {
                    char nc = text.charAt(i);
                    if (isLatinWordChar(nc)) {
                        i++;
                    } else if ((nc == '\'' || nc == '-') && i + 1 < len && isLatinWordChar(text.charAt(i + 1))) {
                        i++;
                    } else {
                        break;
                    }
                }
                starts.add(start);
                ends.add(i);
                texts.add(text.substring(start, i));
                isLatin.add(true);
                spaceAfter.add(false);
                continue;
            }
            if (ScriptDetector.isHan(c)) {
                starts.add(i);
                ends.add(i + 1);
                texts.add(text.substring(i, i + 1));
                isLatin.add(false);
                spaceAfter.add(false);
                i++;
                continue;
            }
            if (ScriptDetector.isKana(c)) {
                int start = i;
                i++;
                while (i < len && isSmallCombiningKana(text.charAt(i))) {
                    i++;
                }
                starts.add(start);
                ends.add(i);
                texts.add(text.substring(start, i));
                isLatin.add(false);
                spaceAfter.add(false);
                continue;
            }
            // Standalone non-word punctuation preserves separation rather than becoming a DP slot.
            i++;
        }

        final int n = texts.size();
        int[] sArr = new int[n];
        int[] eArr = new int[n];
        String[] tArr = new String[n];
        boolean[] lArr = new boolean[n];
        boolean[] spArr = new boolean[n];
        for (int k = 0; k < n; k++) {
            sArr[k] = starts.get(k);
            eArr[k] = ends.get(k);
            tArr[k] = texts.get(k);
            lArr[k] = isLatin.get(k);
            spArr[k] = spaceAfter.get(k);
        }
        return new AtomicSlots(n, sArr, eArr, tArr, lArr, spArr);
    }

    private static List<String> buildSlotGuides(
            String origText,
            AtomicSlots slots,
            @Nullable KuromojiTokenizer tokenizer) {
        String[] contextual = tokenizer != null
                ? KuromojiRomanizer.syllableReadingsForSlots(origText, slots.starts, slots.ends, tokenizer)
                : LocalRomanizer.syllableReadingsInContext(origText, slots.starts, slots.ends);
        List<String> guides = new ArrayList<>(slots.count);
        for (int i = 0; i < slots.count; i++) {
            if (slots.isLatin[i]) {
                guides.add(slots.texts[i]);
                continue;
            }
            String g = (contextual != null && i < contextual.length && contextual[i] != null)
                    ? contextual[i].trim() : "";
            if (g.isEmpty() && slotIsKanaOrPunct(slots.texts[i])) {
                g = KanaRomanizer.romanize(slots.texts[i]);
            }
            guides.add(g);
        }
        return guides;
    }

    private static int findMatchingTimingReference(
            LyricsLine emb,
            List<LyricsLine> sortedRefs,
            int startIdx) {
        String embText = emb.text() != null ? emb.text().trim() : "";
        if (embText.isEmpty()) {
            return -1;
        }
        int bestIdx = -1;
        long bestDiff = Long.MAX_VALUE;
        for (int k = startIdx; k < sortedRefs.size(); k++) {
            LyricsLine cand = sortedRefs.get(k);
            if (!cand.hasWords()) {
                continue;
            }
            String candText = cand.text() != null ? cand.text().trim() : "";
            if (!embText.equals(candText)) {
                continue;
            }
            long diff = Math.abs(cand.startTimeMs() - emb.startTimeMs());
            if (diff < bestDiff) {
                bestDiff = diff;
                bestIdx = k;
                if (diff == 0L) {
                    break;
                }
            }
        }
        return bestIdx;
    }

    /**
     * Enriches unguided Kanji slots using word-to-mora QRC timestamps when the offline Japanese
     * morphological dictionary is not downloaded.
     */
    private static void applyTimedQrcGuides(
            String origTrim,
            LyricsLine origLine,
            AtomicSlots slots,
            LyricsLine timedRomaLine,
            List<String> guides) {
        if (!origLine.hasWords() || !timedRomaLine.hasWords()) {
            return;
        }
        boolean hasUnguidedHan = false;
        for (int i = 0; i < slots.count; i++) {
            if (!slots.isLatin[i] && guides.get(i).isEmpty()) {
                hasUnguidedHan = true;
                break;
            }
        }
        if (!hasUnguidedHan) {
            return;
        }

        List<Word> origWords = origLine.words();
        List<Word> romaWords = timedRomaLine.words();
        final int owCount = origWords.size();
        int[] owCharStart = new int[owCount];
        int[] owCharEnd = new int[owCount];
        long[] owRelStart = new long[owCount];
        long[] owRelEnd = new long[owCount];

        final long origLineStart = origLine.startTimeMs();
        final long romaLineStart = timedRomaLine.startTimeMs();
        int charCursor = 0;
        for (int k = 0; k < owCount; k++) {
            Word ow = origWords.get(k);
            owRelStart[k] = ow.startMs() - origLineStart;
            owRelEnd[k] = Math.max(owRelStart[k] + 1L, ow.endMs() - origLineStart);
            owCharStart[k] = -1;
            owCharEnd[k] = -1;

            String wText = ow.text() != null ? ow.text().trim() : "";
            if (wText.isEmpty()) {
                continue;
            }
            int found = origTrim.indexOf(wText, charCursor);
            if (found < 0 && wText.length() > 1) {
                String stripped = stripOuterParens(wText);
                if (!stripped.isEmpty()) {
                    wText = stripped;
                    found = origTrim.indexOf(wText, charCursor);
                }
            }
            if (found >= 0) {
                owCharStart[k] = found;
                owCharEnd[k] = found + wText.length();
                charCursor = owCharEnd[k];
            }
        }

        StringBuilder[] wordRoma = new StringBuilder[owCount];
        for (Word rw : romaWords) {
            String rwText = stripWhitespace(rw.text());
            if (rwText.isEmpty()) {
                continue;
            }
            long rwEnd = Math.max(rw.startMs(), rw.endMs());
            long rwMid = (rw.startMs() + rwEnd) / 2L - romaLineStart;
            int targetOw = -1;
            long bestDist = Long.MAX_VALUE;
            for (int k = 0; k < owCount; k++) {
                if (owCharStart[k] < 0) {
                    continue;
                }
                long dist;
                if (rwMid >= owRelStart[k] && rwMid < owRelEnd[k]) {
                    dist = 0L;
                } else if (rwMid < owRelStart[k]) {
                    dist = owRelStart[k] - rwMid;
                } else {
                    dist = rwMid - owRelEnd[k];
                }
                if (dist < bestDist) {
                    bestDist = dist;
                    targetOw = k;
                    if (dist == 0L) {
                        break;
                    }
                }
            }
            if (targetOw >= 0 && bestDist <= 150L) {
                if (wordRoma[targetOw] == null) {
                    wordRoma[targetOw] = new StringBuilder();
                }
                wordRoma[targetOw].append(rwText);
            }
        }

        for (int k = 0; k < owCount; k++) {
            if (owCharStart[k] < 0 || wordRoma[k] == null || wordRoma[k].length() == 0) {
                continue;
            }
            int wStart = owCharStart[k];
            int wEnd = owCharEnd[k];
            int firstSlot = -1;
            int lastSlot = -1;
            int unguidedSlot = -1;
            int unguidedCount = 0;
            for (int s = 0; s < slots.count; s++) {
                if (slots.ends[s] <= wStart || slots.starts[s] >= wEnd) {
                    continue;
                }
                if (firstSlot < 0) {
                    firstSlot = s;
                }
                lastSlot = s;
                if (!slots.isLatin[s] && guides.get(s).isEmpty()) {
                    unguidedSlot = s;
                    unguidedCount++;
                }
            }
            if (unguidedCount != 1) {
                continue;
            }

            String timedSlice = wordRoma[k].toString().toLowerCase(Locale.ROOT);
            int prefixLen = 0;
            for (int s = firstSlot; s < unguidedSlot; s++) {
                String known = normalizeLetters(guides.get(s));
                if (!known.isEmpty() && timedSlice.startsWith(known, prefixLen)) {
                    prefixLen += known.length();
                }
            }
            int suffixLen = timedSlice.length();
            for (int s = lastSlot; s > unguidedSlot; s--) {
                String known = normalizeLetters(guides.get(s));
                if (!known.isEmpty() && suffixLen - known.length() > prefixLen
                        && timedSlice.regionMatches(suffixLen - known.length(), known, 0, known.length())) {
                    suffixLen -= known.length();
                }
            }
            if (suffixLen > prefixLen) {
                guides.set(unguidedSlot, timedSlice.substring(prefixLen, suffixLen));
            }
        }
    }

    private static String stripOuterParens(String text) {
        int start = 0;
        int end = text.length();
        while (start < end) {
            char c = text.charAt(start);
            if (c == '(' || c == '（') {
                start++;
            } else {
                break;
            }
        }
        while (end > start) {
            char c = text.charAt(end - 1);
            if (c == ')' || c == '）') {
                end--;
            } else {
                break;
            }
        }
        return text.substring(start, end).trim();
    }

    private static String rebuildWordSpacedReading(
            AtomicSlots slots,
            AlignedChunk[] aligned,
            @Nullable boolean[] bunsetsuBreaks) {
        StringBuilder sb = new StringBuilder();
        int prevSlot = -1;
        for (int i = 0; i < slots.count; i++) {
            String piece = slots.isLatin[i]
                    ? slots.texts[i]
                    : stripWhitespace(aligned[i] != null ? aligned[i].text() : null);
            if (piece.isEmpty()) {
                continue;
            }
            if (prevSlot >= 0 && shouldBreakBetweenSlots(slots, prevSlot, i, bunsetsuBreaks)) {
                sb.append(' ');
            }
            sb.append(piece);
            prevSlot = i;
        }
        return sb.toString().trim();
    }

    private static boolean shouldBreakBetweenSlots(
            AtomicSlots slots,
            int prevSlot,
            int currSlot,
            @Nullable boolean[] bunsetsuBreaks) {
        if (slots.spaceAfter[prevSlot] || slots.isLatin[prevSlot] || slots.isLatin[currSlot]) {
            return true;
        }
        if (bunsetsuBreaks != null) {
            int from = Math.max(0, slots.ends[prevSlot] - 1);
            int to = Math.min(bunsetsuBreaks.length - 1, slots.starts[currSlot] - 1);
            for (int c = from; c <= to; c++) {
                if (bunsetsuBreaks[c]) {
                    return true;
                }
            }
            return false;
        }
        // Fallback without morphological analyzer: split when Hiragana flows into Kanji or Katakana,
        // keeping kanji + okurigana stems and consecutive kana words joined.
        String prevText = slots.texts[prevSlot];
        String currText = slots.texts[currSlot];
        if (prevText.isEmpty() || currText.isEmpty()) {
            return false;
        }
        char prevLast = prevText.charAt(prevText.length() - 1);
        char currFirst = currText.charAt(0);
        boolean prevHiragana = Character.UnicodeScript.of(prevLast) == Character.UnicodeScript.HIRAGANA;
        boolean currKanjiOrKatakana = ScriptDetector.isHan(currFirst)
                || Character.UnicodeScript.of(currFirst) == Character.UnicodeScript.KATAKANA;
        return prevHiragana && currKanjiOrKatakana;
    }

    private static boolean lettersMatch(String a, String b) {
        return normalizedLetterKey(a).equals(normalizedLetterKey(b));
    }

    private static String normalizedLetterKey(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            if (Character.isLetterOrDigit(cp)) {
                sb.appendCodePoint(Character.toLowerCase(cp));
            }
            i += Character.charCount(cp);
        }
        return sb.toString();
    }

    private static String stripWhitespace(@Nullable String s) {
        if (s == null || s.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!Character.isWhitespace(c)) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String trimOuterPunctuation(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && !Character.isLetterOrDigit(s.charAt(start))) {
            start++;
        }
        while (end > start && !Character.isLetterOrDigit(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(start, end);
    }

    private static boolean isParenthesized(String s) {
        if (s.length() < 2) {
            return false;
        }
        char first = s.charAt(0);
        char last = s.charAt(s.length() - 1);
        return (first == '(' && last == ')') || (first == '（' && last == '）');
    }

    private static boolean isLatinWordChar(char c) {
        return Character.isLetterOrDigit(c) && Character.UnicodeScript.of(c) == Character.UnicodeScript.LATIN
                || (c >= '0' && c <= '9');
    }

    private static boolean hasLatinLetter(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetter(c) && Character.UnicodeScript.of(c) == Character.UnicodeScript.LATIN) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasLettersOrKanaOrHan(String s) {
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            if (Character.isLetterOrDigit(cp) || ScriptDetector.isKana((char) cp) || ScriptDetector.isHan((char) cp)) {
                return true;
            }
            i += Character.charCount(cp);
        }
        return false;
    }

    private static boolean slotIsKanaOrPunct(String s) {
        return s != null && !s.isEmpty() && isAllKanaOrPunct(s);
    }

    private static boolean isAllKanaOrPunct(String s) {
        boolean anyKana = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (ScriptDetector.isKana(c)) {
                anyKana = true;
            } else if (Character.isLetterOrDigit(c) || ScriptDetector.isHan(c)) {
                return false;
            }
        }
        return anyKana;
    }

    private static int countSpokenChars(String w, boolean isLatin) {
        if (isLatin || w == null || w.isEmpty()) return 1;
        int count = 0;
        for (int i = 0; i < w.length(); i++) {
            char c = w.charAt(i);
            // Small palatalizing kana (ゃゅょァィゥェォ) ride on the preceding kana's mora!
            if (isSmallCombiningKana(c)) continue;
            if (ScriptDetector.isHan(c)) {
                count += 2; // Average kanji is ~1.8 moras in Japanese!
            } else if (ScriptDetector.isKana(c)) {
                count += 1;
            }
        }
        return Math.max(1, count);
    }

    static boolean isSmallCombiningKana(char c) {
        return "ゃゅょぁぃぅぇぉゎャュョァィゥェォヮ".indexOf(c) >= 0;
    }

    private static int endsWithNormalized(String text, int endExclusive, String normSuffix) {
        int sIdx = normSuffix.length() - 1;
        int tIdx = endExclusive - 1;
        while (tIdx >= 0 && sIdx >= 0) {
            char tc = text.charAt(tIdx);
            if (tc == '\'' || tc == '-') {
                tIdx--;
                continue;
            }
            if (lowerBaseRomaji(tc) != normSuffix.charAt(sIdx)) {
                return -1;
            }
            tIdx--;
            sIdx--;
        }
        return sIdx < 0 ? tIdx + 1 : -1;
    }

    private static int startsWithNormalized(String text, int startInclusive, int endExclusive, String normPrefix) {
        int pIdx = 0;
        int tIdx = startInclusive;
        while (tIdx < endExclusive && pIdx < normPrefix.length()) {
            char tc = text.charAt(tIdx);
            if (tc == '\'' || tc == '-') {
                tIdx++;
                continue;
            }
            if (lowerBaseRomaji(tc) != normPrefix.charAt(pIdx)) {
                return -1;
            }
            tIdx++;
            pIdx++;
        }
        return pIdx == normPrefix.length() ? tIdx : -1;
    }

    static String normalizeLetters(@Nullable String s) {
        if (s == null || s.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (isRomajiLetter(c)) {
                char b = lowerBaseRomaji(c);
                sb.append(b);
                if (isMacronVowel(c)) {
                    // Expand macron (ō -> oo / ou -> oo) so length matches Hepburn vowels.
                    sb.append(b);
                }
            }
        }
        return sb.toString();
    }

    private static String joinList(List<String> items, int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to; i++) {
            sb.append(items.get(i));
        }
        return sb.toString();
    }

    private static int onsetLength(String s, int i) {
        final int rem = s.length() - i;
        char c0 = lowerAscii(s.charAt(i));
        if (rem >= 2) {
            char c1 = lowerAscii(s.charAt(i + 1));
            // 2-consonant onsets: sh, ch, ts, ky, gy, ny, hy, by, py, my, ry, jy, dy, ty, sy, zy, dz, kw, gw
            if ((c0 == 's' && c1 == 'h')
                    || (c0 == 'c' && c1 == 'h')
                    || (c0 == 't' && c1 == 's')
                    || (c0 == 'd' && c1 == 'z')
                    || (c1 == 'y' && "kgnhbpmrjdtsz".indexOf(c0) >= 0)
                    || (c1 == 'w' && (c0 == 'k' || c0 == 'g'))) {
                return 2;
            }
        }
        return 1;
    }

    private static int consumeApostrophe(String s, int i) {
        if (i < s.length() && s.charAt(i) == '\'') {
            return i + 1;
        }
        return i;
    }

    private static boolean isMiddleIndex(String s, int idx) {
        for (int k = idx + 1; k < s.length(); k++) {
            if (isRomajiLetter(s.charAt(k))) return true;
        }
        return false;
    }

    private static boolean isRomajiLetter(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || isMacronVowel(c);
    }

    private static boolean isVowelOrMacron(char c) {
        char lc = lowerAscii(c);
        return lc == 'a' || lc == 'e' || lc == 'i' || lc == 'o' || lc == 'u' || isMacronVowel(c);
    }

    private static boolean isMacronVowel(char c) {
        return switch (c) {
            case 'ā', 'Ā', 'ē', 'Ē', 'ī', 'Ī', 'ō', 'Ō', 'ū', 'Ū', 'â', 'ê', 'î', 'ô', 'û' -> true;
            default -> false;
        };
    }

    private static char lowerBaseRomaji(char c) {
        return switch (c) {
            case 'ā', 'Ā', 'â' -> 'a';
            case 'ē', 'Ē', 'ê' -> 'e';
            case 'ī', 'Ī', 'î' -> 'i';
            case 'ō', 'Ō', 'ô' -> 'o';
            case 'ū', 'Ū', 'û' -> 'u';
            default -> lowerAscii(c);
        };
    }

    private static char lowerAscii(char c) {
        return (c >= 'A' && c <= 'Z') ? (char) (c + ('a' - 'A')) : c;
    }
}
