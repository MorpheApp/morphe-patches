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
 * reordered B-frame streams (AVC/HEVC). Entries are kept in a ring buffer, so appending and
 * removing in order moves no entries, and no frame allocates.
 */
final class CodedFrameQueue {
    /** A power of two, so a position in the ring is a bit mask away. */
    static final int CAPACITY = 64;
    private static final int MASK = CAPACITY - 1;
    /** A key frame that differs less than this share from the last still key frame is the same picture. */
    static final float STILL_KEY_SIZE_SHARE = 1f / 16f;

    // A ring buffer: entry i is at (head + i) & MASK.
    private final long[] pts = new long[CAPACITY];
    private final boolean[] cuts = new boolean[CAPACITY];
    private final int[] sizes = new int[CAPACITY];
    private int head;
    private int count;

    /** Last dequeued cut flag and size, avoiding per-frame result object allocation. */
    boolean lastCut;
    int lastSize;

    void enqueue(long presentationTimeUs, boolean cut, int size) {
        if (count == CAPACITY) {
            // Evict the oldest (smallest PTS) entry so a decoder releasing unseen buffers never stalls.
            head = (head + 1) & MASK;
            count--;
        }
        int insertAt = count;
        // Monotonic PTS appends without moving anything. B-frames move at most the reorder depth (2-4 entries).
        while (insertAt > 0) {
            final int before = (head + insertAt - 1) & MASK;
            if (pts[before] <= presentationTimeUs) break;
            final int at = (head + insertAt) & MASK;
            pts[at] = pts[before];
            cuts[at] = cuts[before];
            sizes[at] = sizes[before];
            insertAt--;
        }
        final int at = (head + insertAt) & MASK;
        pts[at] = presentationTimeUs;
        cuts[at] = cut;
        sizes[at] = size;
        count++;
    }

    /**
     * Removes the earliest-PTS frame matching the next output frame released by the decoder.
     *
     * @return True if an entry was dequeued into {@link #lastCut} and {@link #lastSize}.
     */
    boolean dequeue() {
        if (count == 0) return false;
        lastCut = cuts[head];
        lastSize = sizes[head];
        head = (head + 1) & MASK;
        count--;
        return true;
    }

    void clear() {
        head = 0;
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
