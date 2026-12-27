/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4439
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

public class HanRomanizerTest {

    /** Builds a {@link HanRomanizer.Readings} from word and character tables. */
    private static HanRomanizer.Readings readings(Map<String, String> words,
                                                  Map<Character, String> chars) {
        return new HanRomanizer.Readings() {
            @Override
            public String word(String word) {
                return words.get(word);
            }

            @Override
            public String character(char c) {
                return chars.get(c);
            }
        };
    }

    private static Map<String, String> words(String... pairs) {
        Map<String, String> map = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put(pairs[i], pairs[i + 1]);
        }
        return map;
    }

    private static Map<Character, String> chars(Object... pairs) {
        Map<Character, String> map = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put((Character) pairs[i], (String) pairs[i + 1]);
        }
        return map;
    }

    // -- word hits --

    @Test
    public void romanizeWordHit() {
        HanRomanizer.Readings r = readings(words("你好", "ni hao"), chars());
        assertEquals("ni hao", HanRomanizer.romanize("你好", r));
    }

    @Test
    public void romanizeLongestWordPreference() {
        // Both "你好" and "你" are known, but the longest is tried first.
        HanRomanizer.Readings r = readings(
                words("你好", "combined", "你", "first", "好", "second"), chars());
        assertEquals("combined", HanRomanizer.romanize("你好", r));
    }

    @Test
    public void romanizeMultipleWordHits() {
        HanRomanizer.Readings r = readings(words("你", "ni", "好", "hao"), chars());
        assertEquals("ni hao", HanRomanizer.romanize("你好", r));
    }

    @Test
    public void romanizeWordReturnsEmpty() {
        // A word that returns an empty reading is consumed but produces no output.
        HanRomanizer.Readings r = readings(words("你", ""), chars());
        assertEquals("", HanRomanizer.romanize("你", r));
    }

    // -- per-character fallback --

    @Test
    public void romanizePerCharacterFallback() {
        // Word not found, but each character has a reading.
        HanRomanizer.Readings r = readings(words(), chars('你', "ni", '好', "hao"));
        assertEquals("ni hao", HanRomanizer.romanize("你好", r));
    }

    @Test
    public void romanizeHanWithoutReadingPassesThrough() {
        // Han with no word and no character reading is passed through.
        HanRomanizer.Readings r = readings(words(), chars());
        assertEquals("你", HanRomanizer.romanize("你", r));
    }

    // -- kana runs --

    @Test
    public void romanizeKanaRun() {
        // Kana-only input is read by the KanaRomanizer rule.
        HanRomanizer.Readings r = readings(words(), chars());
        assertEquals("konnichiha", HanRomanizer.romanize("こんにちは", r));
    }

    // -- mixed scripts and passthrough --

    @Test
    public void romanizeMixedScripts() {
        // Han (per char), Latin (passthrough), kana (rule).
        HanRomanizer.Readings r = readings(words(), chars('你', "ni"));
        assertEquals("ni Hello konnichiha", HanRomanizer.romanize("你Helloこんにちは", r));
    }

    @Test
    public void romanizePassthroughNonHan() {
        HanRomanizer.Readings r = readings(words(), chars());
        assertEquals("Hello World", HanRomanizer.romanize("Hello World", r));
    }

    @Test
    public void romanizeEmpty() {
        HanRomanizer.Readings r = readings(words(), chars());
        assertEquals("", HanRomanizer.romanize("", r));
    }

    // -- word followed by character --

    @Test
    public void romanizeWordThenCharacter() {
        // "你" is a word, "好" falls back to per-character.
        HanRomanizer.Readings r = readings(words("你", "ni"), chars('好', "hao"));
        assertEquals("ni hao", HanRomanizer.romanize("你好", r));
    }

    // -- lines that can be split in more than one way --

    @Test
    public void romanizeCoversMostCharactersWithWords() {
        // The longest word first would leave the last character on its own.
        HanRomanizer.Readings r = readings(
                words("你好世", "longest", "你好", "ni hao", "世界", "shi jie"),
                chars('界', "jie"));
        assertEquals("ni hao shi jie", HanRomanizer.romanize("你好世界", r));
    }

    @Test
    public void romanizePrefersAWordOverCommonCharacters() {
        HanRomanizer.Readings r = weighted(Map.of("銀行", 1f, "銀", 5000f, "行", 5000f),
                words("銀行", "ngan4 hong4", "銀", "ngan4", "行", "haang4"));
        assertEquals("ngan4 hong4", HanRomanizer.romanize("銀行", r));
    }

    @Test
    public void romanizePrefersCommonWordsBetweenSplitsOfTheSameLength() {
        Map<String, String> words = words("研究生", "yan jiu sheng", "命", "ming",
                "研究", "yan jiu", "生命", "sheng MING");
        assertEquals("yan jiu sheng MING", HanRomanizer.romanize("研究生命",
                weighted(Map.of("研究生", 2f, "命", 3f, "研究", 50f, "生命", 40f), words)));
        // The longest word is first when nothing else decides.
        assertEquals("yan jiu sheng ming", HanRomanizer.romanize("研究生命", readings(words, chars())));
    }

    @Test
    public void romanizeReadsWordsAfterCharactersWithoutReading() {
        HanRomanizer.Readings r = readings(words("世界", "shi jie"), chars());
        assertEquals("嘿，你 shi jie", HanRomanizer.romanize("嘿，你世界", r));
    }

    @Test
    public void romanizeKeepsEnglish() {
        // Cantonese word lists have readings for letters and English words.
        HanRomanizer.Readings r = readings(
                words("我", "ngo5", "do", "du1", "e", "e1", "T恤", "ti1 seot1"), chars());
        assertEquals("ngo5 do love ti1 seot1", HanRomanizer.romanize("我do love T恤", r));
    }

    @Test
    public void romanizeWordNeedsAReadingForAllOfIt() {
        HanRomanizer.Readings r = readings(words("銀行", "ngan4 hong4", "家", "gaa1"), chars());
        assertEquals("ngan4 hong4 gaa1", HanRomanizer.romanizeWord("銀行家", r));
        assertNull(HanRomanizer.romanizeWord("銀行員", r));
    }

    private static HanRomanizer.Readings weighted(Map<String, Float> weights,
                                                  Map<String, String> words) {
        return new HanRomanizer.Readings() {
            @Override
            public String word(String word) {
                return words.get(word);
            }

            @Override
            public float weight(String word) {
                return weights.get(word);
            }

            @Override
            public String character(char c) {
                return null;
            }
        };
    }
}
