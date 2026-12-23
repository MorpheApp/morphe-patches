/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.BeforeClass;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.patches.lyrics.romanizers.ReadingSlotAligner.AlignedChunk;

public class ReadingSlotAlignerTest {

    @BeforeClass
    public static void setUp() {
        LyricsTestEnv.bootstrap();
    }

    private static boolean[] latinWords(String[] words) {
        boolean[] latin = new boolean[words.length];
        for (int i = 0; i < words.length; i++) {
            latin[i] = words[i].matches("[A-Za-z]+");
        }
        return latin;
    }

    /**
     * @return The chunks, with an underscore where a space follows the chunk.
     */
    private static String join(AlignedChunk[] chunks) {
        StringBuilder joined = new StringBuilder();
        for (AlignedChunk chunk : chunks) {
            joined.append('[').append(chunk.text()).append(chunk.trailingSpace() ? "_" : "").append(']');
        }
        return joined.toString();
    }

    private static String alignJapanese(String reading, String... words) {
        List<String> guides = Arrays.asList(new String[words.length]);
        return join(JapaneseMoraSplitter.alignJapaneseLineToSlots(reading, words, latinWords(words), guides));
    }

    private static String alignKorean(String reading, String... words) {
        return join(KoreanReadingAligner.alignKoreanLineToSlots(reading, words, latinWords(words), null));
    }

    @Test
    public void japaneseTokenIsSplitBetweenItsSlots() {
        assertEquals("[Too][mawa][ri_][shi][te_][de][mo]",
                alignJapanese("Toomawari shite demo", "遠", "回", "り", "し", "て", "で", "も"));
    }

    @Test
    public void japaneseSingleTokenCoversAllSlots() {
        assertEquals("[shi][te]", alignJapanese("shite", "し", "て"));
    }

    @Test
    public void japaneseParticlesKeepTheirReading() {
        assertEquals("[kaze_][wa]", alignJapanese("kaze wa", "風", "は"));
    }

    @Test
    public void punctuationAndLatinWordsHaveNoReading() {
        assertEquals("[ka_][][][ri]", alignJapanese("ka love ri", "か", "love", "、", "り"));
    }

    @Test
    public void koreanTokenIsSplitAtSyllables() {
        assertEquals("[eon][je][na_][sarang][hae]",
                alignKorean("eonjena saranghae", "언", "제", "나", "사랑", "해"));
    }

    @Test
    public void koreanTokensCanShareSlot() {
        assertEquals("[sarang hae_][na]", alignKorean("sarang hae na", "사랑해", "나"));
    }

    @Test
    public void koreanWordsDoNotMoveOntoLatinSlot() {
        assertEquals("[na_][][neo]", alignKorean("na love neo", "나", "love", "너"));
    }

    @Test
    public void otherScriptsAreNotAligned() {
        String[] latin = {"only", "words"};
        String[] korean = {"사랑"};
        String[] japanese = {"し", "て"};

        assertNull(JapaneseMoraSplitter.alignJapaneseLineToSlots("only words", latin, latinWords(latin), null));
        assertNull(JapaneseMoraSplitter.alignJapaneseLineToSlots("sarang", korean, latinWords(korean), null));
        assertNull(KoreanReadingAligner.alignKoreanLineToSlots("only words", latin, latinWords(latin), null));
        assertNull(KoreanReadingAligner.alignKoreanLineToSlots("shite", japanese, latinWords(japanese), null));
    }

    @Test
    public void emptyReadingIsNotAligned() {
        String[] words = {"し", "て"};

        assertNull(JapaneseMoraSplitter.alignJapaneseLineToSlots("", words, latinWords(words), null));
        assertNull(KoreanReadingAligner.alignKoreanLineToSlots(null, new String[]{"나"}, new boolean[1], null));
    }
}
