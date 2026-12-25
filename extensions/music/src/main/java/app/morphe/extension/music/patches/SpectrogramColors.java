/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7062
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.graphics.Color;

import androidx.annotation.ColorInt;

/**
 * Colors of the picture, from quiet to loud.
 */
public enum SpectrogramColors {
    FIRE(0xFF000000, 0xFF3C0A64, 0xFFA51E64, 0xFFF56E14, 0xFFFFF5A0),
    GRAY(0xFF000000, 0xFFFFFFFF),
    BLUE_YELLOW(0xFF1464DC, 0xFF00B9C8, 0xFF6ECD64, 0xFFFFC32D, 0xFFFFFA3C);

    @ColorInt
    private final int[] stops;

    SpectrogramColors(@ColorInt int... stops) {
        this.stops = stops;
    }

    /**
     * @param loudness 0 for silence, up to 1.
     */
    @ColorInt
    int getColor(float loudness) {
        final float position = loudness * (stops.length - 1);
        final int stop = Math.min((int) position, stops.length - 2);
        final float fraction = position - stop;
        @ColorInt final int from = stops[stop];
        @ColorInt final int to = stops[stop + 1];
        return Color.rgb(
                mix(Color.red(from), Color.red(to), fraction),
                mix(Color.green(from), Color.green(to), fraction),
                mix(Color.blue(from), Color.blue(to), fraction)
        );
    }

    private static int mix(int from, int to, float fraction) {
        return Math.round(from + (to - from) * fraction);
    }
}
