/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4439
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.requests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

import app.morphe.extension.music.patches.lyrics.model.LyricsLine;

/** Unit tests for the pure string helpers of {@link LyricsRequests}. No Android context is needed. */
public class LyricsRequestsJsonTest {

    // -- encode --

    @Test
    public void encodeSimpleString() throws Exception {
        assertEquals("hello", LyricsRequests.encode("hello"));
    }

    @Test
    public void encodeWithSpaces() throws Exception {
        assertEquals("hello+world", LyricsRequests.encode("hello world"));
    }

    @Test
    public void encodeWithSpecialChars() throws Exception {
        assertEquals("a%2Bb%3Dc", LyricsRequests.encode("a+b=c"));
    }

    // -- parsePlainTextLines --

    @Test
    public void parsePlainTextLinesMultiLine() {
        List<LyricsLine> lines = LyricsRequests.parsePlainTextLines("Line one\nLine two\nLine three");
        assertEquals(3, lines.size());
        assertEquals("Line one", lines.get(0).text());
        assertEquals("Line two", lines.get(1).text());
        assertEquals("Line three", lines.get(2).text());
    }

    @Test
    public void parsePlainTextLinesWithBlankLines() {
        List<LyricsLine> lines = LyricsRequests.parsePlainTextLines("Line one\n\n  \nLine two");
        assertEquals(2, lines.size());
        assertEquals("Line one", lines.get(0).text());
        assertEquals("Line two", lines.get(1).text());
    }

    @Test
    public void parsePlainTextLinesTrailingNewline() {
        List<LyricsLine> lines = LyricsRequests.parsePlainTextLines("Line one\nLine two\n");
        assertEquals(2, lines.size());
    }

    @Test
    public void parsePlainTextLinesEmptyString() {
        List<LyricsLine> lines = LyricsRequests.parsePlainTextLines("");
        assertTrue(lines.isEmpty());
    }

    @Test
    public void parsePlainTextLinesNull() {
        List<LyricsLine> lines = LyricsRequests.parsePlainTextLines(null);
        assertTrue(lines.isEmpty());
    }

    @Test
    public void parsePlainTextLinesHasNoTime() {
        List<LyricsLine> lines = LyricsRequests.parsePlainTextLines("Hello");
        assertEquals(1, lines.size());
        assertEquals(LyricsLine.NO_TIME, lines.get(0).startTimeMs());
        assertEquals("Hello", lines.get(0).text());
    }

    // -- jaccard --

    @Test
    public void jaccardIdenticalStrings() {
        assertEquals(1.0, LyricsRequests.jaccard("hello world", "hello world"), 0.001);
    }

    @Test
    public void jaccardCompletelyDifferent() {
        assertEquals(0.0, LyricsRequests.jaccard("hello", "world"), 0.001);
    }

    @Test
    public void jaccardPartialOverlap() {
        assertEquals(1.0 / 3.0, LyricsRequests.jaccard("hello world", "hello there"), 0.001);
    }

    @Test
    public void jaccardEmptyStrings() {
        assertEquals(0.0, LyricsRequests.jaccard("", ""), 0.001);
        assertEquals(0.0, LyricsRequests.jaccard("hello", ""), 0.001);
        assertEquals(0.0, LyricsRequests.jaccard("", "world"), 0.001);
    }

    @Test
    public void jaccardCaseInsensitive() {
        // Tokens are built from the raw string, so case must match.
        assertEquals(1.0, LyricsRequests.jaccard("Hello World", "Hello World"), 0.001);
    }

    @Test
    public void jaccardDisjointSingleToken() {
        assertEquals(0.0, LyricsRequests.jaccard("foo", "bar"), 0.001);
    }
}
