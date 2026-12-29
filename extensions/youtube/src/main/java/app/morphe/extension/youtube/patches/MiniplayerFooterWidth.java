/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7303
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

final class MiniplayerFooterWidth {
    static final int MIN_DP = 170;
    static final int MAX_DP = 1000;

    // Keep the slider range independent of the current window, including in split screen.
    static int sliderWidth(String text) {
        try {
            return Math.max(MIN_DP, Math.min(MAX_DP, Integer.parseInt(text)));
        } catch (NumberFormatException ignored) {
            return 280;
        }
    }

    // Keep the starting corner and width fixed while the centered player moves under the finger.
    static final class CornerDrag {
        private int horizontal;
        private int vertical;
        private int startWidth;
        private boolean dragging;

        void begin(float x, float y, int width, int height, int radius, int widthPx) {
            reset();
            if (widthPx <= 0 || x < 0 || y < 0 || x >= width || y >= height) return;
            int edge = Math.min(radius, Math.min(width, height) / 2);
            if (Math.min(x, width - x) > edge || Math.min(y, height - y) > edge) return;
            horizontal = x < width / 2f ? -1 : 1;
            vertical = y < height / 2f ? -1 : 1;
            startWidth = widthPx;
        }

        // Zero leaves taps and ordinary swipes to the existing gesture handler.
        int width(float dx, float dy, int slop) {
            if (horizontal == 0) return 0;
            if (!dragging && dx * dx + dy * dy <= slop * slop) return 0;
            dragging = true;
            // Each side moves half the width delta. Vertical motion follows the 16:9 video.
            float x = horizontal * dx * 2;
            float y = vertical * dy * 16 / 9;
            // Use the stronger axis on a diagonal, and cancel opposing directions smoothly.
            float delta = Math.max(0, Math.max(x, y)) + Math.min(0, Math.min(x, y));
            return Math.max(1, startWidth + Math.round(delta));
        }

        void reset() {
            horizontal = 0;
            dragging = false;
        }
    }

    private MiniplayerFooterWidth() {}

    static int resolve(int windowPx, int availablePx, float density, int startingDp, int resizedPx) {
        if (windowPx <= 0 || availablePx <= 0) return 0;

        // Match Modern's 15 dp allowance and round the maximum down to a 5 dp step.
        // The bar already has its own margins, so apply those as a separate cap.
        int windowDp = (int) (windowPx / density);
        int maxDp = Math.max(MIN_DP, (windowDp - 15) / 5 * 5);
        int maxPx = Math.min(availablePx, Math.round(maxDp * density));
        int requestedPx = resizedPx > 0 ? resizedPx : Math.round(startingDp * density);
        return Math.min(maxPx, Math.max(Math.round(MIN_DP * density), requestedPx));
    }
}
