/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7235
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.cast;

/**
 * Lowest video quality offered to the Cast device when available within the maximum quality.
 */
public enum CastMinimumQuality {
    NONE(0),
    P360(360),
    P480(480),
    P720(720),
    P1080(1080),
    P1440(1440),
    P2160(2160);

    public final int minHeight;

    CastMinimumQuality(int minHeight) {
        this.minHeight = minHeight;
    }
}
