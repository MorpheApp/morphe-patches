/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.ui;

import androidx.annotation.ColorInt;

public final class ColorLuma {

    private ColorLuma() {
    }

    /**
     * @return Rec. 601 luma of a color from 0 to 255, which weights a channel the way the eye
     *         responds to it. The alpha of the color is ignored.
     */
    public static int of(@ColorInt int color) {
        return (299 * ((color >> 16) & 0xFF)
                + 587 * ((color >> 8) & 0xFF)
                + 114 * (color & 0xFF)) / 1000;
    }
}
