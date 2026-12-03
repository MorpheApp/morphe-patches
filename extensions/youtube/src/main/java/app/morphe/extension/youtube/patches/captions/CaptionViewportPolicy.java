/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4149
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 *
 * Caption system enhancements contributed by itolkien.
 * https://github.com/itolkien
 */

package app.morphe.extension.youtube.patches.captions;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import app.morphe.extension.youtube.patches.VideoInformation;

/** Measurement and placement for the subtitle viewport of the selected video. */
public final class CaptionViewportPolicy {
    private static final int DEFAULT_SCALE_PERCENTAGE = 100;

    public record Bounds(float left, float top, float right, float bottom) {
        float width() {
            return right - left;
        }

        float height() {
            return bottom - top;
        }

        int pixelWidth() {
            return Math.max(0, (int) Math.floor(right) - (int) Math.ceil(left));
        }

        Bounds intersect(Bounds other) {
            float x = Math.max(left, other.left), y = Math.max(top, other.top);
            float r = Math.min(right, other.right), b = Math.min(bottom, other.bottom);
            return r > x && b > y ? new Bounds(x, y, r, b) : null;
        }
    }

    public static Bounds fit(int width, int height, double aspect) {
        if (width <= 0 || height <= 0 || !Double.isFinite(aspect) || aspect <= 0) return null;
        float contentWidth = (float) Math.min(width, height * aspect);
        float contentHeight = (float) Math.min(height, width / aspect);
        float left = (width - contentWidth) / 2, top = (height - contentHeight) / 2;
        return new Bounds(left, top, width - left, height - top);
    }

    static float scaleFontSize(float size, int percentage) {
        return percentage == DEFAULT_SCALE_PERCENTAGE ? size : size * percentage / DEFAULT_SCALE_PERCENTAGE;
    }

    /** Places an authored anchor inside the alternate presenter's 15% safe-area margins. */
    static int publisherWindowLeft(int viewportWidth, int windowWidth, int anchor, int percent, int nativeLeft) {
        if (viewportWidth <= 0 || windowWidth <= 0 || percent < 0 || percent > 100) return nativeLeft;
        int inset = viewportWidth * 15 / 100 / 2;
        int x = inset + (viewportWidth * 85 / 100) * percent / 100;
        return switch (anchor & 7) {
            case 1 -> x;
            case 2 -> x - windowWidth / 2;
            case 4 -> x - windowWidth;
            default -> nativeLeft;
        };
    }

    static int limitWindowWidth(int nativeWidth, int visibleWidth, int horizontalPadding, int percentage) {
        int nativeTextWidth = nativeWidth - horizontalPadding;
        if (nativeTextWidth <= 0) return nativeWidth;
        int reference = visibleWidth > horizontalPadding ? visibleWidth : nativeWidth;
        int textWidth = reference - horizontalPadding;
        int limitedTextWidth = (int) ((textWidth * (long) percentage + 50) / 100);
        return Math.min(nativeWidth, horizontalPadding + Math.max(1, limitedTextWidth));
    }

    static boolean dualPartNeedsLayout(boolean reset, boolean metricsChanged, boolean appearanceChanged,
                                       boolean textChanged, boolean pendingChanged, boolean layoutMissing) {
        return reset || metricsChanged || appearanceChanged || textChanged || pendingChanged || layoutMissing;
    }

    static boolean dualPartNeedsInvalidate(boolean textChanged, boolean metricsChanged, boolean appearanceChanged,
                                           boolean styleChanged, boolean foregroundChanged,
                                           boolean lineBackgroundChanged) {
        return textChanged || metricsChanged || appearanceChanged || styleChanged
                || foregroundChanged || lineBackgroundChanged;
    }

    static boolean dualOverlayNeedsForceLayout(boolean wasVisible, boolean childrenOrPlacementChanged) {
        // A GONE -> VISIBLE transition already requests layout on the overlay's parent.
        return wasVisible && childrenOrPlacementChanged;
    }

    static boolean dualWindowBackgroundChanged(boolean initialized, int previousColor, int nextColor) {
        return !initialized || previousColor != nextColor;
    }

    public static boolean automaticWidthEnabled(int mode, boolean hasSavedWidth, boolean nonDefaultWidth) {
        return mode == 1 || mode != 0 && !hasSavedWidth && !nonDefaultWidth;
    }

    static int preferredReadingWidth(int cap, float typicalGlyphWidth) {
        // Aim for about 40 average Latin glyphs. Actual shaping determines where lines break.
        // Leave room for two typical glyphs when the full target would approach the cap.
        // Bound the reserve on narrow surfaces and with large accessibility fonts.
        int reserve = Math.min(cap / 8, Math.round(2 * typicalGlyphWidth));
        return Math.min(cap - reserve, Math.max(1, Math.round(40 * typicalGlyphWidth)));
    }

    static int expandedReadingWidth(int preferred, int cap) {
        return Math.min(cap, preferred + Math.max(1, preferred / 4));
    }

    /** Use a wider companion's space, with at most one normal width expansion for this row. */
    static int sharedSingleLineWidth(int ownWidth, int lineCount, int pairWidth) {
        return lineCount == 2 && pairWidth > ownWidth
                ? expandedReadingWidth(ownWidth, pairWidth) : ownWidth;
    }

    static int overlayWidth(int textWidth, int contentWidth, int overlayPadding) {
        return Math.min(contentWidth, textWidth + overlayPadding);
    }

    static int centeredWindowLeft(Bounds video, int nativeLeft, int width) {
        if (video == null || width > video.pixelWidth()) return nativeLeft;
        int left = (int) Math.ceil(video.left());
        int right = (int) Math.floor(video.right());
        return left + (right - left - width) / 2;
    }

    /** Old percentages used the 85% placement area before fixed padding was removed. */
    public static int migrateSafeWidth(int oldPercentage) {
        int bounded = Math.max(60, Math.min(100, oldPercentage));
        return (bounded * 85 + 50) / 100;
    }

    record VerticalBounds(int top, int bottom) {
        int height() {
            return Math.max(0, bottom - top);
        }

        VerticalBounds intersect(Bounds clip) {
            return new VerticalBounds(Math.max(top, (int) Math.ceil(clip.top())),
                    Math.min(bottom, (int) Math.floor(clip.bottom())));
        }
    }

    record CompactFit(float scale, float shiftX, float shiftY) {
        float x(float x) {
            return x * scale + shiftX;
        }

        float y(float y) {
            return y * scale + shiftY;
        }
    }

    /** Fit the measured caption group without changing its wrapping or relative placement. */
    static CompactFit compactFit(Bounds group, Bounds area) {
        if (group.width() <= 0 || group.height() <= 0 || area.width() <= 0 || area.height() <= 0) {
            return new CompactFit(1, 0, 0);
        }
        if (group.left() >= area.left() && group.top() >= area.top()
                && group.right() <= area.right() && group.bottom() <= area.bottom()) {
            return new CompactFit(1, 0, 0);
        }
        float scale = Math.min(1, Math.min(area.width() / group.width(), area.height() / group.height()));
        float width = group.width() * scale;
        float height = group.height() * scale;
        float left = Math.max(area.left(), Math.min((group.left() + group.right() - width) / 2, area.right() - width));
        float top = Math.max(area.top(), Math.min(group.bottom() - height, area.bottom() - height));
        return new CompactFit(scale, left - group.left() * scale, top - group.top() * scale);
    }

    /** The native caption viewport can include letterbox bars outside the video. */
    static VerticalBounds verticalBounds(int height, int paddingTop, int paddingBottom,
                                         int nativeInset, int nativeHeight) {
        return new VerticalBounds(Math.max(paddingTop, nativeInset),
                Math.min(height - paddingBottom, nativeInset + nativeHeight));
    }

    static float positionOffset(int percentage, float top, float bottom, int safeTop, int safeBottom) {
        float travel = safeBottom - safeTop - (bottom - top);
        // Retain native placement when no measured group fits.
        if (percentage < 0 || !(top < bottom) || safeBottom <= safeTop || travel < 0) return 0;
        return safeTop + travel * ((100 - percentage) / 100f) - top;
    }

    record VideoSize(int width, int height) {
        double aspect() { return width / (double) height; }
    }

    private final LinkedHashMap<String, VideoSize> aspects = new LinkedHashMap<>(32, 0.75f, true);
    private String selected;

    synchronized boolean select(String videoId) {
        String next = VideoInformation.isVideoId(videoId) ? videoId : null;
        if (Objects.equals(next, selected)) return false;
        selected = next;
        return true;
    }

    /** Returns whether the selected video's aspect ratio changed. */
    synchronized boolean record(String videoId, int width, int height) {
        if (!VideoInformation.isVideoId(videoId)
                || width <= 0
                || height <= 0
                || width > 16384
                || height > 16384) return false;
        final double aspect = width / (double) height;
        if (aspect < 0.1 || aspect > 10) return false;
        VideoSize previousSize = aspects.put(videoId, new VideoSize(width, height));
        if (aspects.size() > 32) {
            Iterator<Map.Entry<String, VideoSize>> iterator = aspects.entrySet().iterator();
            while (iterator.hasNext()) {
                if (!iterator.next().getKey().equals(selected)) {
                    iterator.remove();
                    break;
                }
            }
        }
        return videoId.equals(selected) && (previousSize == null || previousSize.aspect() != aspect);
    }

    synchronized double aspect() {
        VideoSize size = videoSize();
        return size == null ? 0 : size.aspect();
    }

    synchronized VideoSize videoSize() {
        return selected == null ? null : aspects.get(selected);
    }

    synchronized int height(int width, int height, boolean fullscreenFit, boolean landscapeTransition) {
        if (!fullscreenFit || width <= 0 || height <= 0 || selected == null) return height;
        // Animated bounds cross the stable portrait/near-square guards. The target
        // configuration, rather than one intermediate frame, identifies landscape.
        if (!landscapeTransition && (width < height || 4L * height < 3L * width)) return height;
        Bounds fitted = fit(width, height, aspect());
        return fitted == null ? height : Math.max(1, Math.round(fitted.height()));
    }

}
