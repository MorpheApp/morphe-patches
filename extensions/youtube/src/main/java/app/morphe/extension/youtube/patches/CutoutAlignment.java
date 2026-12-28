/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7165
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.view.Surface;

import androidx.annotation.Nullable;

import java.util.List;

import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy.Bounds;

/**
 * Calculates how far to move the fullscreen video, so the camera does not cover it.
 * All bounds are in the window, and a negative distance moves the video up.
 */
final class CutoutAlignment {

    /**
     * Camera of a display for which Android does not report a cutout.
     *
     * @param model  Start of the model name, without the suffix of the region.
     * @param width  Width of the display in its natural orientation.
     * @param height Height of the display in its natural orientation.
     * @param bounds Bounds of the camera in the natural orientation.
     */
    record MeasuredCamera(String model, int width, int height, Bounds bounds) {

        private static final List<MeasuredCamera> CAMERAS = List.of(
                // Inner display of the Galaxy Z Fold8 Ultra. Measured by Cistoran in
                // https://github.com/MorpheApp/morphe-patches/pull/2332
                new MeasuredCamera("SM-F976", 2256, 2504, new Bounds(1665, 22, 1747, 104))
        );

        @Nullable
        static MeasuredCamera find(String model) {
            for (MeasuredCamera camera : CAMERAS) {
                if (model.startsWith(camera.model)) {
                    return camera;
                }
            }
            return null;
        }

        /**
         * @return If the window has the size of the display in either orientation. Otherwise it is on
         *         another display, or the resolution was changed. While the screen turns, the size
         *         and the rotation do not change at the same time, so they are not compared.
         */
        boolean isDisplaySize(int windowWidth, int windowHeight) {
            return (windowWidth == width && windowHeight == height)
                    || (windowWidth == height && windowHeight == width);
        }

        /**
         * @return The bounds of the camera in the rotated display.
         */
        Bounds getBounds(int rotation) {
            return switch (rotation) {
                case Surface.ROTATION_90 -> new Bounds(
                        bounds.top(), width - bounds.right(), bounds.bottom(), width - bounds.left());
                case Surface.ROTATION_180 -> new Bounds(
                        width - bounds.right(), height - bounds.bottom(), width - bounds.left(), height - bounds.top());
                case Surface.ROTATION_270 -> new Bounds(
                        height - bounds.bottom(), bounds.left(), height - bounds.top(), bounds.right());
                default -> bounds;
            };
        }
    }

    private CutoutAlignment() {
    }

    /**
     * @param video  The centered video.
     * @param space  How far the video can move up or down.
     * @param margin Extra distance to the cutout if the video has to move, as far as the space allows.
     * @return The smallest distance that moves the video clear of all cutouts,
     *         or 0 if it is already clear or if there is not enough space.
     */
    static float getOffset(Bounds video, float space, List<Bounds> cutouts, float margin) {
        float up = 0;
        float down = 0;
        // The video can move away from one cutout and onto another, so check all of them again after a move.
        boolean moved;
        do {
            moved = false;
            for (Bounds cutout : cutouts) {
                if (cutout.left() >= video.right() || cutout.right() <= video.left()) {
                    continue;
                }
                final float upToClear = video.bottom() - cutout.top();
                final float downToClear = cutout.bottom() - video.top();
                if (up < upToClear && -up < downToClear) {
                    up = upToClear;
                    moved = true;
                }
                if (down < downToClear && -down < upToClear) {
                    down = downToClear;
                    moved = true;
                }
            }
        } while (moved);

        final float distance = Math.min(up, down);
        if (distance == 0 || distance > space) {
            return 0;
        }
        final float offset = Math.min(space, distance + margin);
        return up < down ? -offset : offset;
    }

    /**
     * @param customOffset Offset of a centered 16:9 video in landscape. The sign is for the rotations 0 and 90.
     * @param video        The centered video, which can have another aspect ratio.
     * @param space        How far the video can move up or down.
     */
    static float getCustomOffset(int customOffset, int rotation, int windowWidth, int windowHeight,
                                 Bounds video, float space) {
        if (windowWidth <= windowHeight) {
            return 0;
        }

        // The camera is on the opposite side after a half turn.
        final boolean halfTurn = rotation == Surface.ROTATION_180 || rotation == Surface.ROTATION_270;
        final boolean down = customOffset > 0 != halfTurn;
        // The edge of the video next to the camera ends up at the same place for all aspect ratios.
        final float bar16x9 = Math.max(0, (windowHeight - windowWidth * 9 / 16f) / 2);
        final float bar = down ? video.top() : windowHeight - video.bottom();
        final float offset = Math.max(0, Math.min(space, bar16x9 + Math.abs((float) customOffset) - bar));
        return down ? offset : -offset;
    }
}
