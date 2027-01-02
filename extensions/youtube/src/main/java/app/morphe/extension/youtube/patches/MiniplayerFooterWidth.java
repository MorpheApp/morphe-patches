/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7303
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

/**
 * Width of a miniplayer that has its controls in a footer below a 16:9 video.
 */
public final class MiniplayerFooterWidth {
    public static final int MIN_DP = 170;
    /**
     * Not limited to the current window, as the size is also used on a tablet, an unfolded device,
     * or once the app leaves split screen. {@link #resolve} fits it into the window.
     */
    public static final int MAX_DP = 1000;

    private MiniplayerFooterWidth() {
    }

    /**
     * Resizes the player with a finger that is put down in a corner. The corner and the width it starts with
     * are kept for the whole drag, as the player is centered and moves under the finger.
     */
    static final class CornerDrag {
        private int horizontal;
        private int vertical;
        private int startWidth;
        private boolean dragging;

        /**
         * @param x       Where the finger is put down, in the area with the corners.
         * @param radius  How far a corner reaches into the area.
         * @param widthPx The current width of the player.
         */
        void begin(float x, float y, int width, int height, int radius, int widthPx) {
            reset();
            if (widthPx <= 0 || x < 0 || y < 0 || x >= width || y >= height) return;
            final int edge = Math.min(radius, Math.min(width, height) / 2);
            if (Math.min(x, width - x) > edge || Math.min(y, height - y) > edge) return;
            horizontal = x < width / 2f ? -1 : 1;
            vertical = y < height / 2f ? -1 : 1;
            startWidth = widthPx;
        }

        /**
         * @return The new width of the player, or zero if this is a tap, or a swipe that is not from a corner.
         */
        int width(float dx, float dy, int slop) {
            if (horizontal == 0) return 0;
            if (!dragging && dx * dx + dy * dy <= slop * slop) return 0;
            dragging = true;
            // Each side moves half of the change of the width. A vertical drag follows the height of the video.
            final float x = horizontal * dx * 2;
            final float y = vertical * dy * 16 / 9;
            // The larger change of a diagonal drag, while a drag outward on one axis and inward on the other
            // cancels out without a jump.
            final float delta = Math.max(0, Math.max(x, y)) + Math.min(0, Math.min(x, y));
            return Math.max(1, startWidth + Math.round(delta));
        }

        void reset() {
            horizontal = 0;
            dragging = false;
        }
    }

    /**
     * Resizes the player by how far two fingers move apart. The scale gesture detector of Android is not used,
     * as it ignores fingers that are less than 27 mm apart, which is as wide as a small miniplayer.
     */
    static final class Pinch {
        private float minSpan;
        private float startSpan;
        private int startWidth;

        /**
         * @param minSpan Fingers closer together are measured as this far apart,
         *                as a small move would otherwise change the size a lot.
         * @param widthPx The current width of the player.
         */
        void begin(float span, float minSpan, int widthPx) {
            this.minSpan = minSpan;
            startSpan = Math.max(minSpan, span);
            startWidth = widthPx;
        }

        /**
         * @return The new width of the player, or zero if there is no pinch.
         */
        int width(float span) {
            return startWidth <= 0 ? 0 : Math.max(1, Math.round(startWidth * Math.max(minSpan, span) / startSpan));
        }

        void reset() {
            startWidth = 0;
        }
    }

    /**
     * @param availableWidth       Room for the player.
     * @param availableVideoHeight Room for the video above the footer.
     * @param startingDp           The width of the setting.
     * @param resizedPx            The width set with a gesture, or zero.
     * @return The width of the player, or zero if the window has no size yet.
     */
    static int resolve(int availableWidth, int availableVideoHeight, float density, int startingDp, int resizedPx) {
        if (availableWidth <= 0) return 0;

        final int min = Math.round(MIN_DP * density);
        final int requested = resizedPx > 0 ? resizedPx : Math.round(startingDp * density);
        // Not wider than the video can get, such as in landscape, but never below the smallest size.
        final int max = Math.max(min, Math.round(availableVideoHeight * 16f / 9));
        return Math.min(availableWidth, Math.max(min, Math.min(max, requested)));
    }
}
