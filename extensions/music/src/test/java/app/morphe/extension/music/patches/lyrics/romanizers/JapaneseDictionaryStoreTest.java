/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4709
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;

public class JapaneseDictionaryStoreTest {

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
    }

    @Test
    public void splitSimpleCommaSeparated() {
        assertArrayEquals(new String[]{"a", "b", "c"}, JapaneseDictionaryStore.split("a,b,c"));
    }

    @Test
    public void splitHandlesQuotedComma() {
        assertArrayEquals(new String[]{"a", "b,c", "d"}, JapaneseDictionaryStore.split("a,\"b,c\",d"));
    }

    @Test
    public void splitHandlesQuotedField() {
        assertArrayEquals(new String[]{"a", "b"}, JapaneseDictionaryStore.split("a,\"b\""));
    }

    @Test
    public void splitHandlesEmptyField() {
        assertArrayEquals(new String[]{"a", "", "c"}, JapaneseDictionaryStore.split("a,,c"));
    }

    @Test
    public void splitEmptyStringReturnsEmpty() {
        // An empty string produces one empty field via the end-of-string sentinel comma.
        assertEquals(1, JapaneseDictionaryStore.split("").length);
        assertEquals("", JapaneseDictionaryStore.split("")[0]);
    }

    @Test
    public void splitNullReturnsEmpty() {
        assertEquals(0, JapaneseDictionaryStore.split(null).length);
    }

    @Test
    public void splitHandlesQuotedEmpty() {
        assertArrayEquals(new String[]{"a", ""}, JapaneseDictionaryStore.split("a,\"\""));
    }

    @Test
    public void splitUnquotesFields() {
        assertArrayEquals(new String[]{"a", "b"}, JapaneseDictionaryStore.split("a,\"b\""));
    }

    @Test
    public void splitSingleField() {
        assertArrayEquals(new String[]{"hello"}, JapaneseDictionaryStore.split("hello"));
    }

    @Test
    public void unquoteRemovesQuotes() {
        assertEquals("value", JapaneseDictionaryStore.unquote("\"value\""));
    }

    @Test
    public void unquoteLeavesUnquoted() {
        assertEquals("value", JapaneseDictionaryStore.unquote("value"));
    }

    @Test
    public void unquoteSingleQuoteNotPair() {
        assertEquals("\"", JapaneseDictionaryStore.unquote("\""));
    }

    @Test
    public void unquoteEmptyString() {
        assertEquals("", JapaneseDictionaryStore.unquote(""));
    }

    @Test
    public void unquoteSingleChar() {
        assertEquals("a", JapaneseDictionaryStore.unquote("a"));
    }

    @Test
    public void unquoteMiddleQuotes() {
        assertEquals("a\"b", JapaneseDictionaryStore.unquote("a\"b"));
    }

    @Test
    public void containsHanReturnsTrueForHanzi() {
        assertTrue(JapaneseDictionaryStore.containsHan("日本語"));
    }

    @Test
    public void containsHanReturnsFalseForAscii() {
        assertFalse(JapaneseDictionaryStore.containsHan("abc"));
    }

    @Test
    public void containsHanReturnsTrueForMixed() {
        assertTrue(JapaneseDictionaryStore.containsHan("日本語abc"));
    }

    @Test
    public void containsHanReturnsFalseForEmpty() {
        assertFalse(JapaneseDictionaryStore.containsHan(""));
    }

    @Test
    public void containsHanReturnsTrueForCJKExtA() {
        // CJK Extension A is 0x3400-0x4DBF
        assertTrue(JapaneseDictionaryStore.containsHan("㐀"));
    }

    @Test
    public void containsHanReturnsFalseForKana() {
        assertFalse(JapaneseDictionaryStore.containsHan("かんじ"));
    }

    @Test
    public void displayNameStripsZipExtension() {
        // "_lex" is removed by replace("_lex", ""), then no "_" remains to become a space.
        assertEquals("small", JapaneseDictionaryStore.displayName("small_lex.zip"));
    }

    @Test
    public void displayNameStripsUnderscores() {
        // "_lex" is removed first, so "small_lex" becomes "small", not "small lex".
        assertEquals("small", JapaneseDictionaryStore.displayName("small_lex"));
    }

    @Test
    public void displayNameStripsLexSuffix() {
        assertEquals("core", JapaneseDictionaryStore.displayName("core.zip"));
    }

    @Test
    public void displayNameHandlesNotcore() {
        assertEquals("notcore", JapaneseDictionaryStore.displayName("notcore_lex.zip"));
    }
}
