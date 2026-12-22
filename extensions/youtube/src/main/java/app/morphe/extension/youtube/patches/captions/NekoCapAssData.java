/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5860
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;

/** Parse-hosted NekoCap files carry the decoded bytes of LZ-String compressToBase64. */
record NekoCapAssData(byte[] script, boolean shortTerminator) {
    private static final int LIMIT = TimedCaptionCues.MAX_BYTES / 2;
    private static final int DICTIONARY_LIMIT = 1 << 16;

    static boolean allowedUrl(URI uri) {
        String path = uri.getRawPath();
        return "https".equalsIgnoreCase(uri.getScheme())
                && "meow.nekocap.com".equalsIgnoreCase(uri.getHost())
                && uri.getPort() == -1 && uri.getRawUserInfo() == null
                && uri.getRawQuery() == null && uri.getRawFragment() == null
                && path != null && path.matches("/parse/files/nekocap042/[A-Za-z0-9_.-]{1,300}")
                && !path.endsWith("/.") && !path.endsWith("/..");
    }

    // Wire algorithm documented by https://github.com/pieroxy/lz-string (MIT).
    // Prefix chains avoid keeping a separate expanded string for every dictionary entry.
    static NekoCapAssData decode(byte[] data, long contentLength) throws IOException {
        if (data.length == 0 || data.length > TimedCaptionCues.MAX_BYTES
                || contentLength >= 0 && data.length != contentLength) throw invalid();
        Bits bits = new Bits(data);
        int first = bits.read(2);
        if (first > 1) throw invalid();
        final char initial = (char) bits.read(first == 0 ? 8 : 16);
        // Every supported script starts with the header or a BOM. Reject unrelated data before allocation.
        if (initial != '[' && initial != '\uFEFF') throw invalid();
        // Codes use at least three bits and add at most two dictionary entries.
        final int capacity = Math.min(DICTIONARY_LIMIT, 4 + 2 * (data.length * 8 / 3));
        int[] parent = new int[capacity];
        char[] suffix = new char[capacity];
        int[] length = new int[capacity];
        char[] output = new char[Math.min(LIMIT, capacity)];

        suffix[3] = initial;
        length[3] = 1;
        output[0] = suffix[3];
        int used = 1, next = 4, previous = 3, width = 3, remaining = 4;
        boolean shortened = false;
        while (true) {
            // Parse stores only whole bytes of the encoder's final Base64 sextet.
            // Missing high bits of STOP may be zero. Never pad a literal or dictionary entry.
            final int remainingBits = data.length * 8 - bits.position;
            if (remainingBits < width) {
                if (contentLength != data.length || remainingBits < 2 || bits.read(remainingBits) != 2
                        || output[used - 1] != '\n') throw invalid();
                shortened = true;
                bits.position += width - remainingBits;
                break;
            }
            int code = bits.read(width);
            if (code == 2) break;
            if (next >= capacity - 1) throw invalid();
            if (code <= 1) {
                suffix[next] = (char) bits.read(code == 0 ? 8 : 16);
                length[next] = 1;
                code = next++;
                if (--remaining == 0) {
                    remaining = 1 << width;
                    width++;
                }
            }
            if (code < 3 || code > next) throw invalid();
            boolean implicit = code == next;
            int entry = implicit ? previous : code;
            int size = length[entry];
            final int needed = used + size + (implicit ? 1 : 0);
            if (size <= 0 || needed > LIMIT) throw invalid();
            if (needed > output.length)
                output = java.util.Arrays.copyOf(output, Math.min(LIMIT, Math.max(needed, output.length * 2)));
            for (int i = used + size - 1; i >= used; i--) {
                output[i] = suffix[entry];
                entry = parent[entry];
            }
            char head = output[used];
            used += size;
            if (implicit) output[used++] = head;
            parent[next] = previous;
            suffix[next] = head;
            length[next++] = length[previous] + 1;
            previous = code;
            if (--remaining == 0) {
                remaining = 1 << width;
                width++;
            }
        }
        // The encoder flushes one sextet even at a group boundary.
        if ((bits.position / 6 + 1) * 6 / 8 != data.length) throw invalid();
        if (!shortened && bits.read(data.length * 8 - bits.position) != 0) throw invalid();
        String script = new String(output, 0, used);
        if (!script.startsWith("[Script Info]", initial == '\uFEFF' ? 1 : 0) || script.indexOf('\0') >= 0) throw invalid();
        // getBytes would silently replace an unpaired UTF-16 surrogate.
        for (int i = 0; i < used; i++) {
            if (Character.isSurrogate(output[i])
                    && (i + 1 == used || !Character.isSurrogatePair(output[i], output[i + 1]))) throw invalid();
            if (Character.isHighSurrogate(output[i])) i++;
        }
        byte[] utf8 = script.getBytes(StandardCharsets.UTF_8);
        if (utf8.length > TimedCaptionCues.MAX_BYTES) throw invalid();
        return new NekoCapAssData(utf8, shortened);
    }

    private static IOException invalid() {
        return new IOException("Invalid or oversized NekoCap ASS data");
    }

    private static final class Bits {
        private final byte[] bytes;
        private int position;
        Bits(byte[] bytes) { this.bytes = bytes; }

        int read(int count) throws IOException {
            if (position + count > bytes.length * 8) throw invalid();
            int value = 0;
            for (int bit = 0; bit < count; bit++, position++) {
                value |= ((bytes[position >>> 3] >>> (7 - (position & 7))) & 1) << bit;
            }
            return value;
        }
    }
}
