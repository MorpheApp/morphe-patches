/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7289
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import androidx.annotation.Nullable;

final class ActionButtonGeometry {
    private static final String KEY = "Key_VideoActionButtonWithVmInputController,";

    private ActionButtonGeometry() {
    }

    // Accumulate only the removable portion of each gap. A large gap or an overlap
    // starts a different group, such as the channel controls or a second row.
    static int offset(int previousOffset, int previousEnd, int start, boolean rtl, int target, int maximum) {
        final int gap = rtl ? previousEnd - start : start - previousEnd;
        if (gap < 0 || gap > maximum) return 0;
        final int reduction = Math.max(0, gap - target);
        return previousOffset + (rtl ? reduction : -reduction);
    }

    // Both adjacent icons lose half of their excess width on the facing sides.
    static int shapeOffset(int offset, int previousInset, int inset, boolean rtl) {
        int saved = previousInset + inset;
        return rtl ? offset + saved : offset - saved;
    }

    static float centerIcon(int width, int iconLeft, int iconWidth) {
        return (width - iconWidth) / 2f - iconLeft;
    }

    /** The radius of a round corner that is empty for a width at a distance from the top edge. */
    static float cornerRadius(float empty, float top) {
        return empty + top + (float) Math.sqrt(2 * empty * top);
    }

    /** Fit the upper control above the avatar midline without clipping its top. */
    static float singleRowScale(int height, int avatarMidline, int gap) {
        return height <= 0 ? 1f : Math.min(0.8f, Math.max(0.1f, (avatarMidline - gap) / (float) height));
    }

    // Only a sibling wholly on the avatar side can constrain the leading boundary.
    static int subscriptionBoundary(int boundary, int left, int right, int siblingLeft,
                                    int siblingRight, boolean rtl, int gap) {
        if (rtl && siblingLeft >= right) return Math.min(boundary, siblingLeft - gap);
        if (!rtl && siblingRight <= left) return Math.max(boundary, siblingRight + gap);
        return boundary;
    }

    // Clamp the center of the widest visible element, not just the count.
    static int subscriptionCenter(int nativeCenter, int move, int width, int start, int end, boolean rtl) {
        int min = start + (width + 1) / 2;
        int max = end - width / 2;
        if (min > max) return nativeCenter;
        return Math.max(min, Math.min(max, nativeCenter + (rtl ? move : -move)));
    }

    /** Never widen an already narrow bell; make wider controls roughly square. */
    static float compactBellScaleX(int width, int height, float scaleX, float scaleY) {
        if (width <= 0 || height <= 0 || scaleX <= 0 || scaleY <= 0) return scaleX;
        return Math.min(scaleX, height * scaleY * 1.15f / width);
    }

    // Sizes in final screen coordinates, before compensating for the parent's scale.
    static float compactBellSize(float width, float height) {
        return Math.min(width * 0.86f, height * 0.75f);
    }

    static float compactArrowWidth(float width, float height) {
        return Math.min(width * 0.68f, height * 0.60f);
    }

    static float compactArrowHeight(float width, float height) {
        return Math.min(width * 0.24f, height * 0.20f);
    }

    static float compactBellGap(float height) {
        return height * 0.025f;
    }

    // Keep the subscription control within the channel row while leaving a gap
    // above the count. The control can have a different height in the bell state.
    static int subscriptionControlLift(int controlTop, int controlBottom, int countTop, int gap) {
        return Math.min(Math.max(0, controlTop), Math.max(0, controlBottom - countTop + gap));
    }

    static int indexOf(@Nullable String path) {
        if (path == null || !path.startsWith(KEY)) return -1;
        final int start = KEY.length();
        int index = 0;
        for (int i = start; i < path.length(); i++) {
            final char c = path.charAt(i);
            if (c == ',' && i > start) return index;
            if (c < '0' || c > '9' || index > 100) return -1;
            index = index * 10 + c - '0';
        }
        return path.length() > start ? index : -1;
    }
}
