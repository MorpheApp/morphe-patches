/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches.components;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

public class BufferAsciiStringsTest {

    private static String strings(String buffer) {
        return new BufferAsciiStrings(buffer.getBytes(StandardCharsets.UTF_8)).getStrings();
    }

    @Test
    public void textOfFourCharactersOrMoreIsKept() {
        assertEquals("video❙last❙", strings("\1video\2abc\3é\4last"));
        assertEquals("video❙", strings("video\1"));
        assertEquals("", strings("abc"));
        assertEquals("", strings(""));
    }

    @Test
    public void longTextIsWrappedForTheLog() {
        for (String line : strings("x".repeat(10_000) + "\1" + "y".repeat(3_100) + "\1next").split("\n")) {
            assertTrue("Length: " + line.length(), line.length() <= 3_300);
        }
    }
}
