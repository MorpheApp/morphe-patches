/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.utils;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

public class StreamUtilsTest {

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    /**
     * Larger than the copy buffer.
     */
    private static byte[] createData() {
        byte[] data = new byte[100_001];
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) (i * 31);
        }
        return data;
    }

    private static InputStream stream(byte[] data) {
        return new ByteArrayInputStream(data);
    }

    @Test
    public void limitIsInclusive() throws IOException {
        byte[] data = createData();

        assertArrayEquals(data, StreamUtils.readBytes(stream(data), data.length));
        assertThrows(IOException.class, () -> StreamUtils.readBytes(stream(data), data.length - 1));
    }

    @Test
    public void readsTextWithCharactersSplitByBuffer() throws IOException {
        String text = "a" + "漢字😀".repeat(10_000);

        assertEquals(text, StreamUtils.readText(stream(text.getBytes(StandardCharsets.UTF_8))));
    }

    @Test
    public void textLimitCountsBytes() throws IOException {
        byte[] data = "漢字".getBytes(StandardCharsets.UTF_8);

        assertEquals("漢字", StreamUtils.readText(stream(data), 6));
        assertThrows(IOException.class, () -> StreamUtils.readText(stream(data), 5));
    }

    @Test
    public void compressedDataCanBeDecompressed() throws IOException {
        byte[] data = createData();

        byte[] compressed = StreamUtils.compressGzip(data);

        assertTrue(StreamUtils.isGzip(compressed));
        assertArrayEquals(data, StreamUtils.decompressIfGzip(compressed));
        assertSame(data, StreamUtils.decompressIfGzip(data));
    }
}
