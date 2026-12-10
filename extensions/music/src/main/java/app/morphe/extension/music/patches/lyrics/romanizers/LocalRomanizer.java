/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3750
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.Word;
import app.morphe.extension.music.patches.lyrics.romanizers.ScriptDetector.Script;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Utils;

/**
 * Romanizes lyrics on the device, for the lines no service could romanize.
 *
 * <p>Runs after the provider, the AI endpoint and Google have all come back empty. A line in
 * a script nothing here covers is passed through untouched.
 *
 * <p>A word the dictionary does not have stays in the script it was written in; dropping
 * the line would lose the surrounding words.
 */
public final class LocalRomanizer {
    private static final String PINYIN = "UniDict, pinyin-pro";
    private static final String RULE = "Built-in Romanization";
    private static final String JAPANESE = "SudachiDict";
    private static final String THAI_DICT = "PyThaiNLP words_th + RTGS";
    private static final String THAI_RULE = "Built-in Thai RTGS";
    /** No syllables at all, and a word said with none of them. */
    private static final int[][] NO_TOKENS = new int[0][];
    private static final int[] NO_SYLLABLES = {0, 0};
    /** Words ending in 'er' where 'er' is a word of its own, not the erhua suffix. */
    private static final Set<String> PLAIN_ERHUA = new HashSet<>(Arrays.asList(
            "女儿", "男儿", "婴儿", "幼儿", "孤儿", "少儿", "胎儿", "健儿", "残儿", "弃儿",
            "新生儿", "低能儿", "弱智儿", "托儿", "孕儿"));

    private LocalRomanizer() {
    }

    /** Null when nothing here applies, which tells the caller to leave the lyrics alone. */
    @Nullable
    public static Result romanize(List<String> lines) {
        return romanizeTrack(lines, false, null);
    }

    /** The same reading, with background lines classified on their own in a mixed-language song. */
    @Nullable
    public static Result romanize(List<String> lines, @Nullable boolean[] background) {
        return romanizeTrack(lines, false, background);
    }

    /**
     * Same reading, but the Han characters come from the Rime word table of the chosen
     * language instead of the Mandarin one. This is the Rime Wordlist provider's reading;
     * the local dictionaries still cover the scripts around the Han.
     */
    @Nullable
    public static Result romanizeRime(List<String> lines) {
        return romanizeTrack(lines, true, null);
    }

    /**
     * Reads every {@code [starts[i], ends[i])} slot in {@code line} using a single Kuromoji
     * morphological pass when Japanese Kuromoji is active, returning {@code null} to let the caller
     * fall back per-syllable otherwise.
     */
    @Nullable
    public static String[] syllableReadingsInContext(String line, int[] starts, int[] ends) {
        if (line == null || line.isEmpty() || starts == null || ends == null
                || starts.length != ends.length || starts.length == 0) {
            return null;
        }
        if (ScriptDetector.detect(line) != Script.JAPANESE && !RubyGenerator.isJapaneseDictionaryReady()) {
            return null;
        }
        if (RimeDictionaryStore.isActive()) {
            return null;
        }
        if (RubyGenerator.useKuromojiEngine()) {
            KuromojiTokenizer tokenizer = KuromojiDictStore.tokenizer();
            if (tokenizer != null) {
                return KuromojiRomanizer.syllableReadingsForSlots(line, starts, ends, tokenizer);
            }
        }
        return null;
    }

    /**
     * The reading of one syllable, or null when it is not read here.
     *
     * @param line The line the syllable opens, so a Korean coda reads the way the line reads it.
     */
    @Nullable
    public static String syllableReading(String syllable, @Nullable String line) {
        if (syllable == null || syllable.isEmpty()) return null;
        Script script = ScriptDetector.detect(syllable);
        if (script == Script.HAN && line != null
                && (ScriptDetector.detect(line) == Script.JAPANESE
                || (!RimeDictionaryStore.isActive() && !PinyinDictionaryStore.isReady()
                && RubyGenerator.isJapaneseDictionaryReady()))) {
            script = Script.JAPANESE;
        }
        boolean kuromojiFirst = RubyGenerator.useKuromojiEngine();
        if (script == Script.JAPANESE && kuromojiFirst) {
            KuromojiTokenizer tokenizer = KuromojiDictStore.tokenizer();
            if (tokenizer != null) {
                String kuromojiReading = KuromojiRomanizer.syllableReadingInContext(syllable, line, tokenizer);
                if (kuromojiReading != null && !ScriptDetector.contains(kuromojiReading, Character.UnicodeScript.HAN)) {
                    return kuromojiReading;
                }
            }
        }
        if (script == Script.JAPANESE && line != null && JapaneseDictionaryStore.isReady()) {
            String contextual = contextualSudachiSyllableReading(syllable, line);
            if (contextual != null && !ScriptDetector.contains(contextual, Character.UnicodeScript.HAN)) {
                return contextual;
            }
        }
        if (script == null || script == Script.OTHER) return null;
        final String reading = readAs(syllable, script, RimeDictionaryStore.isActive(), line).text().trim();
        if (!reading.isEmpty() && !reading.equals(syllable) && !ScriptDetector.contains(reading, Character.UnicodeScript.HAN)) {
            return reading;
        }
        if (script == Script.JAPANESE && !kuromojiFirst) {
            KuromojiTokenizer tokenizer = KuromojiDictStore.tokenizer();
            if (tokenizer != null) {
                String kuromojiReading = KuromojiRomanizer.syllableReadingInContext(syllable, line, tokenizer);
                if (kuromojiReading != null && !ScriptDetector.contains(kuromojiReading, Character.UnicodeScript.HAN)) {
                    return kuromojiReading;
                }
            }
        }
        return null;
    }

    @Nullable
    private static Result romanizeTrack(List<String> lines, boolean rime,
                                        @Nullable boolean[] background) {
        if (lines == null || lines.isEmpty()) return null;
        final Script songScript = ScriptDetector.detect(lines);
        if (songScript == Script.OTHER) return null;

        boolean changed = false;
        String dictionary = null;
        List<String> result = new ArrayList<>(lines.size());

        for (int i = 0; i < lines.size(); i++) {
            final String line = lines.get(i);
            Script lineScript = ScriptDetector.detect(line);
            final boolean backgroundLine = background != null
                    && i < background.length && background[i];
            if (!rime && !backgroundLine
                    && songScript == Script.JAPANESE && lineScript == Script.HAN) {
                lineScript = Script.JAPANESE;
            }
            final Read read = readAs(line, lineScript, rime);
            if (read.dictionary() != null) dictionary = read.dictionary();
            if (!read.text().equals(line)) changed = true;
            result.add(read.text());
        }

        return changed ? new Result(result, dictionary) : null;
    }

    /**
     * Adds only the reading, and only to the lines the source split. A line the source did not
     * split keeps the whole-line reading passed in.
     *
     * <p>Han is read by the word table when the language has one, which is the Rime Wordlist reading.
     */
    @Nullable
    public static List<LyricsLine> alignWords(List<LyricsLine> lines,
                                              List<LyricsLine> wholeLine) {
        if (lines == null || wholeLine == null || lines.size() != wholeLine.size()) return null;

        List<String> rawTexts = new ArrayList<>(lines.size());
        for (LyricsLine l : lines) {
            rawTexts.add(l.text() != null ? l.text() : "");
        }
        final Script songScript = ScriptDetector.detect(rawTexts);
        final boolean rime = RimeDictionaryStore.isActive();

        List<LyricsLine> result = new ArrayList<>(lines.size());
        boolean aligned = false;

        for (int i = 0; i < lines.size(); i++) {
            final LyricsLine line = lines.get(i);
            // Kana marks a line Japanese; a pure-kanji sung line inside a Japanese song is Japanese too.
            // Background lines in another language keep their own script; a Chinese BG vocal in a
            // Japanese song must not inherit Japanese readings merely because the song is Japanese.
            Script script = ScriptDetector.detect(line.text());
            if (!rime && !line.isBG()
                    && songScript == Script.JAPANESE && script == Script.HAN) {
                script = Script.JAPANESE;
            }
            List<Word> read = null;
            if (script == Script.JAPANESE && RubyGenerator.useKuromojiEngine()) {
                KuromojiTokenizer tokenizer = KuromojiDictStore.tokenizer();
                if (tokenizer != null) {
                    read = KuromojiRomanizer.alignLineWords(line.text(), line.words(), tokenizer);
                }
                if (read != null && JapaneseDictionaryStore.isReady()) {
                    read = fillMissingJapaneseWordReadings(read, line.text(), true);
                }
            }
            if (read == null && script == Script.JAPANESE && !RubyGenerator.useKuromojiEngine()) {
                read = exactReadings(line.words(), script, rime, line.text());
                if (read != null && KuromojiDictStore.tokenizer() != null) {
                    read = fillMissingJapaneseWordReadings(read, line.text(), false);
                }
            }
            if (read == null) {
                read = exactReadings(line.words(), script, rime, line.text());
            }
            if (read == null) {
                read = splitReading(line, wholeLine.get(i).text());
            }

            if (read == null) {
                result.add(wholeLine.get(i));
                continue;
            }
            attachPunctuation(read);
            result.add(new LyricsLine(line.startTimeMs(), line.endTimeMs(), line.text(), read,
                    line.agentId(), line.isDuet(), line.isBG(), line.songPart()));
            aligned = true;
        }

        return aligned ? result : null;
    }

    private static List<Word> fillMissingJapaneseWordReadings(
            List<Word> words, @Nullable String line, boolean sudachiFallback) {
        if (line == null || line.isEmpty()) {
            return words;
        }
        List<Word> updated = null;
        KuromojiTokenizer fallbackTok = sudachiFallback ? null : KuromojiDictStore.tokenizer();
        for (int i = 0; i < words.size(); i++) {
            Word w = words.get(i);
            String text = w.text() != null ? w.text().trim() : "";
            if (!ScriptDetector.contains(text, Character.UnicodeScript.HAN)) {
                continue;
            }
            String existing = w.romaji() != null ? w.romaji().trim() : "";
            if (!existing.isEmpty() && !ScriptDetector.contains(existing, Character.UnicodeScript.HAN)) {
                continue;
            }
            String fallback = null;
            if (sudachiFallback) {
                fallback = contextualSudachiSyllableReading(text, line);
                if (fallback == null) {
                    String direct = japanese(text);
                    if (!direct.isEmpty() && !ScriptDetector.contains(direct, Character.UnicodeScript.HAN)) {
                        fallback = direct;
                    }
                }
            } else if (fallbackTok != null) {
                fallback = KuromojiRomanizer.syllableReadingInContext(text, line, fallbackTok);
            }
            if (fallback != null && !fallback.trim().isEmpty()) {
                if (updated == null) updated = new ArrayList<>(words);
                String outRom = w.endsWithSpace() ? (fallback.trim() + " ") : fallback.trim();
                updated.set(i, new Word(w.startMs(), w.endMs(), w.text(), outRom, w.endsWithSpace(), w.ruby()));
            }
        }
        return updated != null ? updated : words;
    }

    /**
     * Null when not one word could be read, leaving the line to {@link #splitReading}.
     *
     * @param line The line the words sit in, or null when only the words are known.
     */
    @Nullable
    private static List<Word> exactReadings(List<Word> words, @Nullable Script script,
                                            boolean rime, @Nullable String line) {
        if (words.isEmpty() || script == null) return null;
        final List<Word> read = new ArrayList<>(words.size());
        boolean any = false;
        int lineCursor = 0;

        for (Word word : words) {
            String rawWord = word.text() != null ? word.text() : "";
            String trimmed = rawWord.trim();
            int found = (line != null && !trimmed.isEmpty()) ? line.indexOf(trimmed, lineCursor) : -1;
            if (found >= 0) {
                lineCursor = found + trimmed.length();
            }

            if (script == Script.KOREAN) {
                if (!ScriptDetector.contains(trimmed, Character.UnicodeScript.HANGUL)) {
                    read.add(word);
                    continue;
                }
                String reading = (found >= 0 && line != null)
                        ? HangulRomanizer.romanizeAt(line, found, found + trimmed.length())
                        : HangulRomanizer.romanize(trimmed, line);
                if (reading.equals(trimmed) || reading.isEmpty()) {
                    read.add(word);
                    continue;
                }
                read.add(new Word(word.startMs(), word.endMs(), word.text(),
                        word.endsWithSpace() ? reading + " " : reading,
                        word.endsWithSpace(), word.ruby()));
                any = true;
                continue;
            }

            String reading = null;
            if (script == Script.JAPANESE && line != null && JapaneseDictionaryStore.isReady()) {
                reading = contextualSudachiSyllableReading(word.text(), line);
            }
            if (reading == null) {
                reading = readAs(word.text(), script, rime, line).text();
            }
            if (reading.equals(word.text())) {
                read.add(word);
                continue;
            }
            read.add(new Word(word.startMs(), word.endMs(), word.text(), reading,
                    word.endsWithSpace(), word.ruby()));
            any = true;
        }

        return any ? read : null;
    }

    /**
     * A whole reading laid onto the words the source split the line into. Only two shapes
     * place without guessing: one syllable per spoken character, or one per word. Anything
     * else keeps the whole line; a reading on the wrong word is worse than none.
     */
    @Nullable
    private static List<Word> splitReading(LyricsLine line, @Nullable String wholeLine) {
        final List<Word> words = line.words();
        if (wholeLine == null || words.isEmpty()) return null;
        final String original = line.text();
        final String reading = wholeLine.trim();
        if (reading.isEmpty() || original == null || reading.equalsIgnoreCase(original.trim())) {
            return null;
        }

        // A packed CJK reading is split into syllables when that makes it fit the words.
        final String effective = readingForWords(words, wholeLine);
        final int[][] tokens = readingTokens(effective);
        final int[][] spread = spreadReading(words, effective);
        if (tokens.length == 0 || spread == null) return null;

        final List<Word> read = new ArrayList<>(words.size());
        for (int i = 0; i < words.size(); i++) {
            final Word word = words.get(i);
            final int[] range = spread[i];
            if (range[1] <= range[0]) {
                read.add(word);
                continue;
            }
            final StringBuilder syllables = new StringBuilder();
            for (int at = range[0]; at < range[1]; at++) {
                if (Utils.isNotEmpty(syllables)) syllables.append(' ');
                syllables.append(effective, tokens[at][0], tokens[at][1]);
            }
            read.add(new Word(word.startMs(), word.endMs(), word.text(), syllables.toString(),
                    word.endsWithSpace(), word.ruby()));
        }
        return read;
    }

    /**
     * Where each syllable of a whole reading starts and ends, as {@code [start, end)}. A run of marks
     * carries no syllable of its own and is left out.
     */
    public static int[][] readingTokens(@Nullable String reading) {
        if (reading == null) {
            return NO_TOKENS;
        }
        final List<int[]> tokens = new ArrayList<>();
        int at = 0;
        while (at < reading.length()) {
            while (at < reading.length() && Character.isWhitespace(reading.charAt(at))) at++;
            final int start = at;
            while (at < reading.length() && !Character.isWhitespace(reading.charAt(at))) at++;
            if (at > start && speaks(reading.substring(start, at))) {
                tokens.add(new int[]{start, at});
            }
        }
        return tokens.isEmpty() ? NO_TOKENS : tokens.toArray(new int[0][]);
    }

    private static final String PINYIN_INITIALS = "bpmfdtnlgkhjqxrzcsyw";
    private static final Set<String> PINYIN_FINALS = new HashSet<>(Arrays.asList(
            "a", "o", "e", "i", "u", "ü",
            "ai", "ei", "ao", "ou", "an", "en", "ang", "eng", "er",
            "ia", "ie", "iao", "iu", "ian", "in", "iang", "ing", "iong",
            "ua", "uo", "uai", "ui", "uan", "un", "uang", "ueng", "ong",
            "ue", "üe", "üan", "ün"));
    private static final int MAX_PINYIN_SYLLABLE = 7;

    private static boolean isPinyinInitial(char c) {
        return PINYIN_INITIALS.indexOf(Character.toLowerCase(c)) >= 0;
    }

    private static boolean isTwoCharPinyinInitial(String token, int at) {
        if (at + 1 >= token.length()) return false;
        final char a = Character.toLowerCase(token.charAt(at));
        final char b = Character.toLowerCase(token.charAt(at + 1));
        return (a == 'z' && b == 'h') || (a == 'c' && b == 'h') || (a == 's' && b == 'h');
    }

    /** So finals compare without tones. */
    private static char basePinyinChar(char c) {
        return switch (c) {
            case 'ā', 'á', 'ǎ', 'à' -> 'a';
            case 'ē', 'é', 'ě', 'è' -> 'e';
            case 'ī', 'í', 'ǐ', 'ì' -> 'i';
            case 'ō', 'ó', 'ǒ', 'ò' -> 'o';
            case 'ū', 'ú', 'ǔ', 'ù' -> 'u';
            case 'ǖ', 'ǘ', 'ǚ', 'ǜ' -> 'ü';
            default -> Character.toLowerCase(c);
        };
    }

    private static boolean isValidPinyinSyllable(String token, int start, int end) {
        int at = start;
        int finalEnd = end;
        if (finalEnd > at && Character.isDigit(token.charAt(finalEnd - 1))) finalEnd--;
        if (finalEnd <= at) return false;
        if (isTwoCharPinyinInitial(token, at)) {
            at += 2;
        } else if (isPinyinInitial(token.charAt(at))) {
            at++;
        }
        if (at >= finalEnd) return false;
        final StringBuilder finalPart = new StringBuilder(finalEnd - at);
        for (int i = at; i < finalEnd; i++) {
            finalPart.append(basePinyinChar(token.charAt(i)));
        }
        return PINYIN_FINALS.contains(finalPart.toString());
    }

    static List<String> splitPinyin(String token) {
        if (token == null || token.isEmpty()) return Collections.emptyList();
        final int length = token.length();
        final List<List<String>> dp = new ArrayList<>(length + 1);
        for (int i = 0; i <= length; i++) dp.add(null);
        dp.set(length, new ArrayList<>());
        for (int i = length - 1; i >= 0; i--) {
            List<String> best = null;
            final int maxEnd = Math.min(length, i + MAX_PINYIN_SYLLABLE);
            for (int end = maxEnd; end > i; end--) {
                if (!isValidPinyinSyllable(token, i, end)) continue;
                final List<String> rest = dp.get(end);
                if (rest == null) continue;
                if (best == null || rest.size() + 1 < best.size()) {
                    final List<String> candidate = new ArrayList<>(rest.size() + 1);
                    candidate.add(token.substring(i, end));
                    candidate.addAll(rest);
                    best = candidate;
                }
            }
            dp.set(i, best);
        }
        final List<String> split = dp.get(0);
        return split != null ? split : Collections.emptyList();
    }

    @Nullable
    public static String expandPinyinReading(@Nullable String reading) {
        if (reading == null || reading.isEmpty()) return reading;
        final StringBuilder out = new StringBuilder(reading.length() + 8);
        int at = 0;
        while (at < reading.length()) {
            final int spaceStart = at;
            while (at < reading.length() && Character.isWhitespace(reading.charAt(at))) at++;
            out.append(reading, spaceStart, at);
            if (at >= reading.length()) break;
            final int tokenStart = at;
            while (at < reading.length() && !Character.isWhitespace(reading.charAt(at))) at++;
            final String token = reading.substring(tokenStart, at);
            final List<String> syllables = splitPinyin(token);
            if (syllables.size() > 1) {
                for (int i = 0; i < syllables.size(); i++) {
                    if (i > 0) out.append(' ');
                    out.append(syllables.get(i));
                }
            } else {
                out.append(token);
            }
        }
        return out.toString();
    }

    public static boolean hasCjkWord(List<Word> words) {
        for (Word word : words) {
            final String text = word.text();
            if (ScriptDetector.containsCjk(text)) return true;
        }
        return false;
    }

    public static boolean hasCjkWord(String[] words) {
        if (words == null) return false;
        for (String word : words) {
            if (ScriptDetector.containsCjk(word)) return true;
        }
        return false;
    }

    private static boolean hasKanaOrHangul(List<Word> words) {
        for (Word word : words) {
            final String text = word.text();
            if (ScriptDetector.containsKana(text)
                    || ScriptDetector.contains(text, Character.UnicodeScript.HANGUL)) {
                return true;
            }
        }
        return false;
    }

    /** A packed CJK reading is split apart when that makes it fit the words exactly. */
    public static String readingForWords(List<Word> words, @Nullable String reading) {
        if (reading == null || reading.trim().isEmpty() || words.isEmpty()) {
            return reading;
        }
        final int[][] tokens = readingTokens(reading);
        if (tokens.length == 0) return reading;
        int syllables = 0;
        int carried = 0;
        for (Word word : words) {
            final String text = word.text() != null ? word.text() : "";
            final int count = units(text);
            if (count > 0) carried++;
            syllables += count;
        }
        if (tokens.length == syllables || tokens.length == carried) return reading;
        // Mandarin pinyin expansion applies only to Han-only lines, never Japanese or Korean.
        if (!hasCjkWord(words) || hasKanaOrHangul(words)) return reading;
        final String expanded = expandPinyinReading(reading);
        final int[][] expandedTokens = readingTokens(expanded);
        if (expandedTokens.length == syllables || expandedTokens.length == carried) {
            return expanded;
        }
        return reading;
    }

    @Nullable
    public static int[][] spreadReading(List<Word> words, @Nullable String reading) {
        final int[][] tokens = readingTokens(reading);
        if (tokens.length == 0 || words.isEmpty()) return null;

        final int[] spoken = new int[words.size()];
        int syllables = 0;
        int carried = 0;
        for (int i = 0; i < words.size(); i++) {
            spoken[i] = units(words.get(i).text());
            if (spoken[i] > 0) carried++;
            syllables += spoken[i];
        }

        final int length = tokens.length;
        if (length != syllables && length != carried) return null;

        final int[][] spread = new int[words.size()][];
        int token = 0;
        int placed = 0;
        for (int i = 0; i < words.size(); i++) {
            spread[i] = NO_SYLLABLES;
            if (spoken[i] <= 0) continue;
            placed += spoken[i];
            final int end = length == syllables ? placed : token + 1;
            spread[i] = new int[]{token, end};
            token = end;
        }
        return spread;
    }

    /**
     * Short readings spread (emptySlotCost > merge penalty) rather than pile up.
     */
    public static String[] allocateReading(String reading, int slots,
                                           @Nullable List<String> guides) {
        return allocateReading(reading, slots, guides, false);
    }

    /** A packed CJK reading may be split to fill one syllable per slot. */
    public static String[] allocateReading(String reading, int slots,
                                           @Nullable List<String> guides, boolean splitCjk) {
        String[] out = new String[Math.max(0, slots)];
        Arrays.fill(out, "");
        if (out.length == 0 || reading == null) {
            return out;
        }
        int[][] tokens = readingTokens(reading);
        if (tokens.length == 0) {
            return out;
        }
        if (splitCjk && tokens.length < out.length) {
            final String expanded = expandPinyinReading(reading);
            final int[][] expandedTokens = readingTokens(expanded);
            // With spare slots, split only when the guides place each syllable; otherwise the boundary is a guess.
            final boolean exactFit = expandedTokens.length == out.length;
            final boolean guidedSpread = expandedTokens.length > tokens.length
                    && expandedTokens.length < out.length && hasAnyGuide(guides);
            if (exactFit || guidedSpread) {
                reading = expanded;
                tokens = expandedTokens;
            }
        }
        final int T = tokens.length;
        final int M = out.length;

        final String[] normTokens = new String[T];
        for (int t = 0; t < T; t++) {
            normTokens[t] = normalizeMatchToken(reading, tokens[t][0], tokens[t][1]);
        }
        final String[] normGuides = new String[M];
        final boolean[] emptyGuides = new boolean[M];
        for (int i = 0; i < M; i++) {
            final String guide = guides != null && i < guides.size() ? guides.get(i) : null;
            if (guide == null || guide.trim().isEmpty()) {
                emptyGuides[i] = true;
                normGuides[i] = "";
            } else {
                emptyGuides[i] = false;
                normGuides[i] = normalizeMatchToken(guide, 0, guide.length());
            }
        }
        final StringBuilder matchBuf = new StringBuilder(32);
        final int[][] levScratch = new int[2][64];

        // An empty slot costs more than doubling up tokens, so a short reading spreads before it
        // piles up: "bān-sū jû-ì" over four syllables keeps both words rather than joining them.
        final double emptySlotCost = 4.0;
        double[][] dp = new double[M + 1][T + 1];
        int[][] path = new int[M + 1][T + 1];
        for (int i = 0; i <= M; i++) {
            Arrays.fill(dp[i], Double.MAX_VALUE);
            Arrays.fill(path[i], -1);
        }
        dp[0][0] = 0.0;
        for (int i = 1; i <= M; i++) {
            final boolean emptyGuide = emptyGuides[i - 1];
            final String normGuide = normGuides[i - 1];
            final double emptyCost = emptyGuide ? 0.0 : tokenMatchCostNormalized("", normGuide, levScratch);
            for (int t = 0; t <= T; t++) {
                if (dp[i - 1][t] < Double.MAX_VALUE * 0.5) {
                    final double cost = dp[i - 1][t] + emptySlotCost + emptyCost;
                    if (cost < dp[i][t]) {
                        dp[i][t] = cost;
                        path[i][t] = t;
                    }
                }
                for (int k = 0; k < t; k++) {
                    if (dp[i - 1][k] >= Double.MAX_VALUE * 0.5) {
                        continue;
                    }
                    final double matchCost;
                    if (emptyGuide) {
                        matchCost = 0.0;
                    } else if (t - k == 1) {
                        matchCost = tokenMatchCostNormalized(normTokens[k], normGuide, levScratch);
                    } else {
                        matchBuf.setLength(0);
                        for (int idx = k; idx < t; idx++) {
                            matchBuf.append(normTokens[idx]);
                        }
                        matchCost = tokenMatchCostNormalized(matchBuf, normGuide, levScratch);
                    }
                    double cost = dp[i - 1][k] + matchCost + (t - k - 1) * 0.5;
                    if (cost < dp[i][t]) {
                        dp[i][t] = cost;
                        path[i][t] = k;
                    }
                }
            }
        }

        int end = T;
        if (dp[M][T] >= Double.MAX_VALUE * 0.5) {
            double best = Double.MAX_VALUE;
            for (int t = T; t >= 0; t--) {
                if (dp[M][t] < best) {
                    best = dp[M][t];
                    end = t;
                }
            }
        }
        for (int i = M; i > 0; i--) {
            final int k = path[i][end];
            if (k < 0) {
                break;
            }
            out[i - 1] = joinTokens(reading, tokens, k, end);
            end = k;
        }
        if (end > 0) {
            out[0] = joinTokens(reading, tokens, 0, end) + out[0];
        }
        return out;
    }

    private static String joinTokens(String reading, int[][] tokens, int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int t = from; t < to; t++) {
            if (Utils.isNotEmpty(sb)) {
                sb.append(' ');
            }
            sb.append(reading, tokens[t][0], tokens[t][1]);
        }
        // Preserve a trailing space that followed the last token in the source, so the
        // romanization does not collapse into an unreadable compact string.
        if (to > from && to <= tokens.length) {
            int lastEnd = tokens[to - 1][1];
            if (lastEnd < reading.length() && Character.isWhitespace(reading.charAt(lastEnd))) {
                sb.append(' ');
            }
        }
        return sb.toString();
    }

    private static boolean hasAnyGuide(@Nullable List<String> guides) {
        if (guides == null) return false;
        for (String guide : guides) {
            if (guide != null && !guide.trim().isEmpty()) return true;
        }
        return false;
    }

    /** {@return the text lowercased without spaces, hyphens and apostrophes, for matching} */
    static String normalizeMatchToken(@Nullable String text, int start, int end) {
        if (text == null || start >= end) {
            return "";
        }
        StringBuilder sb = new StringBuilder(end - start);
        for (int i = start; i < end; i++) {
            final char c = text.charAt(i);
            if (c != '-' && c != '\'' && !Character.isWhitespace(c)) {
                sb.append(Character.toLowerCase(c));
            }
        }
        return sb.toString();
    }

    private static double tokenMatchCostNormalized(
            CharSequence a, String b, int[][] buffers) {
        final int la = a.length();
        final int lb = b.length();
        final int dist;
        if (la == 0) {
            dist = lb;
        } else if (lb == 0) {
            dist = la;
        } else {
            dist = levenshtein(a, b, buffers);
        }
        return dist + Math.abs(la - lb) * 0.3;
    }

    private static int levenshtein(CharSequence s1, CharSequence s2, int[][] buffers) {
        final int m = s1.length();
        final int n = s2.length();
        if (buffers[0].length <= n) {
            buffers[0] = new int[n + 1];
            buffers[1] = new int[n + 1];
        }
        int[] prev = buffers[0];
        int[] curr = buffers[1];
        for (int j = 0; j <= n; j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= m; i++) {
            final char c1 = s1.charAt(i - 1);
            curr[0] = i;
            for (int j = 1; j <= n; j++) {
                final int cost = (c1 == s2.charAt(j - 1)) ? 0 : 1;
                curr[j] = Math.min(Math.min(curr[j - 1] + 1, prev[j] + 1),
                        prev[j - 1] + cost);
            }
            int[] swap = prev;
            prev = curr;
            curr = swap;
        }
        return prev[n];
    }

    /**
     * How much of a whole reading one word is said with. Han, Hangul and kana are a syllable
     * per character; any other writing counts as one word, since splitting letters apart would
     * cut a word into pieces.
     */
    private static int units(String word) {
        int characters = 0;
        int letters = 0;
        for (int i = 0; i < word.length(); i++) {
            final char c = word.charAt(i);
            if (Character.isLetterOrDigit(c)) letters++;
            if (isOnePerSyllable(c)) characters++;
        }
        if (characters == 0) return letters > 0 ? 1 : 0;
        // The erhua suffix rides on the syllable before it, so such a word is said one fewer
        // than written, unless 'er' is a word of its own: anything else beside it keeps its
        // syllable, or the 'er' has none.
        if (characters > 1 && letters > 0 && word.endsWith("儿") && !PLAIN_ERHUA.contains(word)) {
            characters--;
        }
        return characters;
    }

    private static boolean isOnePerSyllable(char c) {
        return ScriptDetector.isHan(c) || ScriptDetector.isKana(c)
                || ScriptDetector.isHangul(c);
    }

    /** A word of nothing but punctuation has no reading of its own, so it rides on the one before. */
    private static void attachPunctuation(List<Word> read) {
        for (int i = 0; i < read.size(); i++) {
            if (read.get(i).romaji() != null) continue;
            final String text = read.get(i).text().trim();
            if (text.isEmpty() || speaks(text)) continue;
            for (int at = i - 1; at >= 0; at--) {
                final Word previous = read.get(at);
                // One that already gave its marks away has nothing left to carry more.
                if (previous.romaji() == null || previous.romaji().isEmpty()) continue;
                if (!previous.romaji().endsWith(text)) {
                    read.set(at, new Word(previous.startMs(), previous.endMs(), previous.text(),
                            previous.romaji() + text, previous.endsWithSpace(), previous.ruby()));
                }
                read.set(i, new Word(read.get(i).startMs(), read.get(i).endMs(),
                        read.get(i).text(), "", read.get(i).endsWithSpace(), read.get(i).ruby()));
                break;
            }
        }
    }

    /** Whether the text is said at all, as against being only the surrounding marks. */
    private static boolean speaks(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (Character.isLetterOrDigit(text.charAt(i))) return true;
        }
        return false;
    }

    private static Read readAs(String text, Script script, boolean rime) {
        return readAs(text, script, rime, null);
    }

    /** @param line The line the text came from, or null when it is read on its own. */
    private static Read readAs(String text, Script script, boolean rime, @Nullable String line) {
        return switch (script) {
            case HAN -> {
                if (rime) {
                    yield RimeDictionaryStore.isReady()
                            ? new Read(RimeRomanizer.romanize(text),
                            "UniDict, " + RimeDictionaryStore.dictionaryName())
                            : new Read(text, null);
                }
                if (!PinyinDictionaryStore.isReady()) yield new Read(text, null);
                // Read polyphones from the covering compound, whose reading can differ from the
                // reading of the character on its own.
                final String contextual = line == null
                        ? null : contextualPinyinSyllableReading(text, line);
                yield new Read(contextual != null ? contextual : PinyinRomanizer.romanize(text),
                        JiebaSegmentStore.isReady() ? PINYIN + ", jieba" : PINYIN);
            }
            case JAPANESE -> {
                if (RubyGenerator.useKuromojiEngine()) {
                    KuromojiTokenizer tokenizer = KuromojiDictStore.tokenizer();
                    if (tokenizer != null) {
                        String kuromojiOut = KuromojiRomanizer.romanizeLine(text, tokenizer);
                        if (!ScriptDetector.contains(kuromojiOut, Character.UnicodeScript.HAN)) {
                            yield new Read(kuromojiOut, KuromojiRomanizer.DICTIONARY_NAME);
                        }
                        if (JapaneseDictionaryStore.isReady()) {
                            String sudachiOut = japanese(text);
                            if (!sudachiOut.isEmpty() && !ScriptDetector.contains(sudachiOut, Character.UnicodeScript.HAN)) {
                                yield new Read(sudachiOut, JAPANESE);
                            }
                        }
                        yield new Read(kuromojiOut, KuromojiRomanizer.DICTIONARY_NAME);
                    }
                }
                if (JapaneseDictionaryStore.isReady()) {
                    String sudachiOut = japanese(text);
                    if (ScriptDetector.contains(sudachiOut, Character.UnicodeScript.HAN)) {
                        KuromojiTokenizer fallbackTok = KuromojiDictStore.tokenizer();
                        if (fallbackTok != null) {
                            String kuromojiOut = KuromojiRomanizer.romanizeLine(text, fallbackTok);
                            if (!ScriptDetector.contains(kuromojiOut, Character.UnicodeScript.HAN)) {
                                yield new Read(kuromojiOut, KuromojiRomanizer.DICTIONARY_NAME);
                            }
                        }
                    }
                    yield new Read(sudachiOut, JAPANESE);
                }
                // Kana read by rule are not the dictionary's work, so nothing is credited.
                yield new Read(japanese(text), null);
            }
            case KOREAN -> new Read(HangulRomanizer.romanize(text,
                    line != null ? line : text), RULE);
            case GREEK -> new Read(transliterate(text, "greek"), RULE);
            case CYRILLIC -> new Read(transliterate(text, cyrillicScript()), RULE);
            case GEORGIAN -> new Read(transliterate(text, "georgian"), RULE);
            case ARMENIAN -> new Read(transliterate(text, "armenian"), RULE);
            case HEBREW -> new Read(transliterate(text, "hebrew"), RULE);
            case ARABIC -> new Read(transliterate(text, "arabic"), RULE);
            case ETHIOPIC -> new Read(transliterate(text, "amharic"), RULE);
            case SYRIAC -> new Read(transliterate(text, "syriac"), RULE);
            case INDIC -> new Read(transliterate(text, indicScript(text)), RULE);
            case THAI -> {
                // Local dictionary segmentation + RTGS, emitted per syllable so one short
                // reading lands on each syllable display slot (no horizontal overlap).
                final String reading = ThaiRomanizer.romanize(text);
                yield new Read(reading.isEmpty() ? text : reading,
                        ThaiDictionaryStore.isReady() ? THAI_DICT : THAI_RULE);
            }
            default -> new Read(text, null);
        };
    }

    /**
     * The transliteration of a script read by rule, or the text itself while the CLDR rules
     * it needs are still being fetched.
     */
    private static String transliterate(String text, String script) {
        // Prefer the full contextual + `::`-chained CLDR engine; fall back to literal + passthrough.
        String rich = CldrTransforms.transliterate(script, text);
        if (rich != null) return rich;
        AlphabetRomanizer reader = CldrTransforms.reader(script);
        return reader != null ? reader.romanize(text) : text;
    }

    /** The CLDR script key for the Indic script a line is written in. */
    private static String indicScript(String text) {
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            String key = switch (Character.UnicodeScript.of(cp)) {
                case DEVANAGARI -> "devanagari";
                case BENGALI -> "bengali";
                case GUJARATI -> "gujarati";
                case GURMUKHI -> "gurmukhi";
                case KANNADA -> "kannada";
                case MALAYALAM -> "malayalam";
                case ORIYA -> "oriya";
                case TAMIL -> "tamil";
                case TELUGU -> "telugu";
                default -> null;
            };
            if (key != null) return key;
            i += Character.charCount(cp);
        }
        return "devanagari";
    }

    /**
     * The Cyrillic table that reads the language the user asked for: the BGN tables are per
     * language, and the general table reads whatever remains.
     */
    private static String cyrillicScript() {
        final String language = Settings.LYRICS_ROMANIZE_LANGUAGE.get();
        final String subtag = language.toLowerCase(Locale.ROOT).split("-", 2)[0];
        return switch (subtag) {
            case "ru" -> "russian";
            case "uk" -> "ukrainian";
            case "be" -> "belarusian";
            case "bg" -> "bulgarian";
            case "mk" -> "macedonian";
            case "sr" -> "serbian";
            default -> "cyrillic";
        };
    }

    /** Kana by rule, everything else out of the dictionary. */
    private static String japanese(String line) {
        WordReadingTable table = JapaneseDictionaryStore.table();
        StringBuilder out = new StringBuilder(line.length() * 2);
        int i = 0;

        while (i < line.length()) {
            char c = line.charAt(i);
            if (ScriptDetector.isKana(c)) {
                int end = i;
                while (end < line.length() && ScriptDetector.isKana(line.charAt(end))) end++;
                kana(line, i, end, table, out);
                i = end;
                continue;
            }
            if (ScriptDetector.isHan(c)) {
                // The longest entry that fits: a shorter one inside a longer word reads it wrong.
                int limit = Math.min(WordReadingTable.MAX_WORD_LENGTH, line.length() - i);
                String reading = null;
                int length = 0;
                for (int candidate = limit; candidate >= 1; candidate--) {
                    String found = table != null ? table.reading(line.substring(i, i + candidate)) : null;
                    if (found != null && !found.isEmpty()) {
                        reading = found;
                        length = candidate;
                        break;
                    }
                }
                if (reading == null) {
                    out.append(c);
                    i++;
                    continue;
                }
                Romanizations.appendWord(out, KanaRomanizer.romanize(reading));
                i += length;
                continue;
            }
            // Anything else, such as a word in Latin letters, kept whole rather than per letter.
            int end = i;
            while (end < line.length() && !ScriptDetector.isKana(line.charAt(end))
                    && !ScriptDetector.isHan(line.charAt(end))) {
                end++;
            }
            Romanizations.appendWord(out, line.substring(i, end).trim());
            i = end;
        }
        return out.toString().trim();
    }

    /**
     * A run of kana, cut into words: the rule reads either way, but without word breaks a
     * line reads as {@code chottomatte} where Google gives {@code Chotto matte}.
     */
    private static void kana(String line, int from, int to, WordReadingTable table,
                             StringBuilder out) {
        int at = from;
        while (at < to) {
            int length = to - at;
            if (table != null) {
                int limit = Math.min(WordReadingTable.MAX_WORD_LENGTH, to - at);
                for (int candidate = limit; candidate >= 1; candidate--) {
                    if (table.reading(line.substring(at, at + candidate)) != null) {
                        length = candidate;
                        break;
                    }
                }
            }
            Romanizations.appendWord(out, KanaRomanizer.romanize(line.substring(at, at + length)));
            at += length;
        }
    }

    /**
     * When SudachiDict is active and {@code syllable} sits inside a multi-character compound in
     * {@code line} (such as {@code 遠} or {@code 回} inside {@code 遠回り}), slices the compound's
     * dictionary reading instead of looking up the isolated kanji's wrong Onyomi/Kunyomi.
     */
    @Nullable
    private static String contextualSudachiSyllableReading(String syllable, String line) {
        String cleanSyl = syllable.trim();
        if (cleanSyl.isEmpty() || !ScriptDetector.contains(cleanSyl, Character.UnicodeScript.HAN)) {
            return null;
        }
        int pos = line.indexOf(cleanSyl);
        if (pos < 0) {
            return null;
        }
        try (WordReadingTable table = JapaneseDictionaryStore.table()) {
            if (table == null) {
                return null;
            }
            int sylEnd = pos + cleanSyl.length();
            int minStart = Math.max(0, pos - WordReadingTable.MAX_WORD_LENGTH + 1);
            for (int start = minStart; start <= pos; start++) {
                if (!ScriptDetector.isHan(line.charAt(start)) && !ScriptDetector.isKana(line.charAt(start))) {
                    continue;
                }
                int maxEnd = Math.min(line.length(), start + WordReadingTable.MAX_WORD_LENGTH);
                for (int end = maxEnd; end >= sylEnd; end--) {
                    if (end - start <= cleanSyl.length()) {
                        continue;
                    }
                    String compound = line.substring(start, end);
                    String reading = table.reading(compound);
                    if (reading != null && !reading.isEmpty()) {
                        String[] hira = KuromojiRomanizer.splitTokenReadingToHiragana(
                                compound, KanaRomanizer.toHiragana(reading));
                        String[] rom = KuromojiRomanizer.convertCharHiraganaToRomaji(hira);
                        StringBuilder sb = new StringBuilder();
                        for (int k = pos - start; k < sylEnd - start && k < rom.length; k++) {
                            if (rom[k] != null) sb.append(rom[k]);
                        }
                        String sliced = sb.toString().trim();
                        if (!sliced.isEmpty()) {
                            return sliced;
                        }
                    }
                }
            }
        }
        return null;
    }

    /**
     /**
      * Reads a polyphone from the word table's reading of the compound in {@code line}, sliced
      * down to {@code word} (Chinese counterpart of {@link #contextualSudachiSyllableReading}).
      */
    @Nullable
    static String contextualPinyinSyllableReading(String word, String line) {
        try (WordReadingTable table = PinyinDictionaryStore.word()) {
            return contextualPinyinSyllableReading(word, line, table);
        }
    }

    /** Same lookup with an injected table, kept for tests without a downloaded dictionary. */
    @Nullable
    static String contextualPinyinSyllableReading(String word, String line,
                                                  @Nullable WordReadingTable table) {
        if (word == null || line == null || table == null || RimeDictionaryStore.isActive()) {
            return null;
        }
        final String clean = word.trim();
        if (clean.isEmpty() || !ScriptDetector.contains(clean, Character.UnicodeScript.HAN)) {
            return null;
        }
        final int pos = line.indexOf(clean);
        if (pos < 0) return null;
        final int wordEnd = pos + clean.length();
        final int minStart = Math.max(0, pos - WordReadingTable.MAX_WORD_LENGTH + 1);
        for (int start = minStart; start <= pos; start++) {
            if (!ScriptDetector.isHan(line.charAt(start))) continue;
            final int maxEnd = Math.min(line.length(), start + WordReadingTable.MAX_WORD_LENGTH);
            for (int end = maxEnd; end >= wordEnd; end--) {
                // A compound no longer than the word itself gives it no extra context.
                if (end - start <= clean.length()) continue;
                final String compound = line.substring(start, end);
                final String reading = table.reading(compound);
                if (reading == null) continue;
                final String[] syllables = reading.trim().split("\\s+");
                // One syllable per character is the only safe alignment; erhua is left to the word table.
                if (syllables.length != end - start) continue;
                final StringBuilder slice = new StringBuilder();
                for (int k = pos - start; k < wordEnd - start && k < syllables.length; k++) {
                    if (slice.length() > 0) slice.append(' ');
                    slice.append(syllables[k]);
                }
                if (slice.length() > 0) return slice.toString();
            }
        }
        return null;
    }

    public static final class Result {
        /** One line per input line. */
        public final List<String> lines;

        /** The name shown under the source. */
        @Nullable
        public final String dictionary;

        Result(List<String> lines, @Nullable String dictionary) {
            this.lines = lines;
            this.dictionary = dictionary;
        }
    }

    private record Read(String text, @Nullable String dictionary) {
    }
}
