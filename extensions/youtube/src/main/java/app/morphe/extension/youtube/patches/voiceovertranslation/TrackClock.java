/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.voiceovertranslation;

/**
 * Keeps a track at the position of the video. A small distance is closed with a slightly changed speed,
 * which is not heard, and only a large distance with a seek.
 */
final class TrackClock {

    static final long SEEK_DISTANCE_MS = 800;
    static final long ADJUST_DISTANCE_MS = 140;
    static final long ALIGNED_DISTANCE_MS = 35;
    private static final float ADJUSTMENT = 0.06f;
    private static final int SAMPLES = 3;

    private final long[] samples = new long[SAMPLES];
    private int sampleCount;
    private float adjustment = 1;

    void reset() {
        sampleCount = 0;
        adjustment = 1;
    }

    /**
     * @param distanceMs How far the track is ahead of the video.
     * @return If the track must seek to the video.
     */
    boolean add(long distanceMs) {
        samples[sampleCount++ % SAMPLES] = distanceMs;
        if (sampleCount < SAMPLES) {
            return false;
        }
        final long distance = median(samples[0], samples[1], samples[2]);
        final long absolute = Math.abs(distance);
        if (absolute >= SEEK_DISTANCE_MS) {
            reset();
            return true;
        }
        final boolean passed = (distance > 0) == (adjustment > 1);
        if (absolute >= ADJUST_DISTANCE_MS) {
            adjustment = distance > 0 ? 1 - ADJUSTMENT : 1 + ADJUSTMENT;
        } else if (absolute <= ALIGNED_DISTANCE_MS || passed) {
            adjustment = 1;
        }
        return false;
    }

    float getAdjustment() {
        return adjustment;
    }

    private static long median(long a, long b, long c) {
        return Math.max(Math.min(a, b), Math.min(Math.max(a, b), c));
    }
}
