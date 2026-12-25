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

public class PinyinDictionaryStoreTest {

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
    }

    @Test
    public void quotedExtractsQuotedString() {
        assertEquals("word", PinyinDictionaryStore.quoted("\"word\": value", 0));
    }

    @Test
    public void quotedExtractsFromPosition() {
        // The opening '"' is at index 5; from=6 skips it and finds only the closing quote.
        assertEquals("reading", PinyinDictionaryStore.quoted("key: \"reading\"", 5));
    }

    @Test
    public void quotedReturnsNullWhenNoOpenQuote() {
        assertNull(PinyinDictionaryStore.quoted("no quote", 0));
    }

    @Test
    public void quotedReturnsNullWhenNoCloseQuote() {
        assertNull(PinyinDictionaryStore.quoted("\"no close", 0));
    }

    @Test
    public void quotedReturnsNullForNegativeFrom() {
        assertNull(PinyinDictionaryStore.quoted("\"word\"", -1));
    }

    @Test
    public void quotedExtractsEmptyQuotedString() {
        assertEquals("", PinyinDictionaryStore.quoted("\"\"", 0));
    }

    @Test
    public void quotedHandlesQuotedWithColons() {
        assertEquals("a: b", PinyinDictionaryStore.quoted("\"a: b\"", 0));
    }

    @Test
    public void withErhuaReplacesErSuffix() {
        assertEquals("ger", PinyinDictionaryStore.withErhua("ge er"));
    }

    @Test
    public void withErhuaNoSpaceReturnsUnchanged() {
        assertEquals("ge", PinyinDictionaryStore.withErhua("ge"));
    }

    @Test
    public void withErhuaNotErSuffixReturnsUnchanged() {
        assertEquals("ge er2", PinyinDictionaryStore.withErhua("ge er2"));
    }

    @Test
    public void withErhuaTrailingSpaceReturnsUnchanged() {
        assertEquals("ge er ", PinyinDictionaryStore.withErhua("ge er "));
    }

    @Test
    public void withErhuaMultiSyllableReplacesLast() {
        // "mo er er": last space at index 5, substring(6)="er" matches, so "mo er"+"r"="mo err"
        assertEquals("mo err", PinyinDictionaryStore.withErhua("mo er er"));
    }

    @Test
    public void withErhuaSingleSyllableReturnsUnchanged() {
        assertEquals("er", PinyinDictionaryStore.withErhua("er"));
    }

    @Test
    public void withErhuaEmptyReturnsUnchanged() {
        assertEquals("", PinyinDictionaryStore.withErhua(""));
    }
}
