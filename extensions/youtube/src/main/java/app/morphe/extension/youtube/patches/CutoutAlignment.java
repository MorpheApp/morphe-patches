/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7165
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.graphics.Rect;
import android.view.Surface;

import java.util.List;

final class CutoutAlignment {
    private CutoutAlignment() {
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
