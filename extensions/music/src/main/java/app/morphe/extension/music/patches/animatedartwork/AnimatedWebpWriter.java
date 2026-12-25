/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7060
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.animatedartwork;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Joins still WebP images into one animated WebP that loops forever. Android can only encode
 * still images, but an animation has the same image data in another container.
 *
 * @see <a href="https://developers.google.com/speed/webp/docs/riff_container">WebP container</a>
 */
final class AnimatedWebpWriter {

    private static final int RIFF_HEADER_LENGTH = 12;
    private static final int CHUNK_HEADER_LENGTH = 8;
    private static final int CHUNK_TYPE_LENGTH = 4;

    private static final int FILE_FLAG_ANIMATION = 0x02;
    /**
     * The frame replaces the previous one instead of being blended with it.
     */
    private static final int FRAME_FLAG_NO_BLENDING = 0x02;
    /**
     * Background color, then a loop count of 0 which is forever.
     */
    private static final byte[] ANIMATION_PARAMETERS = new byte[6];

    private final int width;
    private final int height;
    private final ByteArrayOutputStream frames = new ByteArrayOutputStream();

    AnimatedWebpWriter(int width, int height) {
        this.width = width;
        this.height = height;
    }

    /**
     * @param image Still WebP image with the size of the animation.
     */
    void addFrame(byte[] image, int durationMs) throws IOException {
        ByteArrayOutputStream frame = new ByteArrayOutputStream(image.length);
        // Position of the frame.
        writeInt24(frame, 0);
        writeInt24(frame, 0);
        writeInt24(frame, width - 1);
        writeInt24(frame, height - 1);
        writeInt24(frame, durationMs);
        frame.write(FRAME_FLAG_NO_BLENDING);
        copyImageData(image, frame);

        writeChunk(frames, "ANMF", frame.toByteArray());
    }

    byte[] toByteArray() throws IOException {
        ByteArrayOutputStream header = new ByteArrayOutputStream();
        header.write(FILE_FLAG_ANIMATION);
        // Reserved.
        writeInt24(header, 0);
        writeInt24(header, width - 1);
        writeInt24(header, height - 1);

        ByteArrayOutputStream content = new ByteArrayOutputStream(frames.size());
        writeType(content, "WEBP");
        writeChunk(content, "VP8X", header.toByteArray());
        writeChunk(content, "ANIM", ANIMATION_PARAMETERS);
        frames.writeTo(content);

        ByteArrayOutputStream file = new ByteArrayOutputStream(content.size());
        writeChunk(file, "RIFF", content.toByteArray());
        return file.toByteArray();
    }

    /**
     * Copies only the chunks that a frame can have. The encoder of newer Android versions
     * also writes a header and a color profile.
     */
    private static void copyImageData(byte[] image, ByteArrayOutputStream frame) throws IOException {
        boolean foundImage = false;
        int offset = RIFF_HEADER_LENGTH;
        while (offset + CHUNK_HEADER_LENGTH <= image.length) {
            String type = new String(image, offset, CHUNK_TYPE_LENGTH, StandardCharsets.US_ASCII);
            final int length = readInt32(image, offset + CHUNK_TYPE_LENGTH);
            // Chunks are padded to an even length.
            final int chunkLength = CHUNK_HEADER_LENGTH + length + (length & 1);
            if (length < 0 || chunkLength > image.length - offset) {
                throw new IOException("Invalid length of chunk: " + type);
            }

            final boolean isImage = type.equals("VP8 ") || type.equals("VP8L");
            if (isImage || type.equals("ALPH")) {
                frame.write(image, offset, chunkLength);
            }
            foundImage |= isImage;
            offset += chunkLength;
        }
        if (!foundImage) throw new IOException("Not a WebP image");
    }

    private static void writeChunk(ByteArrayOutputStream output, String type, byte[] data) throws IOException {
        writeType(output, type);
        writeInt24(output, data.length);
        output.write(data.length >>> 24);
        output.write(data);
        if ((data.length & 1) != 0) output.write(0);
    }

    private static void writeType(ByteArrayOutputStream output, String type) throws IOException {
        output.write(type.getBytes(StandardCharsets.US_ASCII));
    }

    private static void writeInt24(ByteArrayOutputStream output, int value) {
        output.write(value);
        output.write(value >>> 8);
        output.write(value >>> 16);
    }

    private static int readInt32(byte[] data, int offset) {
        return (data[offset] & 0xFF)
                | (data[offset + 1] & 0xFF) << 8
                | (data[offset + 2] & 0xFF) << 16
                | (data[offset + 3] & 0xFF) << 24;
    }
}
