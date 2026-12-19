/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4149
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.util.Arrays;

/** Bounded buffering with byte-exact replay and parser-owned stream lifetime. */
final class CaptionInputReplay {
    private CaptionInputReplay() {}

    public static final class Copy {
        public final InputStream input;
        public final byte[] bytes;
        public final boolean complete;

        Copy(InputStream input, byte[] bytes, boolean complete) {
            this.input = input;
            this.bytes = bytes;
            this.complete = complete;
        }
    }

    /** Bound collection; replay the prefix and remaining stream byte-for-byte. */
    public static Copy copy(InputStream input, int limit) throws IOException {
        if (limit < 0 || limit == Integer.MAX_VALUE) throw new IllegalArgumentException("limit");
        byte[] bytes = new byte[Math.min(8192, limit + 1)];
        int size = 0;
        while (size <= limit) {
            final int n = size == bytes.length ? 0 : input.read(bytes, size, bytes.length - size);
            if (n < 0) break;
            if (n > 0) {
                size += n;
                continue;
            }

            // Probe before growing. At the limit one extra byte is enough to decline capture.
            final int next = input.read();
            if (next < 0) break;
            if (size == bytes.length) bytes = Arrays.copyOf(bytes, (int) Math.min(limit + 1, 2L * size));
            bytes[size++] = (byte) next;
        }
        if (size != bytes.length) bytes = Arrays.copyOf(bytes, size);
        return new Copy(new SequenceInputStream(new ByteArrayInputStream(bytes), input), bytes, size <= limit);
    }
}
