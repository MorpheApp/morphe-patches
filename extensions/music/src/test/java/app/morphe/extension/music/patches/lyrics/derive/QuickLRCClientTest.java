/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4709
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.derive;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;

public class QuickLRCClientTest {

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
    }

    @Test
    public void isCjkTrueForHanCharacter() {
        assertTrue(QuickLRCClient.isCjk('我'));
    }

    @Test
    public void isCjkTrueForKana() {
        assertTrue(QuickLRCClient.isCjk('あ'));
    }

    @Test
    public void isCjkTrueForHangul() {
        assertTrue(QuickLRCClient.isCjk('가'));
    }

    @Test
    public void isCjkTrueForCjkPunctuation() {
        assertTrue(QuickLRCClient.isCjk('，'));
    }

    @Test
    public void isCjkTrueForFullwidthPunctuation() {
        assertTrue(QuickLRCClient.isCjk('！'));
    }

    @Test
    public void isCjkTrueForCjkSymbols() {
        assertTrue(QuickLRCClient.isCjk('、'));
    }

    @Test
    public void isCjkFalseForAscii() {
        assertFalse(QuickLRCClient.isCjk('a'));
    }

    @Test
    public void isCjkFalseForSpace() {
        assertFalse(QuickLRCClient.isCjk(' '));
    }

    @Test
    public void dropCjkSeparatorsRemovesBetweenCjk() {
        assertEquals("我靠", QuickLRCClient.dropCjkSeparators("我 靠"));
    }

    @Test
    public void dropCjkSeparatorsKeepsAsciiGap() {
        assertEquals("我 world", QuickLRCClient.dropCjkSeparators("我 world"));
    }

    @Test
    public void dropCjkSeparatorsKeepsAsciiBothSides() {
        assertEquals("hello world", QuickLRCClient.dropCjkSeparators("hello world"));
    }

    @Test
    public void dropCjkSeparatorsRemovesMultipleSpaces() {
        assertEquals("我靠", QuickLRCClient.dropCjkSeparators("我   靠"));
    }

    @Test
    public void dropCjkSeparatorsKeepsTrailingAscii() {
        assertEquals("我靠 world", QuickLRCClient.dropCjkSeparators("我 靠 world"));
    }

    @Test
    public void dropCjkSeparatorsWithTags() {
        // Tags count as CJK through the text they wrap
        String result = QuickLRCClient.dropCjkSeparators("<t>我 <t>靠");
        assertEquals("<t>我<t>靠", result);
    }

    @Test
    public void dropCjkSeparatorsEmptyString() {
        assertEquals("", QuickLRCClient.dropCjkSeparators(""));
    }

    @Test
    public void dropCjkSeparatorsNoGaps() {
        assertEquals("我靠", QuickLRCClient.dropCjkSeparators("我靠"));
    }

    @Test
    public void dropCjkSeparatorsKeepsCjkPunctuationGap() {
        // Full-width punctuation is CJK and should have its gap dropped
        assertEquals("我，靠", QuickLRCClient.dropCjkSeparators("我 ， 靠"));
    }

    @Test
    public void charAfterTagReturnsFirstCharAfterTag() {
        assertEquals('我', QuickLRCClient.charAfterTag("<t>我靠", 0));
    }

    @Test
    public void charAfterTagSkipsWhitespace() {
        assertEquals('我', QuickLRCClient.charAfterTag("<t>  我", 0));
    }

    @Test
    public void charAfterTagNoCloseTagReturnsNull() {
        assertEquals('\0', QuickLRCClient.charAfterTag("no tag", 0));
    }

    @Test
    public void charAfterTagEmptyAfterTagReturnsNull() {
        assertEquals('\0', QuickLRCClient.charAfterTag("<t>", 0));
    }

    @Test
    public void charAfterTagTagAtEnd() {
        assertEquals('\0', QuickLRCClient.charAfterTag("text<t>", 4));
    }

    @Test
    public void isCjkGapTrueBetweenCjkChars() {
        assertTrue(QuickLRCClient.isCjkGap("我 靠", 1));
    }

    @Test
    public void isCjkGapFalseBetweenAsciiChars() {
        assertFalse(QuickLRCClient.isCjkGap("a b", 1));
    }

    @Test
    public void isCjkGapFalseBeforeFirstChar() {
        assertFalse(QuickLRCClient.isCjkGap(" 我", 0));
    }

    @Test
    public void isCjkGapTrueBeforeTagWithCjk() {
        assertTrue(QuickLRCClient.isCjkGap("我 <t>靠", 2));
    }

    @Test
    public void isCjkGapFalseBeforeTagWithAscii() {
        assertFalse(QuickLRCClient.isCjkGap("我 <t>world", 2));
    }

    @Test
    public void resolveAbsoluteUrl() {
        String result = QuickLRCClient.resolve("https://example.com", "https://other.com/path");
        assertEquals("https://other.com/path", result);
    }

    @Test
    public void resolveRelativePath() {
        String result = QuickLRCClient.resolve("https://example.com/dir/", "subpath");
        assertEquals("https://example.com/dir/subpath", result);
    }

    @Test
    public void resolveWithQueryString() {
        String result = QuickLRCClient.resolve("https://example.com", "https://other.com/path?q=1");
        assertEquals("https://other.com/path?q=1", result);
    }

    @Test
    public void resolveInvalidReturnsNull() {
        assertNull(QuickLRCClient.resolve("not a url", "/path"));
    }

    @Test
    public void toLyricsParsesSimpleLrc() {
        String lrc = "[00:00.00]first line\n[00:10.00]second line";
        Object result = QuickLRCClient.toLyrics(lrc);
        assertNotNull(result);
    }

    @Test
    public void toLyricsReturnsNullForEmpty() {
        assertNull(QuickLRCClient.toLyrics(""));
    }
}
