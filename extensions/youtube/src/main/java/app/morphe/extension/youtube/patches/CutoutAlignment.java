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
    private static final int CAMERA_MARGIN = 18;

    private CutoutAlignment() {
    }

    static boolean hasFoldCamera(@Nullable String manufacturer, @Nullable String model,
                                 int displayId, int width, int height, int rotation) {
        return "samsung".equalsIgnoreCase(manufacturer) && model != null && model.startsWith("SM-F976")
                && displayId == Display.DEFAULT_DISPLAY && width == 2504 && height == 2256
                && (rotation == Surface.ROTATION_90 || rotation == Surface.ROTATION_270);
    }

    // Galaxy Z Fold8 Ultra portrait udcCutout (1665, 22)-(1747, 104), measured by
    // Cistoran in https://github.com/MorpheApp/morphe-patches/pull/2332.
    static float foldOffset(int rotation, float left, float top, float right, float bottom, float space) {
        final boolean reverse = rotation == Surface.ROTATION_270;
        final int cameraLeft = reverse ? 2504 - 104 : 22;
        final int cameraRight = reverse ? 2504 - 22 : 104;
        final int cameraTop = reverse ? 1665 : 2256 - 1747;
        final int cameraBottom = reverse ? 1747 : 2256 - 1665;
        if (left >= cameraRight || right <= cameraLeft || top >= cameraBottom || bottom <= cameraTop) {
            return 0;
        }
        // Only add the margin if the picture actually covers the camera.
        final float overlap = reverse ? bottom - cameraTop : cameraBottom - top;
        if (overlap > space) {
            return 0;
        }
        final float shift = Math.min(space, overlap + CAMERA_MARGIN);
        return reverse ? -shift : shift;
    }

    static float fallback(int pixels, int rotation, int width, int height, float top, float bottom, float space) {
        if (pixels == 0 || width <= height || space <= 0) {
            return 0;
        }
        // The calibration is the shift from a centered 16:9 picture to the desired clear edge.
        final boolean reverse = rotation == Surface.ROTATION_180 || rotation == Surface.ROTATION_270;
        final boolean moveDown = (pixels > 0) != reverse;
        final int referenceBar = Math.max(0, Math.round((height - width * 9f / 16) / 2));
        final float currentBar = moveDown ? top : height - bottom;
        final float required = Math.abs((float) pixels) + referenceBar - currentBar;
        final float shift = Math.max(0, Math.min(space, required));
        return moveDown ? shift : -shift;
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
