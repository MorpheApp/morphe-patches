/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.spoof;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

public class SabrResponseReaderTest {

    private static final int MEDIA = 21;
    private static final int LISTENED = 35;
    private static final int STATUS = 58;

    private static byte[] part(int type, byte... content) {
        ByteArrayOutputStream part = new ByteArrayOutputStream();
        writeInteger(part, type);
        writeInteger(part, content.length);
        part.write(content, 0, content.length);
        return part.toByteArray();
    }

    /**
     * Writes one, two or five bytes.
     */
    private static void writeInteger(ByteArrayOutputStream output, int value) {
        if (value < 0x80) {
            output.write(value);
        } else if (value < 0x4000) {
            output.write(0x80 | (value & 0x3F));
            output.write(value >> 6);
        } else {
            output.write(0xF0);
            for (int i = 0; i < 4; i++) {
                output.write(value >> (8 * i));
            }
        }
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            output.write(part, 0, part.length);
        }
        return output.toByteArray();
    }

    @Test
    public void statusIsReadFromAnyChunkSize() {
        byte[] response = concat(part(LISTENED, (byte) 5), part(MEDIA, new byte[20_000]), part(STATUS, (byte) 8, (byte) 3));
        for (int chunkSize : new int[]{1, 2, 3, 7, 4096, response.length}) {
            List<byte[]> parts = new ArrayList<>();
            SabrResponseReader reader = new SabrResponseReader((type, part) -> {
                assertEquals(LISTENED, type);
                parts.add(part);
            }, LISTENED);

            List<Integer> statuses = new ArrayList<>();
            for (int start = 0; start < response.length; start += chunkSize) {
                ByteBuffer chunk = ByteBuffer.wrap(response, start, Math.min(chunkSize, response.length - start));
                final int position = chunk.position();
                final int status = reader.read(chunk);
                assertEquals("Native code reads the chunk afterwards", position, chunk.position());
                if (status >= 0) statuses.add(status);
            }
            assertEquals("Chunk size " + chunkSize, List.of(3), statuses);
            assertEquals(1, parts.size());
            assertArrayEquals(new byte[]{5}, parts.get(0));
            assertTrue(reader.sawMedia());
        }
    }

    @Test
    public void responseWithoutMedia() {
        SabrResponseReader reader = new SabrResponseReader();
        assertEquals(-1, reader.read(ByteBuffer.wrap(part(LISTENED, (byte) 1))));
        assertFalse(reader.sawMedia());
    }

    @Test
    public void partIsHiddenByItsType() {
        byte[] response = concat(part(LISTENED, (byte) 1), part(LISTENED, (byte) 2), part(MEDIA));
        byte[] expected = response.clone();
        expected[part(LISTENED, (byte) 1).length] = 127;

        SabrResponseReader reader = new SabrResponseReader()
                .hideParts(LISTENED, (chunk, offset, length) -> length == 1 && chunk.get(offset) == 2);
        reader.read(ByteBuffer.wrap(response));
        assertArrayEquals(expected, response);
        assertTrue("The parts after it are still read", reader.sawMedia());
    }

    @Test
    public void partSplitAcrossChunksIsNotHiddenOrEdited() {
        byte[] response = part(LISTENED, (byte) 1, (byte) 2);
        byte[] original = response.clone();
        SabrResponseReader reader = new SabrResponseReader(
                (chunk, offset, length) -> chunk.put(offset, (byte) 9), LISTENED, null)
                .hideParts(LISTENED, (chunk, offset, length) -> true);
        reader.read(ByteBuffer.wrap(response, 0, 3));
        reader.read(ByteBuffer.wrap(response, 3, 1));
        assertArrayEquals(original, response);
    }

    @Test
    public void partIsEditedInPlace() {
        byte[] response = part(LISTENED, (byte) 1, (byte) 2);
        new SabrResponseReader((chunk, offset, length) -> chunk.put(offset + length - 1, (byte) 9), LISTENED, null)
                .read(ByteBuffer.wrap(response));
        assertArrayEquals(part(LISTENED, (byte) 1, (byte) 9), response);
    }

    @Test
    public void listenedPartsHaveALimit() {
        SabrResponseReader reader = new SabrResponseReader((type, part) -> { }, LISTENED);
        boolean failed = false;
        try {
            reader.read(ByteBuffer.wrap(part(LISTENED, new byte[1025])));
        } catch (IllegalStateException ex) {
            failed = true;
        }
        assertTrue(failed);
    }
}
