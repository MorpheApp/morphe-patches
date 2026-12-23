/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui;

import androidx.annotation.ColorInt;

public final class ColorMix {

    private ColorMix() {
    }

    /**
     * @param fraction The share of the second color, from 0 to 1.
     * @return The color between the two colors, with an alpha between theirs.
     */
    @ColorInt
    public static int mix(@ColorInt int from, @ColorInt int to, float fraction) {
        if (fraction >= 1) return to;
        if (fraction <= 0) return from;
        return (mixChannel(from >>> 24, to >>> 24, fraction) << 24)
                | (mixChannel(from >>> 16, to >>> 16, fraction) << 16)
                | (mixChannel(from >>> 8, to >>> 8, fraction) << 8)
                | mixChannel(from, to, fraction);
    }

    private static int mixChannel(int from, int to, float fraction) {
        from &= 0xFF;
        return Math.round(from + ((to & 0xFF) - from) * fraction);
    }
}
