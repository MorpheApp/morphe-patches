/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7165
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.graphics.Rect;
import android.view.Display;
import android.view.Surface;

import androidx.annotation.Nullable;

import java.util.List;

final class CutoutAlignment {
    private static final int FOLD8_ULTRA_OFFSET = 185;

    private CutoutAlignment() {
    }

    static int defaultOffset(@Nullable String manufacturer, @Nullable String model) {
        return "samsung".equalsIgnoreCase(manufacturer) && model != null && model.startsWith("SM-F976")
                ? FOLD8_ULTRA_OFFSET : 0;
    }

    // The Fold8 Ultra preset was measured on the unfolded display at its native resolution.
    static int effectiveOffset(int pixels, int preset, int displayId, int width, int height) {
        if (preset == FOLD8_ULTRA_OFFSET && pixels == preset
                && (displayId != Display.DEFAULT_DISPLAY || width != 2504 || height != 2256)) {
            return 0;
        }
        return pixels;
    }

    static float fallback(int pixels, int rotation, int width, int height, float space) {
        if (width <= height || space <= 0) {
            return 0;
        }
        final float shift = Math.max(-space, Math.min(space, pixels));
        return rotation == Surface.ROTATION_180 || rotation == Surface.ROTATION_270 ? -shift : shift;
    }

    /** Find the nearest clear position within the same limits as manual alignment. */
    static float offset(float left, float top, float right, float bottom, float space, List<Rect> cutouts) {
        float up = 0;
        float down = 0;
        // Each horizontally overlapping cutout excludes an open interval of translations.
        // Recheck earlier intervals if another cutout pushes the video into them.
        boolean changed;
        do {
            changed = false;
            for (Rect rect : cutouts) {
                if (rect.left >= right || rect.right <= left) {
                    continue;
                }
                final float above = rect.top - bottom;
                final float below = rect.bottom - top;
                if (above < up && up < below) {
                    up = above;
                    changed = true;
                }
                if (above < down && down < below) {
                    down = below;
                    changed = true;
                }
            }
        } while (changed && (-up <= space || down <= space));

        final float nearest = -up < down ? up : down;
        return Math.abs(nearest) <= space ? nearest : 0;
    }
}
