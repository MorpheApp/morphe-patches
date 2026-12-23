/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4709
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Before;
import org.junit.Test;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;

public class UniDictionaryStoreTest {

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
    }

    @Test
    public void codePointParsesValidHex() {
        assertEquals('中', UniDictionaryStore.codePoint("U+4E2D"));
    }

    @Test
    public void codePointParsesAscii() {
        assertEquals('A', UniDictionaryStore.codePoint("U+0041"));
    }

    @Test
    public void codePointReturnsZeroForNonUPrefix() {
        assertEquals(0, (int) UniDictionaryStore.codePoint("4E2D"));
    }

    @Test
    public void codePointReturnsZeroForTooShort() {
        // "U+" is length 2, which is < 3, so codePoint returns 0
        assertEquals(0, (int) UniDictionaryStore.codePoint("U+"));
    }

    @Test
    public void codePointReturnsZeroForTooLarge() {
        assertEquals(0, (int) UniDictionaryStore.codePoint("U+110000"));
    }

    @Test
    public void codePointReturnsZeroForNonHex() {
        assertEquals(0, (int) UniDictionaryStore.codePoint("U+ZZZZ"));
    }

    @Test
    public void codePointReturnsZeroForEmpty() {
        assertEquals(0, (int) UniDictionaryStore.codePoint(""));
    }

    @Test
    public void codePointReturnsZeroForValueZero() {
        assertEquals(0, (int) UniDictionaryStore.codePoint("U+0000"));
    }

    @Test
    public void firstReturnsReadingWithoutCode() {
        // No parentheses mean the code isn't stripped; "wo23213" is returned as-is, lowercased.
        assertEquals("wo23213", UniDictionaryStore.first("wo23213"));
    }

    @Test
    public void firstReturnsReadingBeforeColon() {
        // The source takes the text AFTER the colon, not before.
        assertEquals("location", UniDictionaryStore.first("wo:location"));
    }

    @Test
    public void firstReturnsReadingAfterColon() {
        assertEquals("location", UniDictionaryStore.first(":location"));
    }

    @Test
    public void firstReturnsReadingBeforeParenthesis() {
        assertEquals("reading", UniDictionaryStore.first("reading(code)"));
    }

    @Test
    public void firstReturnsLowercase() {
        assertEquals("wo23213", UniDictionaryStore.first("WO23213"));
    }

    @Test
    public void firstReturnsFirstOfCommaSeparated() {
        assertEquals("wo", UniDictionaryStore.first("wo,zhong"));
    }

    @Test
    public void firstReturnsNullForEmpty() {
        assertNull(UniDictionaryStore.first(""));
    }

    @Test
    public void firstReturnsNullForOnlyCode() {
        assertNull(UniDictionaryStore.first("(23213)"));
    }

    @Test
    public void firstReturnsReadingWithoutSpace() {
        assertEquals("wo", UniDictionaryStore.first("wo something"));
    }

    @Test
    public void rowReturnsZeroForMandarinFields() {
        assertEquals(0, UniDictionaryStore.row("kMandarin"));
    }

    @Test
    public void rowReturnsZeroForHanyuPinlu() {
        assertEquals(0, UniDictionaryStore.row("kHanyuPinlu"));
    }

    @Test
    public void rowReturnsOneForCantonese() {
        assertEquals(1, UniDictionaryStore.row("kCantonese"));
    }

    @Test
    public void rowReturnsMinusOneForUnknownField() {
        assertEquals(-1, UniDictionaryStore.row("kUnknownField"));
    }

    @Test
    public void rankReturnsZeroForFirstSource() {
        var table = new UniDictionaryStore.ReadingTable("zh", new String[]{"kMandarin", "kHanyuPinlu"}, "test_table");
        assertEquals(0, UniDictionaryStore.rank(table, "kMandarin"));
    }

    @Test
    public void rankReturnsOneForSecondSource() {
        var table = new UniDictionaryStore.ReadingTable("zh", new String[]{"kMandarin", "kHanyuPinlu"}, "test_table");
        assertEquals(1, UniDictionaryStore.rank(table, "kHanyuPinlu"));
    }

    @Test
    public void rankReturnsMinusOneForUnknownField() {
        var table = new UniDictionaryStore.ReadingTable("yue", new String[]{"kCantonese"}, "test_table");
        assertEquals(-1, UniDictionaryStore.rank(table, "kMandarin"));
    }
}
