/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4439
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Before;
import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.Word;

public class LocalRomanizerTest {

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
    }

    /** Compares two int[][] token arrays element by element. */
    private static void assertTokens(int[][] expected, int[][] actual) {
        assertEquals("token count", expected.length, actual.length);
        for (int i = 0; i < expected.length; i++) {
            assertArrayEquals("token " + i, expected[i], actual[i]);
        }
    }

    @Test
    public void readingTokensMultipleTokens() {
        assertTokens(new int[][]{{0, 1}, {2, 3}, {4, 5}}, LocalRomanizer.readingTokens("a b c"));
    }

    @Test
    public void readingTokensSingleToken() {
        assertTokens(new int[][]{{0, 3}}, LocalRomanizer.readingTokens("abc"));
    }

    @Test
    public void readingTokensSkipsMarkRuns() {
        // The "..." has no letter or digit, so it is not a spoken token.
        assertTokens(new int[][]{{0, 1}, {6, 7}}, LocalRomanizer.readingTokens("a ... b"));
    }

    @Test
    public void readingTokensNullEmptyWhitespace() {
        assertEquals(0, LocalRomanizer.readingTokens(null).length);
        assertEquals(0, LocalRomanizer.readingTokens("").length);
        assertEquals(0, LocalRomanizer.readingTokens("   ").length);
    }

    @Test
    public void spreadReadingOneSyllablePerCharacter() {
        // Two words of one Han each, reading "ni hao": each word gets one token.
        List<Word> words = List.of(new Word(0, 1000, "你"), new Word(1000, 2000, "好"));
        //noinspection DataFlowIssue
        assertTokens(new int[][]{{0, 1}, {1, 2}}, LocalRomanizer.spreadReading(words, "ni hao"));
    }

    @Test
    public void spreadReadingOnePerWord() {
        // One word of two Han, reading with one token: the whole token goes to the word.
        List<Word> words = List.of(new Word(0, 2000, "你好"));
        //noinspection DataFlowIssue
        assertTokens(new int[][]{{0, 1}}, LocalRomanizer.spreadReading(words, "nihao"));
    }

    @Test
    public void spreadReadingReturnsNullOnMismatch() {
        // Two single-char words (2 syllables) but three tokens: fits neither shape.
        List<Word> words = List.of(new Word(0, 1000, "你"), new Word(1000, 2000, "好"));
        assertNull(LocalRomanizer.spreadReading(words, "a b c"));
    }

    @Test
    public void spreadReadingNullOrEmptyInputs() {
        List<Word> words = List.of(new Word(0, 1000, "你"));
        assertNull(LocalRomanizer.spreadReading(words, null));
        assertNull(LocalRomanizer.spreadReading(new ArrayList<>(), "a b"));
    }

    @Test
    public void allocateReadingSpreadsWithGuides() {
        // The trailing space after "a" in the source is preserved by joinTokens.
        String[] out = LocalRomanizer.allocateReading("a b", 2, List.of("a", "b"));
        assertArrayEquals(new String[]{"a ", "b"}, out);
    }

    @Test
    public void allocateReadingMergesIntoOneSlot() {
        // Two tokens, one slot: both must merge into slot 0.
        String[] out = LocalRomanizer.allocateReading("a b", 1, null);
        assertArrayEquals(new String[]{"a b"}, out);
    }

    @Test
    public void allocateReadingSingleToken() {
        assertArrayEquals(new String[]{"a"}, LocalRomanizer.allocateReading("a", 1, null));
    }

    @Test
    public void allocateReadingNullEmptyAndZeroSlots() {
        assertArrayEquals(new String[]{"", "", ""}, LocalRomanizer.allocateReading(null, 3, null));
        assertArrayEquals(new String[]{"", ""}, LocalRomanizer.allocateReading("", 2, null));
        assertArrayEquals(new String[0], LocalRomanizer.allocateReading("a", 0, null));
    }

    @Test
    public void splitPinyinSeparatesPackedSyllables() {
        assertEquals(List.of("nǐ", "hǎo"), LocalRomanizer.splitPinyin("nǐhǎo"));
        assertEquals(List.of("nǐ", "hǎo", "shì", "jiè"),
                LocalRomanizer.splitPinyin("nǐhǎoshìjiè"));
        assertEquals(List.of("zhong", "guo"), LocalRomanizer.splitPinyin("zhongguo"));
    }

    @Test
    public void splitPinyinKeepsAdjacentVowelsAsSeparateSyllables() {
        // A greedy run of vowels would make "woain" + "i"; the known finals keep "wo ai ni".
        assertEquals(List.of("wo", "ai", "ni"), LocalRomanizer.splitPinyin("woaini"));
        assertEquals(List.of("wǒ", "ài", "nǐ"), LocalRomanizer.splitPinyin("wǒàinǐ"));
    }

    @Test
    public void splitPinyinKeepsOneSyllableWhole() {
        assertEquals(List.of("nǐ"), LocalRomanizer.splitPinyin("nǐ"));
        assertEquals(List.of("xian"), LocalRomanizer.splitPinyin("xian"));
        assertEquals(List.of("er"), LocalRomanizer.splitPinyin("er"));
    }

    @Test
    public void splitPinyinHandlesNumericTones() {
        assertEquals(List.of("ni3", "hao3"), LocalRomanizer.splitPinyin("ni3hao3"));
    }

    @Test
    public void splitPinyinRejectsNonPinyin() {
        // Korean and Japanese romanization do not follow pinyin syllable shape.
        assertEquals(List.of(), LocalRomanizer.splitPinyin("annyeon"));
        assertEquals(List.of(), LocalRomanizer.splitPinyin("kyou"));
        assertEquals(List.of(), LocalRomanizer.splitPinyin("tsunami"));
        assertEquals(List.of(), LocalRomanizer.splitPinyin("hello"));
        assertEquals(List.of(), LocalRomanizer.splitPinyin(""));
        assertEquals(List.of(), LocalRomanizer.splitPinyin(null));
    }

    @Test
    public void expandPinyinReadingSpacesSyllables() {
        assertEquals("nǐ hǎo", LocalRomanizer.expandPinyinReading("nǐhǎo"));
        assertEquals("nǐ hǎo shì jiè", LocalRomanizer.expandPinyinReading("nǐhǎoshìjiè"));
    }

    @Test
    public void expandPinyinReadingLeavesFittingAndNonPinyin() {
        assertEquals("nǐ hǎo", LocalRomanizer.expandPinyinReading("nǐ hǎo"));
        assertEquals("annyeon", LocalRomanizer.expandPinyinReading("annyeon"));
        assertEquals("nǐ hǎo annyeon", LocalRomanizer.expandPinyinReading("nǐhǎo annyeon"));
        assertEquals("", LocalRomanizer.expandPinyinReading(""));
        assertNull(LocalRomanizer.expandPinyinReading(null));
    }

    @Test
    public void readingForWordsSplitsPackedCjkReading() {
        List<Word> words = List.of(new Word(0, 1000, "你"), new Word(1000, 2000, "好"));
        assertEquals("nǐ hǎo", LocalRomanizer.readingForWords(words, "nǐhǎo"));
    }

    @Test
    public void readingForWordsKeepsReadingThatAlreadyFits() {
        List<Word> words = List.of(new Word(0, 1000, "你"), new Word(1000, 2000, "好"));
        assertEquals("nǐ hǎo", LocalRomanizer.readingForWords(words, "nǐ hǎo"));
        List<Word> oneWord = List.of(new Word(0, 2000, "你好"));
        assertEquals("nǐhǎo", LocalRomanizer.readingForWords(oneWord, "nǐhǎo"));
    }

    @Test
    public void readingForWordsFallsBackWhenSplitDoesNotFit() {
        List<Word> words = List.of(new Word(0, 1000, "你"), new Word(1000, 2000, "好"),
                new Word(2000, 3000, "嗎"));
        assertEquals("nǐhǎo", LocalRomanizer.readingForWords(words, "nǐhǎo"));
        // Non-pinyin stays whole, so the caller can fall back.
        List<Word> hangul = List.of(new Word(0, 1000, "안"), new Word(1000, 2000, "녕"));
        assertEquals("annyeon", LocalRomanizer.readingForWords(hangul, "annyeon"));
    }

    @Test
    public void spreadReadingAfterPinyinExpansionFitsPerCharacter() {
        List<Word> words = List.of(new Word(0, 1000, "你"), new Word(1000, 2000, "好"));
        String effective = LocalRomanizer.readingForWords(words, "nǐhǎo");
        assertTokens(new int[][]{{0, 1}, {1, 2}}, LocalRomanizer.spreadReading(words, effective));
    }

    @Test
    public void readingForWordsDoesNotExpandJapaneseKanjiKanaLinesAsPinyin() {
        List<Word> japanese = List.of(
                new Word(0, 500, "悲"),
                new Word(500, 1000, "し"),
                new Word(1000, 1500, "く")
        );
        assertEquals("kanashiku", LocalRomanizer.readingForWords(japanese, "kanashiku"));
    }

    @Test
    public void allocateReadingSplitsPackedCjkWhenOnePerSlot() {
        String[] out = LocalRomanizer.allocateReading("nǐhǎo", 2, List.of("nǐ", "hǎo"), true);
        assertArrayEquals(new String[]{"nǐ ", "hǎo"}, out);
    }

    @Test
    public void allocateReadingDoesNotSplitWhenCountDoesNotFit() {
        // Three slots, two syllables: keep the packed token rather than guess a boundary.
        String[] out = LocalRomanizer.allocateReading("nǐhǎo", 3, null, true);
        assertArrayEquals(new String[]{"nǐhǎo", "", ""}, out);
    }

    @Test
    public void allocateReadingSplitsPackedCjkWithGuidesWhenSlotsOutnumberSyllables() {
        // Three slots, two syllables: the guides place the split, so the reading must
        // start at slot 0 instead of landing later and leaving its guide to fill slot 0.
        String[] out = LocalRomanizer.allocateReading("anjing", 3, List.of("an", "jing", ""), true);
        assertArrayEquals(new String[]{"an ", "jing", ""}, out);
    }

    @Test
    public void allocateReadingWithoutFlagKeepsPackedToken() {
        String[] out = LocalRomanizer.allocateReading("nǐhǎo", 2, null, false);
        assertArrayEquals(new String[]{"nǐhǎo", ""}, out);
    }

    @Test
    public void romanizeKoreanChanges() {
        LocalRomanizer.Result result = LocalRomanizer.romanize(List.of("사랑해"));
        assertNotNull(result);
        assertEquals("salanghae", result.lines.get(0));
        assertEquals("Built-in Romanization", result.dictionary);
    }

    @Test
    public void romanizeJapaneseKanaChanges() {
        LocalRomanizer.Result result = LocalRomanizer.romanize(List.of("こんにちは"));
        assertNotNull(result);
        assertEquals("konnichiha", result.lines.get(0));
        // Kana by rule is not the dictionary's work, so no name is credited.
        assertNull(result.dictionary);
    }

    @Test
    public void romanizeHanUnchangedReturnsNull() {
        // No character table loaded: Han is left alone, so nothing changed.
        assertNull(LocalRomanizer.romanize(List.of("你好")));
    }

    @Test
    public void romanizeLatinOtherReturnsNull() {
        assertNull(LocalRomanizer.romanize(List.of("Hello")));
    }

    @Test
    public void romanizeEmptyOrNull() {
        assertNull(LocalRomanizer.romanize(new ArrayList<>()));
        assertNull(LocalRomanizer.romanize(null));
    }

    @Test
    public void romanizeRimeHanUnchangedReturnsNull() {
        // Rime word table not ready: Han passes through unchanged.
        assertNull(LocalRomanizer.romanizeRime(List.of("你好")));
    }

    @Test
    public void romanizeRimeKoreanChanges() {
        // Rime only changes the Han branch; Korean still reads by rule.
        LocalRomanizer.Result result = LocalRomanizer.romanizeRime(List.of("사랑해"));
        assertNotNull(result);
        assertEquals("salanghae", result.lines.get(0));
        assertEquals("Built-in Romanization", result.dictionary);
    }

    @Test
    public void syllableReadingKorean() {
        assertEquals("ga", LocalRomanizer.syllableReading("가", "가나다"));
        assertEquals("ga", LocalRomanizer.syllableReading("가", null));
    }

    @Test
    public void syllableReadingNullEmptyNonHan() {
        assertNull(LocalRomanizer.syllableReading(null, null));
        assertNull(LocalRomanizer.syllableReading("", null));
        assertNull(LocalRomanizer.syllableReading("A", null));
    }

    @Test
    public void alignWordsMismatchedSizesReturnsNull() {
        List<LyricsLine> lines = List.of(new LyricsLine(0, "你", List.of(new Word(0, 1000, "你"))));
        assertNull(LocalRomanizer.alignWords(lines, new ArrayList<>()));
        assertNull(LocalRomanizer.alignWords(null, null));
    }

    @Test
    public void alignWordsLaysReadingOnWords() {
        // The whole-line reading "ni hao" is spread one syllable per character.
        List<Word> splitWords = List.of(new Word(0, 1000, "你"), new Word(1000, 2000, "好"));
        LyricsLine line = new LyricsLine(0, "你好", splitWords);
        LyricsLine whole = new LyricsLine(0, "ni hao", List.of(new Word(0, 2000, "ni hao")));

        List<LyricsLine> result = LocalRomanizer.alignWords(List.of(line), List.of(whole));
        assertNotNull(result);
        assertEquals(1, result.size());
        List<Word> read = result.get(0).words();
        assertEquals("ni", read.get(0).romaji());
        assertEquals("hao", read.get(1).romaji());
    }

    @Test
    public void alignWordsNothingChangedReturnsNull() {
        // The whole-line reading equals the original, so no word can take a reading.
        List<Word> words = List.of(new Word(0, 1000, "你"));
        LyricsLine line = new LyricsLine(0, "你", words);
        LyricsLine whole = new LyricsLine(0, "你", List.of(new Word(0, 1000, "你")));
        assertNull(LocalRomanizer.alignWords(List.of(line), List.of(whole)));
    }

    @Test
    public void alignWordsOneWordGetsWholeReading() {
        // One word of two Han, reading with two tokens: one-per-character spread.
        List<Word> words = List.of(new Word(0, 2000, "你好"));
        LyricsLine line = new LyricsLine(0, "你好", words);
        LyricsLine whole = new LyricsLine(0, "ni hao", List.of(new Word(0, 2000, "ni hao")));

        List<LyricsLine> result = LocalRomanizer.alignWords(List.of(line), List.of(whole));
        assertNotNull(result);
        assertEquals("ni hao", result.get(0).words().get(0).romaji());
    }

    @Test
    public void normalizeMatchTokenStripsWhitespaceHyphensApostrophesAndLowercases() {
        assertEquals("", LocalRomanizer.normalizeMatchToken(null, 0, 0));
        assertEquals("", LocalRomanizer.normalizeMatchToken(" - ' ", 0, 5));
        assertEquals("konnichiwa", LocalRomanizer.normalizeMatchToken("  Kon'ni-chi wa ", 0, 16));
        assertEquals("nichi", LocalRomanizer.normalizeMatchToken("Kon'ni-chi-wa", 4, 10));
    }

    @Test
    public void allocateReadingMatchesHyphenatedAndApostropheTokensWithGuides() {
        // Multi-syllable Japanese/Korean/Pinyin readings with spaces, hyphens, apostrophes, and empty guide slots.
        String[] jpOut = LocalRomanizer.allocateReading(
                "Kon'ni-chi ha se-kai",
                4,
                List.of("konnichi", "ha", "", "sekai"),
                false);
        assertArrayEquals(new String[]{"Kon'ni-chi ", "ha ", "", "se-kai"}, jpOut);

        String[] koOut = LocalRomanizer.allocateReading(
                "sa rang hae yo",
                3,
                List.of("sarang", "hae", "yo"),
                false);
        assertArrayEquals(new String[]{"sa rang ", "hae ", "yo"}, koOut);
    }

    private static WordReadingTable pinyinTable(String[] words, String[] readings) throws Exception {
        Path file = Files.createTempFile("pinyin-context-test", ".bin");
        file.toFile().deleteOnExit();
        WordReadingTable.Builder builder =
                new WordReadingTable.Builder(file, WordListStore.JIEBA.magic, 1 << 10);
        for (int i = 0; i < words.length; i++) builder.put(words[i], readings[i]);
        builder.finish(0);
        return WordReadingTable.open(file, WordListStore.JIEBA.magic);
    }

    @Test
    public void contextualPinyinReadsPolyphoneCharacterFromSurroundingWord() throws Exception {
        WordReadingTable table = pinyinTable(
                new String[]{"成长", "莘莘学子", "看着", "没入"},
                new String[]{"chéng zhǎng", "shēn shēn xué zǐ", "kàn zhe", "mò rù"});
        assertEquals("zhǎng", LocalRomanizer.contextualPinyinSyllableReading("长", "成长啊", table));
        assertEquals("mò", LocalRomanizer.contextualPinyinSyllableReading("没", "看着我没入大地", table));
        assertEquals("shēn shēn", LocalRomanizer.contextualPinyinSyllableReading("莘莘", "莘莘学子们", table));
        assertEquals("zhe", LocalRomanizer.contextualPinyinSyllableReading("着", "看着我", table));
    }

    @Test
    public void contextualPinyinPrefersTheLongestCoveringWord() throws Exception {
        WordReadingTable table = pinyinTable(
                new String[]{"长", "成长", "没", "没入", "没入大地"},
                new String[]{"cháng", "chéng zhǎng", "méi", "mò rù", "mò rù dà dì"});
        assertEquals("zhǎng", LocalRomanizer.contextualPinyinSyllableReading("长", "成长", table));
        assertEquals("mò", LocalRomanizer.contextualPinyinSyllableReading("没", "没入大地", table));
    }

    @Test
    public void contextualPinyinReturnsNullWhenNoLongerWordCovers() throws Exception {
        WordReadingTable table = pinyinTable(new String[]{"长"}, new String[]{"cháng"});
        // "长" alone: no longer word, so the isolated reading must be used instead.
        assertNull(LocalRomanizer.contextualPinyinSyllableReading("长", "长", table));
        assertNull(LocalRomanizer.contextualPinyinSyllableReading("长", "长啊", table));
    }

    @Test
    public void backgroundHanInJapaneseSongIsNotForcedToJapanese() {
        String background = "為你彈奏";
        LocalRomanizer.Result result = LocalRomanizer.romanize(
                List.of("こんにちは", background), new boolean[]{false, true});
        assertNotNull(result);
        assertEquals(background, result.lines.get(1));
    }

    @Test
    public void contextualReadingSlicesCantoneseCompoundFromRimeTable() throws Exception {
        // The same slicing serves a Rime word table: 行 is hong4 inside 銀行, not haang4 alone.
        WordReadingTable table = pinyinTable(
                new String[]{"銀行"}, new String[]{"ngan4 hong4"});
        assertEquals("hong4",
                LocalRomanizer.contextualPinyinSyllableReading("行", "銀行家", table));
        assertEquals("ngan4",
                LocalRomanizer.contextualPinyinSyllableReading("銀", "銀行家", table));
    }

    @Test
    public void contextualPinyinNullAndNonHanInputs() throws Exception {
        WordReadingTable table = pinyinTable(new String[]{"成长"}, new String[]{"chéng zhǎng"});
        assertNull(LocalRomanizer.contextualPinyinSyllableReading(null, "成长", table));
        assertNull(LocalRomanizer.contextualPinyinSyllableReading("成长", null, table));
        assertNull(LocalRomanizer.contextualPinyinSyllableReading("成长", "成长", null));
        assertNull(LocalRomanizer.contextualPinyinSyllableReading("A", "成长 A", table));
    }
}
