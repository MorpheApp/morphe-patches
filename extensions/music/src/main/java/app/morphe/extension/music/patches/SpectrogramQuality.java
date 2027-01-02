/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7062
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

/**
 * How exact the picture shows pitches. A longer window tells pitches apart better, and blurs time more.
 */
public enum SpectrogramQuality {
    LOW(1024),
    MEDIUM(2048),
    HIGH(4096),
    MAXIMUM(8192);

    /** Samples to analyze for each column, a power of two. */
    final int windowSize;

    SpectrogramQuality(int windowSize) {
        this.windowSize = windowSize;
    }
}
