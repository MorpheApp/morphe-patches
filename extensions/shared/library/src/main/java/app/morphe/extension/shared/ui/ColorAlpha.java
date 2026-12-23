/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui;

import androidx.annotation.ColorInt;

import app.morphe.extension.shared.Utils;

/**
 * Changes how transparent a color is, with values from 0 (transparent) to 1.
 * Values outside of this range are limited to it.
 */
public final class ColorAlpha {

    private ColorAlpha() {
    }

    /**
     * @return The color with the opacity, no matter how transparent the color was.
     */
    @ColorInt
    public static int withOpacity(@ColorInt int color, float opacity) {
        return Utils.withAlpha(color, Math.round(limit(opacity) * 255));
    }

    /**
     * @return The color with a part of the alpha it has.
     */
    @ColorInt
    public static int scaleAlpha(@ColorInt int color, float factor) {
        return Utils.withAlpha(color, Math.round((color >>> 24) * limit(factor)));
    }

    private static float limit(float value) {
        return Math.max(0, Math.min(1, value));
    }
}
