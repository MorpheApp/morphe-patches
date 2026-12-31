/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.misc;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class MediaTimeTest {

    @Test
    public void typedDigitsAreGroupedFromTheRight() {
        assertEquals("", MediaTime.formatTyped(""));
        assertEquals("12", MediaTime.formatTyped("12"));
        assertEquals("1:23", MediaTime.formatTyped("123"));
        assertEquals("12:34", MediaTime.formatTyped("1:234"));
        assertEquals("01:23", MediaTime.formatTyped("0123"));
        assertEquals("1:23:45", MediaTime.formatTyped("12:345"));
        assertEquals("12:34:56", MediaTime.formatTyped("1234567"));
    }

    @Test
    public void parsesTimestamps() {
        assertEquals(90_000, MediaTime.parse("90"));
        assertEquals(83_000, MediaTime.parse("1:23"));
        assertEquals(5_025_000, MediaTime.parse("1:23:45"));
        assertEquals(-1, MediaTime.parse(""));
        assertEquals(-1, MediaTime.parse("1:75"));
    }

    @Test
    public void parsesTimestampsWithTextDirectionMarks() {
        final char leftToRightEmbedding = 0x202A;
        final char popDirectionalFormatting = 0x202C;
        assertEquals(83_000, MediaTime.parse(leftToRightEmbedding + "1:23" + popDirectionalFormatting));
    }
}
