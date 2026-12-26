/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.yandex;

/**
 * The tracks of Yandex have a constant bitrate, but begin with an Info frame. Android seeks with the coarse table
 * of that frame if it sees it, and is then off by many seconds in a long video. Without the frame it calculates
 * the position from the bitrate, which is exact.
 */
record Mp3Layout(int audioOffset, int bytesPerSecond) {

    static final int HEAD_BYTES = 16 * 1024;

    private static final int ID3_HEADER_BYTES = 10;
    private static final int FRAME_HEADER_BYTES = 4;
    private static final int LAYER_III = 1;
    private static final int VERSION_1 = 3;
    private static final int VERSION_2 = 2;
    private static final int CHANNEL_MODE_MONO = 3;

    private static final int[] VERSION_1_KILOBITS = {0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320};
    private static final int[] VERSION_2_KILOBITS = {0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160};
    private static final int[] VERSION_1_SAMPLE_RATES = {44_100, 48_000, 32_000};

    /**
     * @throws IllegalArgumentException If it is not an MP3 track with a constant bitrate.
     */
    static Mp3Layout parse(byte[] head) {
        final int first = skipId3(head);
        if (first + FRAME_HEADER_BYTES > head.length) {
            throw new IllegalArgumentException("No frame");
        }
        final int header = readInt(head, first);
        final int version = header >>> 19 & 3;
        final int bitrateIndex = header >>> 12 & 15;
        final int sampleRateIndex = header >>> 10 & 3;
        if (header >>> 21 != 0x7FF || (header >>> 17 & 3) != LAYER_III
                || (version != VERSION_1 && version != VERSION_2)
                || bitrateIndex == 0 || bitrateIndex == 15 || sampleRateIndex == 3) {
            throw new IllegalArgumentException("Not an MP3 frame: " + Integer.toHexString(header));
        }

        final boolean version1 = version == VERSION_1;
        final int bitrate = 1000 * (version1 ? VERSION_1_KILOBITS : VERSION_2_KILOBITS)[bitrateIndex];
        final int sampleRate = VERSION_1_SAMPLE_RATES[sampleRateIndex] / (version1 ? 1 : 2);
        final int samplesPerFrame = version1 ? 1152 : 576;
        final int padding = header >>> 9 & 1;
        final int frameBytes = samplesPerFrame / 8 * bitrate / sampleRate + padding;

        // The tag is after the side information.
        final boolean mono = (header >>> 6 & 3) == CHANNEL_MODE_MONO;
        final int sideInformationBytes = version1 ? (mono ? 17 : 32) : (mono ? 9 : 17);
        final int tag = first + FRAME_HEADER_BYTES + sideInformationBytes;
        if (startsWith(head, tag, "Xing")) {
            throw new IllegalArgumentException("Variable bitrate");
        }
        final int offset = startsWith(head, tag, "Info") ? first + frameBytes : first;
        return new Mp3Layout(offset, bitrate / 8);
    }

    long durationMs(long trackBytes) {
        return Math.max(0, trackBytes - audioOffset) * 1000 / bytesPerSecond;
    }

    private static int skipId3(byte[] head) {
        if (head.length < ID3_HEADER_BYTES || !startsWith(head, 0, "ID3")) {
            return 0;
        }
        return ID3_HEADER_BYTES + (head[6] << 21 | head[7] << 14 | head[8] << 7 | head[9]);
    }

    private static boolean startsWith(byte[] data, int offset, String text) {
        if (offset + text.length() > data.length) {
            return false;
        }
        for (int i = 0, length = text.length(); i < length; i++) {
            if (data[offset + i] != text.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private static int readInt(byte[] data, int offset) {
        return (data[offset] & 0xFF) << 24 | (data[offset + 1] & 0xFF) << 16
                | (data[offset + 2] & 0xFF) << 8 | data[offset + 3] & 0xFF;
    }
}
