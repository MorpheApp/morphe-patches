/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.utils;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

public class BytesTest {

    private static int indexOf(String text, String target, int from) {
        return Bytes.indexOf(text.getBytes(StandardCharsets.US_ASCII), target.getBytes(StandardCharsets.US_ASCII), from);
    }

    @Test
    public void indexOf() {
        assertEquals(6, indexOf("hello world", "world", 0));
        assertEquals(6, indexOf("hello hello", "hello", 1));
        // A match that starts inside a failed one.
        assertEquals(2, indexOf("aaaab", "aab", 0));
        assertEquals(-1, indexOf("hello", "xyz", 0));
        assertEquals(-1, indexOf("hi", "hello", 0));
    }
}
