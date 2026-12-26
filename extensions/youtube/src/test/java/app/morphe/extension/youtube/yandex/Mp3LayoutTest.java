/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.yandex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public class Mp3LayoutTest {
    /**
     * 45 bytes of tags, then a frame of 128 kbit/s, 24 kHz mono with an Info tag.
     */
    private static final String TRACK_HEAD = "49443304000000000023545353450000000f0000034c61766635382e32392e3130300000000000000000000000fff3c4c0000000000000000000496e666f0000000f000044870066cc00000205080a0d0f1214171a1c1e212427292b2e313336383b3d404345474a4d4f525457595c5f626366696c6e7173";
    private static final int TRACK_BYTES = 6736941;
    private static final int TAG_BYTES = 45;
    private static final int FRAME_BYTES = 384;
    private static final int SIDE_INFORMATION_BYTES = 9;

    private static byte[] trackHead() {
        byte[] head = new byte[TRACK_HEAD.length() / 2];
        for (int i = 0; i < head.length; i++) {
            head[i] = (byte) Integer.parseInt(TRACK_HEAD.substring(2 * i, 2 * i + 2), 16);
        }
        return head;
    }

    private static byte[] withTag(byte[] head, String tag) {
        System.arraycopy(tag.getBytes(StandardCharsets.US_ASCII), 0, head,
                TAG_BYTES + 4 + SIDE_INFORMATION_BYTES, tag.length());
        return head;
    }

    @Test
    public void hidesInfoFrame() {
        Mp3Layout layout = Mp3Layout.parse(trackHead());
        assertEquals(TAG_BYTES + FRAME_BYTES, layout.audioOffset());
        assertEquals(16_000, layout.bytesPerSecond());
        assertEquals(420_961, layout.durationMs(TRACK_BYTES), 100);
    }

    @Test
    public void keepsFirstFrameWithoutInfo() {
        assertEquals(TAG_BYTES, Mp3Layout.parse(withTag(trackHead(), "\0\0\0\0")).audioOffset());
    }

    @Test
    public void readsTrackWithoutId3() {
        byte[] head = trackHead();
        assertEquals(FRAME_BYTES, Mp3Layout.parse(Arrays.copyOfRange(head, TAG_BYTES, head.length)).audioOffset());
    }

    @Test
    public void rejectsOtherFormats() {
        assertThrows(IllegalArgumentException.class, () -> Mp3Layout.parse(withTag(trackHead(), "Xing")));
        assertThrows(IllegalArgumentException.class, () -> Mp3Layout.parse(new byte[64]));
        assertThrows(IllegalArgumentException.class, () -> Mp3Layout.parse(new byte[0]));
    }
}
