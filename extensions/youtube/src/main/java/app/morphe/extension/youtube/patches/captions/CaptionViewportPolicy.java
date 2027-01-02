/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/4149
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.shared.patches.BaseVideoInformation.isVideoId;

import androidx.annotation.Nullable;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;


/** Measurement and placement for the subtitle viewport of the selected video. */
public final class CaptionViewportPolicy {
    private static final int DEFAULT_SCALE_PERCENTAGE = 100;
    private static final int PUBLISHER_WEB_INSET = 2;
    private static final int PUBLISHER_WEB_SAFE_SIZE = 100 - 2 * PUBLISHER_WEB_INSET;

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

        /** The renderer may paint only complete pixels inside the mapped content aperture. */
        @Nullable
        Bounds pixelAperture() {
            final int x = (int) Math.ceil(left), y = (int) Math.ceil(top);
            final int r = (int) Math.floor(right), b = (int) Math.floor(bottom);
            return x < r && y < b ? new Bounds(x, y, r, b) : null;
        }

        @Nullable
        Bounds intersect(Bounds other) {
            float x = Math.max(left, other.left), y = Math.max(top, other.top);
            float r = Math.min(right, other.right), b = Math.min(bottom, other.bottom);
            return r > x && b > y ? new Bounds(x, y, r, b) : null;
        }
    }

    @Nullable
    public static Bounds fit(int width, int height, double aspect) {
        if (width <= 0 || height <= 0 || !Double.isFinite(aspect) || aspect <= 0) return null;
        float contentWidth = (float) Math.min(width, height * aspect);
        float contentHeight = (float) Math.min(height, width / aspect);
        float left = (width - contentWidth) / 2, top = (height - contentHeight) / 2;
        return new Bounds(left, top, width - left, height - top);
    }

    /** Short edge of the caption plane, independent of text, controls and experimental player modes. */
    static float ordinaryFontPixels(float width, float height, float floor, float reference) {
        if (width <= 0 || height <= 0) return floor;
        // Blend the square and 9:16 divisors so a resize across square has no size jump.
        final float portrait = Math.max(0f, Math.min(1f, (height / width - 1f) / (16f / 9f - 1f)));
        final float proportional = Math.max(floor, Math.min(width, height) / (16f + 2f * portrait));
        // Keep compact captions proportional. Cap only the base, before the viewer's percentage.
        return proportional <= reference ? proportional
                : Math.min(2f * reference, (float) Math.sqrt(reference * proportional));
    }

    static float scaleFontSize(float size, int percentage) {
        return percentage == DEFAULT_SCALE_PERCENTAGE ? size : size * percentage / DEFAULT_SCALE_PERCENTAGE;
    }

    // Web's base-size formula uses the video and caption surface separately.
    static float publisherBaseFontPixels(float videoWidth, float videoHeight,
                                         int playerWidth, int playerHeight, float nativeScale) {
        float size = videoHeight >= videoWidth
                ? playerWidth * (16f / (playerHeight > playerWidth * 1.3f ? 480f : 640f))
                : videoHeight * (16f / 360f);
        return size * nativeScale;
    }

    public static int publisherWebInset(int dimension) {
        return (int) (dimension * (long) PUBLISHER_WEB_INSET / 100);
    }

    public static int publisherWebSafeSize(int dimension) {
        return (int) (dimension * (long) PUBLISHER_WEB_SAFE_SIZE / 100);
    }

    private static int publisherWidthShare(int anchor, int offset, int width) {
        return switch (anchor & 7) {
            case 1 -> width - offset;
            case 2 -> 2 * Math.min(offset, width - offset);
            case 4 -> offset;
            default -> -1;
        };
    }

    static int publisherWebWidth(int width, int anchor, int percent) {
        if (width <= 0 || percent < 0 || percent > 100) return -1;
        int share = publisherWidthShare(anchor, percent, 100);
        return share < 0 ? -1 : (int) (width * (long) PUBLISHER_WEB_SAFE_SIZE * share / 10000);
    }

    /** Retain the native presenter reservations, rather than widening into controls. */
    static int publisherWebMeasureWidth(int width, int anchor, int percent, int nativeCap) {
        if (nativeCap <= 0 || nativeCap > width) return nativeCap;
        int web = publisherWebWidth(width, anchor, percent);
        if (web <= 0) return nativeCap;
        int x = (int) (width * (long) percent / 100);
        int raw = publisherWidthShare(anchor, x, width);
        if (raw < nativeCap) return nativeCap;
        return Math.max(1, web - (raw - nativeCap));
    }

    /**
     * Native fonts can be wider than Web fonts. The single-word rescue may use the outer
     * 2% margin only when the measured window still fits the physical player and reservations.
     */
    static int publisherCenteredWidthLimit(int width, int percent, int webCap,
                                          int leftReservation, int rightReservation) {
        int web = publisherWebWidth(width, 2, percent);
        if (web <= 0 || webCap <= 0 || webCap > web) return webCap;
        int x = publisherWebInset(width) + (int) (publisherWebSafeSize(width) * (long) percent / 100);
        int reserved = web - webCap;
        // The native cap subtracts both reservations. At an off-center anchor only
        // the nearer physical edge constrains a symmetric word's actual fit.
        if (leftReservation >= 0 && rightReservation >= 0
                && (long) leftReservation + rightReservation == reserved) {
            return Math.max(webCap, 2 * Math.min(x - leftReservation, width - x - rightReservation));
        }
        return Math.max(webCap, 2 * Math.min(x, width - x) - reserved);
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
                                       boolean textChanged, boolean layoutMissing) {
        return reset || metricsChanged || appearanceChanged || textChanged || layoutMissing;
    }

    static boolean dualPartNeedsInvalidate(boolean textChanged, boolean metricsChanged, boolean appearanceChanged,
                                           boolean foregroundChanged,
                                           boolean lineBackgroundChanged) {
        return textChanged || metricsChanged || appearanceChanged
                || foregroundChanged || lineBackgroundChanged;
    }

    static boolean dualOverlayNeedsForceLayout(boolean wasVisible, boolean childrenOrPlacementChanged) {
        // A GONE -> VISIBLE transition already requests layout on the overlay's parent.
        return wasVisible && childrenOrPlacementChanged;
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

    /** A stream switch can round the picture width by one pixel. Manual widths require an exact match. */
    static boolean compatiblePlanWidth(int width, int preferred, int plannedWidth, int plannedPreferred) {
        return preferred == plannedPreferred && (width == plannedWidth
                || preferred < Math.min(width, plannedWidth) && Math.abs(width - plannedWidth) == 1);
    }

    /** Automatic stable pages use a fixed share of the visible picture, independent of speech density. */
    static int stableReadingWidth(int nativeCap, int pictureWidth, int preferred) {
        final int picture = pictureWidth > 0 ? pictureWidth : nativeCap;
        return Math.max(1, Math.min(Math.min(preferred, nativeCap), (int) (picture * 68L / 100)));
    }

    /** A single translation has no companion to make room for. Allow up to half
     * another reading measure, keeping half the spare picture width in reserve. */
    static int providerLineLimit(int available, int preferred) {
        return preferred + Math.min(preferred, available - preferred) / 2;
    }

    static int expandedReadingWidth(int preferred, int cap) {
        return Math.min(cap, preferred + Math.max(1, preferred / 4));
    }

    /** A soft wrap can disappear within the reading area even when both boxes are equally wide.
     * Outside it, reuse some of a wider peer's existing box without moving its outer edge. */
    static int pairedLineLimit(int width, int peerWidth, float singlePeerExtent, int readingArea) {
        final int growth = singlePeerExtent > 0
                ? Math.min(readingArea, (int) (singlePeerExtent * 1.5f)) : readingArea;
        final int shared = expandedReadingWidth(width, peerWidth);
        return Math.max(width, Math.max(shared, growth));
    }

    static int overlayWidth(int textWidth, int contentWidth, int overlayPadding) {
        return Math.min(contentWidth, textWidth + overlayPadding);
    }

    static int centeredWindowLeft(@Nullable Bounds video, int nativeLeft, int width) {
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

    /** Both roles use their requested text size. Space is a property of the view, never of the source. */
    static boolean fitsLanes(int firstHeight, int secondHeight, int gap, int height) {
        return (long) firstHeight + secondHeight + gap <= height;
    }

    /** Minimum translation to show as much of a measured interval as fits, keeping the host anchor when possible. */
    static int fitOffset(int start, int end, int low, int high) {
        if (high <= low) return 0;
        final int a = low - start, b = high - end;
        return Math.max(Math.min(a, b), Math.min(0, Math.max(a, b)));
    }

    /** The native caption viewport can include letterbox bars outside the video. */
    static VerticalBounds verticalBounds(int height, int paddingTop, int paddingBottom,
                                         int nativeInset, int nativeHeight) {
        return new VerticalBounds(Math.max(paddingTop, nativeInset),
                Math.min(height - paddingBottom, nativeInset + nativeHeight));
    }

    /** The overlay sits at the bottom of its native window. A top anchor also depends on spare height above it. */
    static float reservationOffset(int percentage, boolean upper, int remaining, int spareAbove) {
        return (remaining - spareAbove) * (percentage / 100f) - (upper ? remaining : 0);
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
    @Nullable private String selected;

    synchronized boolean select(@Nullable String videoId) {
        String next = isVideoId(videoId) ? videoId : null;
        if (Objects.equals(next, selected)) return false;
        selected = next;
        return true;
    }

    /** Returns whether the selected video's aspect ratio changed. */
    synchronized boolean record(String videoId, int width, int height) {
        if (!isVideoId(videoId)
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

    @Nullable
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
