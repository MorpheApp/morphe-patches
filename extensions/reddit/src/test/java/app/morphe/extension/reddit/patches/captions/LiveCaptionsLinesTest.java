/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches.captions;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class LiveCaptionsLinesTest {

    private static LiveCaptionsLines create(float width) {
        LiveCaptionsLines lines = new LiveCaptionsLines(String::length);
        lines.setWidth(width);
        return lines;
    }

    @Test
    public void wrapsAndKeepsAtMostTwoLines() {
        LiveCaptionsLines lines = create(10f);
        lines.onFinal("one two three four five", 1000L);
        assertEquals("three four", lines.getLine1());
        assertEquals("five", lines.getLine2());
    }

    @Test
    public void confirmedWordsKeepPlaceAsPartialGrows() {
        LiveCaptionsLines lines = create(20f);
        lines.onPartial("hello world foo", 1000L);
        assertEquals("", lines.getLine1());

        lines.onPartial("hello world foo bar", 1100L);
        assertEquals("hello world foo", lines.getLine1());
        assertEquals("", lines.getLine2());

        lines.onPartial("hello world foo bar baz", 1200L);
        assertEquals("hello world foo bar", lines.getLine1());
    }

    @Test
    public void correctedWordIsReplacedInPlace() {
        LiveCaptionsLines lines = create(30f);
        lines.onPartial("the cat sat", 1000L);
        lines.onPartial("the cat sat down", 1100L);
        assertEquals("the cat sat", lines.getLine1());

        lines.onFinal("the bat sat down", 1200L);
        assertEquals("the bat sat down", lines.getLine1());
    }

    @Test
    public void wrapsJapaneseWithoutSpaces() {
        LiveCaptionsLines lines = create(5f);
        lines.onFinal("あいうえおかきく", 1000L);
        assertEquals("あいうえお", lines.getLine1());
        assertEquals("かきく", lines.getLine2());
    }

    @Test
    public void resetClearsLinesAndCommittedState() {
        LiveCaptionsLines lines = create(20f);
        lines.onFinal("hello world", 1000L);
        assertEquals("hello world", lines.getLine1());

        lines.reset();
        assertEquals("", lines.getLine1());
        assertEquals("", lines.getLine2());

        lines.onPartial("new words", 2000L);
        assertEquals("", lines.getLine1());
    }
}
