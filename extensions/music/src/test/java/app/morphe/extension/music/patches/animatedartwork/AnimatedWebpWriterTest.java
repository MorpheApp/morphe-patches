/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7060
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.animatedartwork;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertThrows;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** Unit tests for {@link AnimatedWebpWriter}. */
public class AnimatedWebpWriterTest {

    private static byte[] bytes(Object... parts) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        for (Object part : parts) {
            if (part instanceof String text) {
                output.write(text.getBytes(StandardCharsets.US_ASCII));
            } else if (part instanceof byte[] data) {
                output.write(data);
            } else {
                output.write((Integer) part);
            }
        }
        return output.toByteArray();
    }

    /** The RIFF length is not read, so it is left empty. */
    private static byte[] still(byte[]... chunks) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        output.write(bytes("RIFF", 0, 0, 0, 0, "WEBP"));
        for (byte[] chunk : chunks) {
            output.write(chunk);
        }
        return output.toByteArray();
    }

    @Test
    public void framesOnlyHaveTheImageData() throws IOException {
        byte[] oddLengthImage = bytes("VP8 ", 3, 0, 0, 0, 7, 8, 9, 0);
        byte[] evenLengthImage = bytes("VP8L", 2, 0, 0, 0, 5, 6);
        byte[] header = bytes("VP8X", 10, 0, 0, 0, new byte[10]);
        byte[] oddLengthProfile = bytes("ICCP", 1, 0, 0, 0, 1, 0);

        AnimatedWebpWriter writer = new AnimatedWebpWriter(320, 258);
        writer.addFrame(still(header, oddLengthProfile, oddLengthImage), 66);
        writer.addFrame(still(evenLengthImage), 1000);

        assertArrayEquals(bytes(
                "RIFF", 106, 0, 0, 0, "WEBP",
                // Animation flag, reserved, then the width and height minus one.
                "VP8X", 10, 0, 0, 0, 2, 0, 0, 0, 0x3F, 1, 0, 1, 1, 0,
                "ANIM", 6, 0, 0, 0, new byte[6],
                // Position, width and height minus one, duration, flags.
                "ANMF", 28, 0, 0, 0, new byte[6], 0x3F, 1, 0, 1, 1, 0, 66, 0, 0, 2, oddLengthImage,
                "ANMF", 26, 0, 0, 0, new byte[6], 0x3F, 1, 0, 1, 1, 0, 0xE8, 3, 0, 2, evenLengthImage
        ), writer.toByteArray());
    }

    @Test
    public void invalidImagesAreRefused() throws IOException {
        AnimatedWebpWriter writer = new AnimatedWebpWriter(320, 320);
        assertThrows(IOException.class, () -> writer.addFrame(still(), 66));
        assertThrows(IOException.class, () -> writer.addFrame(still(bytes("VP8 ", 9, 0, 0, 0, 1, 2)), 66));
        assertThrows(IOException.class, () -> writer.addFrame(still(bytes("VP8 ", 0, 0, 0, 0xFF, 1, 2)), 66));
    }
}
