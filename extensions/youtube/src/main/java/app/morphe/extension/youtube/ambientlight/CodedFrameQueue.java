/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6095
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.ambientlight;

/**
 * Bounded presentation-time-ordered queue of coded video frames waiting inside a MediaCodec decoder.
 * <p>
 * Hardware decoders for AVC/HEVC receive B-frames out of presentation order and emit output buffers
 * in strictly increasing presentation timestamp (PTS) order. Ordering queued entries by PTS keeps
 * key-frame flags aligned with released output buffers for both monotonic streams (VP9/AV1) and
 * reordered B-frame streams (AVC/HEVC), with O(1) append in the monotonic fast path and zero
 * heap allocations per frame.
 */
final class CodedFrameQueue {
    static final int CAPACITY = 64;
    /** A key frame that differs less than this share from the last still key frame is the same picture. */
    static final float STILL_KEY_SIZE_SHARE = 1f / 16f;

    private final long[] pts = new long[CAPACITY];
    private final boolean[] cuts = new boolean[CAPACITY];
    private final int[] sizes = new int[CAPACITY];
    private int count;

    /** Last dequeued cut flag and size, avoiding per-frame result object allocation. */
    boolean lastCut;
    int lastSize;

    void enqueue(long presentationTimeUs, boolean cut, int size) {
        if (count == CAPACITY) {
            // Evict the oldest (smallest PTS) entry so a decoder releasing unseen buffers never stalls.
            System.arraycopy(pts, 1, pts, 0, CAPACITY - 1);
            System.arraycopy(cuts, 1, cuts, 0, CAPACITY - 1);
            System.arraycopy(sizes, 1, sizes, 0, CAPACITY - 1);
            count--;
        }
        int insertAt = count;
        // Fast path: monotonic PTS appends in O(1); B-frames shift at most the reorder depth (2-4 items).
        while (insertAt > 0 && pts[insertAt - 1] > presentationTimeUs) {
            pts[insertAt] = pts[insertAt - 1];
            cuts[insertAt] = cuts[insertAt - 1];
            sizes[insertAt] = sizes[insertAt - 1];
            insertAt--;
        }
        pts[insertAt] = presentationTimeUs;
        cuts[insertAt] = cut;
        sizes[insertAt] = size;
        count++;
    }

    /**
     * Removes the earliest-PTS frame matching the next output frame released by the decoder.
     *
     * @return True if an entry was dequeued into {@link #lastCut} and {@link #lastSize}.
     */
    boolean dequeue() {
        if (count == 0) return false;
        lastCut = cuts[0];
        lastSize = sizes[0];
        count--;
        if (count > 0) {
            System.arraycopy(pts, 1, pts, 0, count);
            System.arraycopy(cuts, 1, cuts, 0, count);
            System.arraycopy(sizes, 1, sizes, 0, count);
        }
        return true;
    }

    void clear() {
        count = 0;
    }

    int size() {
        return count;
    }

    /**
     * @return True if a key frame has nearly the same byte size as a previous key frame whose
     *         capture found an unchanged picture (as on static music videos).
     */
    static boolean isRepeatedStillKey(int frameSize, int stillKeySize) {
        return stillKeySize > 0 && Math.abs(frameSize - stillKeySize) <= stillKeySize * STILL_KEY_SIZE_SHARE;
    }
}
