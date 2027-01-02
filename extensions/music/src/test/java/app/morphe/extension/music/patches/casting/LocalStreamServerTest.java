/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7052
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.casting;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.io.ByteArrayOutputStream;

public class LocalStreamServerTest {

    private final ByteArrayOutputStream sent = new ByteArrayOutputStream();
    private final LocalStreamServer.HeldAudio held =
            new LocalStreamServer.HeldAudio(chunk -> sent.write(chunk, 0, chunk.length));

    private void addThreeChunks() {
        held.add(new byte[]{1, 2, 3, 4});
        held.add(new byte[]{5, 6, 7, 8});
        held.add(new byte[]{9, 10, 11, 12});
    }

    private void assertSent(int... expected) {
        byte[] bytes = new byte[expected.length];
        for (int i = 0; i < expected.length; i++) {
            bytes[i] = (byte) expected[i];
        }
        assertArrayEquals(bytes, sent.toByteArray());
    }

    @Test
    public void splitsInsideOfAChunk() {
        addThreeChunks();

        held.sendAllBefore(6);
        assertSent(1, 2, 3, 4, 5, 6);
        assertEquals(6, held.size());

        // The next stream goes on with the rest of the chunk.
        held.send(0);
        assertSent(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12);
        assertEquals(0, held.size());
    }

    @Test
    public void splitsBetweenChunks() {
        addThreeChunks();

        held.sendAllBefore(8);
        assertSent(1, 2, 3, 4);
        assertEquals(8, held.size());

        held.sendAllBefore(0);
        assertSent(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12);
    }

    @Test
    public void keepsAllAudioOfTheNextTrack() {
        addThreeChunks();

        // More was written of the next track than is held back.
        held.sendAllBefore(20);
        assertSent();
        assertEquals(12, held.size());
    }

    @Test
    public void holdsBackWholeChunks() {
        addThreeChunks();

        held.send(7);
        assertSent(1, 2, 3, 4);
        assertEquals(8, held.size());
    }
}
