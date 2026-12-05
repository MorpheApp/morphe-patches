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
final class NekoCapAssData {
    private static final int LIMIT = TimedCaptionCues.MAX_BYTES / 2;
    private static final int DICTIONARY_LIMIT = 1 << 16;

    private NekoCapAssData() {}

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
    static byte[] decode(byte[] data) throws IOException {
        if (data.length == 0 || data.length > TimedCaptionCues.MAX_BYTES) throw invalid();
        Bits bits = new Bits(data);
        int first = bits.read(2);
        if (first > 1) throw invalid();
        int[] parent = new int[DICTIONARY_LIMIT];
        char[] suffix = new char[DICTIONARY_LIMIT];
        int[] length = new int[DICTIONARY_LIMIT];
        char[] output = new char[LIMIT];

        suffix[3] = (char) bits.read(first == 0 ? 8 : 16);
        length[3] = 1;
        output[0] = suffix[3];
        int used = 1, next = 4, previous = 3, width = 3, remaining = 4;
        while (true) {
            int code = bits.read(width);
            if (code == 2) break;
            if (next >= DICTIONARY_LIMIT - 1) throw invalid();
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
            if (size <= 0 || (long) used + size + (implicit ? 1 : 0) > LIMIT) throw invalid();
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
        String script = new String(output, 0, used);
        String header = script.startsWith("\uFEFF") ? script.substring(1) : script;
        if (!header.startsWith("[Script Info]") || script.indexOf('\0') >= 0) throw invalid();
        byte[] utf8 = script.getBytes(StandardCharsets.UTF_8);
        if (utf8.length > TimedCaptionCues.MAX_BYTES) throw invalid();
        return utf8;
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
