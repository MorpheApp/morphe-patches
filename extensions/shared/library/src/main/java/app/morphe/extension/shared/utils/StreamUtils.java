/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.utils;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Reads and writes whole streams and files. The methods of {@link InputStream} and {@link Files}
 * that do the same need Android 13.
 * <p>
 * No method closes a stream that it is given.
 */
@SuppressWarnings({"CharsetObjectCanBeUsed", "ReadWriteStringCanBeUsed"})
public final class StreamUtils {

    private static final int BUFFER_SIZE_BYTES = 16 * 1024;

    private static final int GZIP_MAGIC_FIRST_BYTE = 0x1F;
    private static final int GZIP_MAGIC_SECOND_BYTE = 0x8B;

    private StreamUtils() {
    }

    /**
     * Copies the rest of the input.
     *
     * @return The number of bytes copied.
     */
    public static long copy(InputStream input, OutputStream output) throws IOException {
        return copy(input, output, Long.MAX_VALUE);
    }

    /**
     * Copies the rest of the input.
     *
     * @return The number of bytes copied.
     * @throws IOException Also if the input has more than {@code maxBytes}.
     */
    public static long copy(InputStream input, OutputStream output, long maxBytes) throws IOException {
        byte[] buffer = new byte[BUFFER_SIZE_BYTES];
        long total = 0;
        int read;
        while ((read = input.read(buffer)) != -1) {
            total += read;
            if (total > maxBytes) {
                throw new IOException("Stream is larger than " + maxBytes + " bytes");
            }
            output.write(buffer, 0, read);
        }
        return total;
    }

    /**
     * @return The rest of the input.
     */
    public static byte[] readBytes(InputStream input) throws IOException {
        return readBytes(input, Long.MAX_VALUE);
    }

    /**
     * @return The rest of the input.
     * @throws IOException Also if the input has more than {@code maxBytes}.
     */
    public static byte[] readBytes(InputStream input, long maxBytes) throws IOException {
        return readBuffer(input, maxBytes).toByteArray();
    }

    /**
     * @return The rest of the input, decoded as UTF-8.
     */
    public static String readText(InputStream input) throws IOException {
        return readText(input, Long.MAX_VALUE);
    }

    /**
     * @return The rest of the input, decoded as UTF-8.
     * @throws IOException Also if the input has more than {@code maxBytes}.
     */
    public static String readText(InputStream input, long maxBytes) throws IOException {
        return readBuffer(input, maxBytes).toString(StandardCharsets.UTF_8.name());
    }

    /**
     * @return The content of the file, decoded as UTF-8.
     */
    public static String readText(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    /**
     * Replaces the content of the file with the text, encoded as UTF-8.
     */
    public static void writeText(File file, String text) throws IOException {
        Files.write(file.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    public static boolean isGzip(byte[] data) {
        return data.length > 1
                && (data[0] & 0xFF) == GZIP_MAGIC_FIRST_BYTE
                && (data[1] & 0xFF) == GZIP_MAGIC_SECOND_BYTE;
    }

    public static byte[] compressGzip(byte[] data) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(data.length / 2);
        try (GZIPOutputStream output = new GZIPOutputStream(bytes)) {
            output.write(data);
        }
        return bytes.toByteArray();
    }

    public static byte[] decompressGzip(byte[] data) throws IOException {
        try (GZIPInputStream input = new GZIPInputStream(new ByteArrayInputStream(data))) {
            return readBytes(input);
        }
    }

    /**
     * @return The decompressed data, or the same array if the data is not compressed.
     */
    public static byte[] decompressIfGzip(byte[] data) throws IOException {
        return isGzip(data) ? decompressGzip(data) : data;
    }

    private static ByteArrayOutputStream readBuffer(InputStream input, long maxBytes) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        copy(input, bytes, maxBytes);
        return bytes;
    }
}
