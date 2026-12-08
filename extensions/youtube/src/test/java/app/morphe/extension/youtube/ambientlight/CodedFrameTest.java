/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.ambientlight;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.ByteBuffer;

public class CodedFrameTest {
    private static ByteBuffer buf(int... bytes) {
        byte[] raw = new byte[bytes.length];
        for (int i = 0; i < bytes.length; i++) raw[i] = (byte) bytes[i];
        return ByteBuffer.wrap(raw);
    }

    @Test
    public void vp9KeyAndInterFrames() {
        // Profile 0: marker=10, profile=00, show_existing=0, frame_type=0 (key) -> 0x80 0x00
        assertEquals(CodedFrame.KEY, CodedFrame.kind("video/x-vnd.on2.vp9", buf(0x80, 0x00), 0, 2));
        // frame_type=1 (inter) -> bit 10 set -> 0x84 0x00
        assertEquals(CodedFrame.OTHER, CodedFrame.kind("video/x-vnd.on2.vp9", buf(0x84, 0x00), 0, 2));
        // show_existing_frame=1 -> bit 11 set -> 0x88 0x00
        assertEquals(CodedFrame.OTHER, CodedFrame.kind("video/x-vnd.on2.vp9", buf(0x88, 0x00), 0, 2));
        // Bad marker -> UNKNOWN
        assertEquals(CodedFrame.UNKNOWN, CodedFrame.kind("video/x-vnd.on2.vp9", buf(0x00, 0x00), 0, 2));
    }

    @Test
    public void av1SequenceHeaderKeyAndInterFrames() {
        // OBU type 1 (sequence header), has_size=1 -> (1<<3)|2 = 0x0A, size=1, payload=0
        assertEquals(CodedFrame.KEY, CodedFrame.kind("video/av01", buf(0x0A, 0x01, 0x00), 0, 3));
        // OBU type 6 (frame), has_size=1 -> 0x32, size=2, show_existing=0 & frame_type=00 (key) -> 0x00
        assertEquals(CodedFrame.KEY, CodedFrame.kind("video/av01", buf(0x32, 0x02, 0x00, 0x00), 0, 4));
        // OBU type 6 (frame), frame_type=01 (inter) -> 0x20
        assertEquals(CodedFrame.OTHER, CodedFrame.kind("video/av01", buf(0x32, 0x02, 0x20, 0x00), 0, 4));
    }

    @Test
    public void avcAnnexBAndAvccIdrDetection() {
        // Annex-B: AUD (9) + SPS (7) + PPS (8) + IDR (5)
        ByteBuffer idr = buf(
                0x00, 0x00, 0x00, 0x01, 0x09, 0x10,
                0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0x00, 0x1E,
                0x00, 0x00, 0x00, 0x01, 0x68, 0xCE, 0x38, 0x80,
                0x00, 0x00, 0x01, 0x65, 0x88, 0x84
        );
        assertEquals(CodedFrame.KEY, CodedFrame.kind("video/avc", idr, 0, idr.limit()));

        // Annex-B non-IDR slice (type 1)
        ByteBuffer pFrame = buf(0x00, 0x00, 0x00, 0x01, 0x41, 0x9A, 0x24);
        assertEquals(CodedFrame.OTHER, CodedFrame.kind("video/avc", pFrame, 0, pFrame.limit()));

        // AVCC length-prefixed IDR (len=3, nal=0x65)
        ByteBuffer avccIdr = buf(0x00, 0x00, 0x00, 0x03, 0x65, 0x88, 0x84);
        assertEquals(CodedFrame.KEY, CodedFrame.kind("video/avc", avccIdr, 0, avccIdr.limit()));

        // AVCC length-prefixed non-IDR (len=3, nal=0x41)
        ByteBuffer avccInter = buf(0x00, 0x00, 0x00, 0x03, 0x41, 0x9A, 0x24);
        assertEquals(CodedFrame.OTHER, CodedFrame.kind("video/avc", avccInter, 0, avccInter.limit()));
    }

    @Test
    public void hevcAnnexBIrapAndTrailDetection() {
        // VPS(32=0x40), SPS(33=0x42), IDR_W_RADL(19 -> 19<<1 = 0x26)
        ByteBuffer idr = buf(
                0x00, 0x00, 0x00, 0x01, 0x40, 0x01,
                0x00, 0x00, 0x01, 0x26, 0x01, 0xAF
        );
        assertEquals(CodedFrame.KEY, CodedFrame.kind("video/hevc", idr, 0, idr.limit()));

        // TRAIL_R (type 1 -> 1<<1 = 0x02)
        ByteBuffer trail = buf(0x00, 0x00, 0x00, 0x01, 0x02, 0x01, 0xAA);
        assertEquals(CodedFrame.OTHER, CodedFrame.kind("video/hevc", trail, 0, trail.limit()));
    }

    @Test
    public void queueReordersAvcBFramesIntoDisplayOrder() {
        CodedFrameQueue queue = new CodedFrameQueue();
        // Decode order: I(0), P(3000), B(1000), B(2000), I(4000)
        queue.enqueue(0, true, 50_000);
        queue.enqueue(3_000, false, 12_000);
        queue.enqueue(1_000, false, 4_000);
        queue.enqueue(2_000, false, 4_500);
        queue.enqueue(4_000, true, 60_000);

        assertEquals(5, queue.size());
        assertTrue(queue.dequeue());
        assertTrue(queue.lastCut);
        assertEquals(50_000, queue.lastSize);

        assertTrue(queue.dequeue());
        assertFalse(queue.lastCut);
        assertEquals(4_000, queue.lastSize);

        assertTrue(queue.dequeue());
        assertFalse(queue.lastCut);
        assertEquals(4_500, queue.lastSize);

        assertTrue(queue.dequeue());
        assertFalse(queue.lastCut);
        assertEquals(12_000, queue.lastSize);

        assertTrue(queue.dequeue());
        assertTrue(queue.lastCut);
        assertEquals(60_000, queue.lastSize);

        assertFalse(queue.dequeue());
    }

    @Test
    public void queueReordersAcrossTheRingEnd() {
        CodedFrameQueue queue = new CodedFrameQueue();
        // Move the start of the ring near its end.
        for (int i = 0; i < CodedFrameQueue.CAPACITY - 2; i++) {
            queue.enqueue(i, false, 0);
            assertTrue(queue.dequeue());
        }
        // Decode order: I(0), P(3000), B(1000), B(2000)
        queue.enqueue(0, true, 1);
        queue.enqueue(3_000, false, 4);
        queue.enqueue(1_000, false, 2);
        queue.enqueue(2_000, false, 3);
        for (int expected = 1; expected <= 4; expected++) {
            assertTrue(queue.dequeue());
            assertEquals(expected, queue.lastSize);
        }
        assertFalse(queue.dequeue());
    }

    @Test
    public void queueFlushAndOverflowSafety() {
        CodedFrameQueue queue = new CodedFrameQueue();
        for (int i = 0; i < CodedFrameQueue.CAPACITY + 10; i++) {
            queue.enqueue(i * 1000L, i == CodedFrameQueue.CAPACITY + 9, i);
        }
        assertEquals(CodedFrameQueue.CAPACITY, queue.size());
        // Oldest 10 were evicted; next dequeued is index 10.
        assertTrue(queue.dequeue());
        assertEquals(10, queue.lastSize);

        queue.clear();
        assertEquals(0, queue.size());
        assertFalse(queue.dequeue());
    }

    @Test
    public void stillKeyFrameDeduplicationWithinOneSixteenth() {
        assertTrue(CodedFrameQueue.isRepeatedStillKey(400_000, 408_000));
        assertFalse(CodedFrameQueue.isRepeatedStillKey(300_000, 408_000));
        assertFalse(CodedFrameQueue.isRepeatedStillKey(400_000, 0));
    }
}
