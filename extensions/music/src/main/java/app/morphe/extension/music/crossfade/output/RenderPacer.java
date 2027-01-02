/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.output;

/** whether the output waits with its next block for a stream short of frames */
public final class RenderPacer {
    private final long spareFrames, longestMs;
    private long since = -1;
    private boolean gaveUp;

    public RenderPacer(long spareFrames, long longestMs) {
        this.spareFrames = spareFrames;
        this.longestMs = longestMs;
    }

    public boolean waits(boolean isShort, boolean begun, long aheadFrames, long nowMs) {
        if (!isShort) {
            since = -1;
            gaveUp = false;
            return false;
        }
        if (since < 0) since = nowMs;
        if (nowMs - since >= longestMs) gaveUp = true;
        return !gaveUp && (!begun || aheadFrames > spareFrames);
    }
}
