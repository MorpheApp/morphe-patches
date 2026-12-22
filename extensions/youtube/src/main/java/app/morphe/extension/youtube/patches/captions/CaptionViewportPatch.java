/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/4149
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.content.res.Configuration;
import android.os.Build;
import android.text.Layout;
import android.text.Spanned;
import android.text.style.ParagraphStyle;
import android.text.style.ReplacementSpan;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.text.BreakIterator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.VideoFormat;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.youtube.patches.FullscreenVideoScalePatch;
import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy.Bounds;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;

/** Maps visible video bounds into the caption viewport and applies the native measurement limits. */
@SuppressWarnings("unused")
public final class CaptionViewportPatch {
    // Native font setter can run before a window receives its first cue.
    private record FontSize(float raw, float applied) {}
    private static final WeakHashMap<View, FontSize> fontSizes = new WeakHashMap<>();
    private static volatile WeakReference<View> latestView = new WeakReference<>(null);
    @Nullable private static Bounds visibleVideo;
    private static int viewportMeasuredWidth, viewportMeasuredHeight;
    private static double visibleVideoAspect;
    private static WeakReference<ViewGroup> pendingMeasurement = new WeakReference<>(null);
    private static boolean lastBilingualAppearance;
    private static boolean lastFullscreen, lastRegular, lastCompact;
    private static FullscreenVideoScalePatch.VideoScaleMode lastScale;

    static {
        PlayerType.getOnChange().addObserver(type -> onPresentationChanged());
    }

    private CaptionViewportPatch() {}

    static boolean useBilingualAppearance() {
        return (CaptionVideoGeometry.isRegularCaptionViewport() || CaptionVideoGeometry.isCompactCaptionViewport()) && CaptionTracks.hasBilingualAppearance();
    }

    /** Applied before YouTube measures both its visible row and its sample layout. */
    public static int limitWindowWidth(View window, int widthSpec) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return widthSpec;
        try {
            NativeCaptionFormatting.Cue cue = View.MeasureSpec.getMode(widthSpec) == View.MeasureSpec.UNSPECIFIED
                    ? webPublisherCue(window) : null;
            if (cue != null && window.getParent() instanceof ViewGroup parent
                    && parent instanceof CaptionPosition.Viewport) {
                int cap = CaptionViewportPolicy.publisherWebMeasureWidth(parent.getMeasuredWidth(),
                        cue.patch_getPublisherAnchor(), cue.patch_getPublisherHorizontalPercent(),
                        View.MeasureSpec.getSize(widthSpec));
                return cap > window.getPaddingLeft() + window.getPaddingRight()
                        ? View.MeasureSpec.makeMeasureSpec(cap, View.MeasureSpec.UNSPECIFIED) : widthSpec;
            }
            return CaptionVideoGeometry.isRegularCaptionViewport() ? limitWatchWindowWidth(window, widthSpec) : widthSpec;
        } catch (Exception ex) {
            Logger.printException(() -> "limitWindowWidth failure", ex);
            return widthSpec;
        }
    }

    /** Both width hooks must use the same bound cue and eligibility rules. */
    @Nullable
    private static NativeCaptionFormatting.Cue webPublisherCue(View view) {
        if (!(view instanceof NativeCaptionFormatting.Window window)
                || view instanceof NativeCaptionFormatting.AlternateWindow) return null;
        Object boundCue = window.patch_getStyledCue();
        return boundCue instanceof NativeCaptionFormatting.Cue cue
                && CaptionPosition.useWebPublisherPlacement(cue) ? cue : null;
    }

    /**
     * A native font may need slightly more space than Web's font. Retry only a forcibly
     * split word that fits within the physical player with the Web anchor unchanged.
     */
    public static int retryPublisherWidth(View view, int spec) {
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                    || View.MeasureSpec.getMode(spec) != View.MeasureSpec.UNSPECIFIED
                    || !(view instanceof StableCaptionBlocks.Window window)) return spec;
            NativeCaptionFormatting.Cue cue = webPublisherCue(view);
            if (cue == null || (cue.patch_getPublisherAnchor() & 7) != 2
                    || !(view.getParent() instanceof ViewGroup parent)
                    || !(parent instanceof CaptionPosition.Viewport viewport)
                    || window.patch_getFullCaptionLines().size() != 1
                    || !(window.patch_getCaptionMeasureRow() instanceof StableCaptionBlocks.Row row)
                    || !(row instanceof View sample)) return spec;
            int width = parent.getMeasuredWidth(), cap = View.MeasureSpec.getSize(spec);
            int limit = CaptionViewportPolicy.publisherCenteredWidthLimit(width,
                    cue.patch_getPublisherHorizontalPercent(), cap,
                    viewport.patch_getCaptionLeftReservation(), viewport.patch_getCaptionRightReservation());
            if (limit <= cap) return spec;
            var layout = row.patch_getCaptionLayout();
            if (layout == null || layout.getLineCount() < 2 || layout.getParagraphDirection(0) != 1) return spec;
            CharSequence text = layout.getText();
            if (text instanceof Spanned spans && (spans.getSpans(0, text.length(), ParagraphStyle.class).length != 0
                    || spans.getSpans(0, text.length(), ReplacementSpan.class).length != 0)) return spec;
            String value = text.toString();
            if (value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) return spec;
            BreakIterator breaks = BreakIterator.getLineInstance(Locale.ROOT);
            breaks.setText(value);
            int padding = view.getPaddingLeft() + view.getPaddingRight()
                    + (row.patch_usesCaptionRowPadding() ? sample.getPaddingLeft() + sample.getPaddingRight() : 0);
            int required = cap;
            for (int line = 0; line + 1 < layout.getLineCount(); line++) {
                int end = layout.getLineEnd(line);
                if (end <= 0 || end >= text.length() || breaks.isBoundary(end)) continue;
                int start = breaks.preceding(end), finish = breaks.following(end);
                if (start == BreakIterator.DONE || finish == BreakIterator.DONE) continue;
                while (start < end && isPublisherSpacer(value.charAt(start))) start++;
                while (finish > end && isPublisherSpacer(value.charAt(finish - 1))) finish--;
                int wordWidth = (int) Math.ceil(Layout.getDesiredWidth(text, start, finish, layout.getPaint()));
                if (wordWidth > layout.getWidth() && wordWidth + padding <= limit)
                    required = Math.max(required, wordWidth + padding);
            }
            return required == cap ? spec : View.MeasureSpec.makeMeasureSpec(required, View.MeasureSpec.UNSPECIFIED);
        } catch (Exception ex) {
            Logger.printException(() -> "retryPublisherWidth failure", ex);
            return spec;
        }
    }

    private static boolean isPublisherSpacer(char c) {
        return Character.isWhitespace(c) || c == '\u200b';
    }

    static boolean automaticWidthProfile() {
        return automaticWidthProfile(useBilingualAppearance());
    }

    private static boolean automaticWidthProfile(boolean bilingual) {
        return Settings.automaticCaptionWidth(bilingual,
                (bilingual ? Settings.BILINGUAL_CAPTION_WIDTH_MODE : Settings.CAPTION_WIDTH_MODE).get());
    }

    static boolean usesAutomaticWidth(View window) {
        return CaptionVideoGeometry.isRegularCaptionViewport() && automaticWidthProfile() && eligibleForAutomaticWidth(window);
    }

    private static boolean eligibleForAutomaticWidth(View window) {
        if (!Settings.STABLE_CAPTION_BLOCKS.get() || !(window.getParent() instanceof CaptionPosition.Viewport)
                || !(window instanceof StableCaptionBlocks.Window captionWindow)
                || !(captionWindow.patch_getCaptionCue() instanceof StableCaptionBlocks.Cue cue)) return false;
        StableCaptionBlocks.Frame frame = cue.patch_getBlockFrame();
        return frame != null && frame.usesBlockLayout()
                && (frame.state.policy != null || CaptionPosition.hasDefaultHorizontalPlacement(window));
    }

    private static int limitWatchWindowWidth(View window, int widthSpec) {
        if (NativeCaptionFormatting.protectsWindow(window)) return widthSpec;
        // Resolve the live profile once for the mode, percentage and trace of this measurement.
        final boolean bilingual = useBilingualAppearance();
        final boolean automatic = automaticWidthProfile(bilingual);
        // A single-language auto page is capped after native measurement. A declined
        // page must keep the original measure spec, including inside letterboxed video.
        if (automatic && (!bilingual || !eligibleForAutomaticWidth(window))) return widthSpec;
        final int percentage = automatic ? 100 : SeekBarPreference.clampToRange(
                bilingual ? Settings.BILINGUAL_CAPTION_WIDTH : Settings.CAPTION_WIDTH);
        if (!(window.getParent() instanceof ViewGroup viewport)
                || !(viewport instanceof CaptionPosition.Viewport)) {
            traceWidth(window, widthSpec, widthSpec, bilingual, percentage, "outside-watch-viewport");
            return widthSpec;
        }
        if (!automatic && !CaptionPosition.hasDefaultHorizontalPlacement(window) && !eligibleForAutomaticWidth(window)) {
            traceWidth(window, widthSpec, widthSpec, bilingual, percentage, "authored-or-missing-cue");
            return widthSpec;
        }
        if (!(window instanceof StableCaptionBlocks.Window captionWindow)
                || !(captionWindow.patch_getCaptionMeasureRow() instanceof View rowView)
                || !(rowView instanceof StableCaptionBlocks.Row row)) {
            traceWidth(window, widthSpec, widthSpec, bilingual, percentage, "missing-row");
            return widthSpec;
        }

        // YouTube puts an actual width constraint in the size bits of an UNSPECIFIED spec.
        int available = View.MeasureSpec.getSize(widthSpec);
        int padding = window.getPaddingLeft() + window.getPaddingRight();
        if (row.patch_usesCaptionRowPadding()) {
            padding += rowView.getPaddingLeft() + rowView.getPaddingRight();
        }
        Bounds video = contentBounds(viewport);
        int reference = video == null ? 0 : video.pixelWidth();
        int limited = CaptionViewportPolicy.limitWindowWidth(available, reference, padding, percentage);
        int result = limited == available ? widthSpec
                : View.MeasureSpec.makeMeasureSpec(limited, View.MeasureSpec.getMode(widthSpec));
        traceWidth(window, widthSpec, result, bilingual, percentage, automatic ? "automatic" : reference > padding ? "video" : "native");
        return result;
    }

    private static void traceWidth(View window, int nativeSpec, int effectiveSpec,
                                   boolean bilingual, int percentage, String basis) {
        if (!CaptionWidthTrace.enabled()) return;
        CaptionWidthTrace.log("width", "window=" + CaptionWidthTrace.id(window) + " widthPref=" + percentage
                + " basis=" + basis + " playerType=" + PlayerType.getCurrent()
                + " native=" + View.MeasureSpec.getSize(nativeSpec)
                + " effective=" + View.MeasureSpec.getSize(effectiveSpec)
                + " video=" + (window.getParent() instanceof ViewGroup parent ? contentBounds(parent) : null)
                + " mode=" + View.MeasureSpec.getMode(nativeSpec)
                + " dual=" + bilingual
                + " sizePref=" + (bilingual ? Settings.BILINGUAL_CAPTION_SCALE : Settings.CAPTION_SCALE).get()
                + " position=" + (bilingual ? Settings.BILINGUAL_CAPTION_POSITION : Settings.CAPTION_POSITION).get());
    }

    /** Injection point after the watch PlayerView has laid out its video child. */
    public static void onPlayerViewLayout(View player) {
        if (!CaptionsActive.captions()) return;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;
        try {
            if (!CaptionVideoGeometry.bindPlayer(player, CaptionVideoGeometry.viewport())) return;
            refreshVideoBounds(CaptionVideoGeometry.viewport());
            NekoCapPlayback.onPlayerLayout(player);
        } catch (Exception ex) {
            Logger.printException(() -> "onPlayerViewLayout failure", ex);
        }
    }

    /** Receives player-local video bounds after fullscreen scaling or alignment. */
    public static void onVideoTransform(@Nullable View player, @Nullable Bounds content, boolean matrixChanged) {
        if (!CaptionsActive.captions()) return;
        if (!CaptionVideoGeometry.updateTransform(player, content, matrixChanged)) return;
        refreshVideoBounds(CaptionVideoGeometry.viewport());
        NekoCapPlayback.onPlayerLayout(player);
    }

    static void onViewportLayout(ViewGroup viewport) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !CaptionVideoGeometry.isRegularCaptionViewport()) return;
        if (CaptionVideoGeometry.bindViewport(viewport)) {
            visibleVideo = null;
        }
        refreshVideoBounds(viewport);
        boolean bilingual = useBilingualAppearance();
        if (lastBilingualAppearance != bilingual) {
            lastBilingualAppearance = bilingual;
            requestViewportMeasurement(viewport);
        }
    }

    @Nullable
    static Bounds contentBounds(ViewGroup viewport) {
        if (CaptionVideoGeometry.viewport() != viewport || visibleVideo == null
                || viewport.getMeasuredWidth() != viewportMeasuredWidth
                || viewport.getMeasuredHeight() != viewportMeasuredHeight
                || visibleVideoAspect != CaptionVideoGeometry.formats.aspect()) return null;
        return visibleVideo;
    }

    private static void refreshVideoBounds(@Nullable ViewGroup viewport) {
        if (viewport == null || !CaptionVideoGeometry.isRegularCaptionViewport()) return;
        final double aspect = CaptionVideoGeometry.formats.aspect();
        Bounds bounds = CaptionVideoGeometry.bounds(viewport, aspect);
        int measuredWidth = viewport.getMeasuredWidth(), measuredHeight = viewport.getMeasuredHeight();
        boolean sizeChanged = measuredWidth != viewportMeasuredWidth || measuredHeight != viewportMeasuredHeight;
        viewportMeasuredWidth = measuredWidth;
        viewportMeasuredHeight = measuredHeight;
        visibleVideoAspect = aspect;
        if (Objects.equals(visibleVideo, bounds) && (bounds == null || !sizeChanged)) return;
        visibleVideo = bounds;
        requestViewportMeasurement(viewport);
    }

    private static void requestViewportMeasurement(ViewGroup viewport) {
        if (!viewport.isAttachedToWindow() || pendingMeasurement.get() == viewport) return;
        var request = new WeakReference<>(viewport);
        pendingMeasurement = request;
        Utils.runOnMainThread(() -> {
            if (pendingMeasurement != request) return;
            ViewGroup target = request.get();
            pendingMeasurement.clear();
            if (target != null && target == CaptionVideoGeometry.viewport() && target.isAttachedToWindow()) onWidthChanged();
        });
    }

    public static void onAppearanceChanged() {
        // Let the editor finish before reapplying the installed presentation.
        Utils.runOnMainThread(() -> {
            try {
                NekoCapPlayback.invalidateAppearance();
                CaptionTracks.refreshAppearance();
            } catch (Exception ex) {
                Logger.printException(() -> "refreshAppearance failure", ex);
            }
            onWidthChanged();
            remeasure();
        });
    }

    /** The native measure specs can stay identical after a Width setting change. */
    public static void onWidthChanged() {
        ViewGroup viewport = CaptionVideoGeometry.viewport();
        if (viewport == null) return;
        for (int i = 0; i < viewport.getChildCount(); i++) {
            View window = viewport.getChildAt(i);
            if (window instanceof StableCaptionBlocks.Window) window.forceLayout();
        }
        viewport.requestLayout();
    }

    public static float scaleFontSize(View view, float size) {
        // In system style mode YouTube already applied the Android caption scale.
        if (!CaptionsActive.morpheStyle()) return size;
        float applied = resolvedFontSize(view, size);
        if (view instanceof NativeCaptionFormatting.Window) {
            FontSize previous = fontSizes.get(view);
            if (previous == null || previous.raw != size || previous.applied != applied)
                fontSizes.put(view, new FontSize(size, applied));
        }
        return applied;
    }

    private static float resolvedFontSize(View view, float size) {
        final int percentage = SeekBarPreference.clampToRange(useBilingualAppearance()
                ? Settings.BILINGUAL_CAPTION_SCALE : Settings.CAPTION_SCALE);
        final boolean publisher = NativeCaptionFormatting.protectsWindow(view);
        final boolean override = publisher && CaptionProfiles.overridePublisherStyles();
        if (view instanceof NativeCaptionFormatting.Window window
                && view.getParent() instanceof ViewGroup parent
                && (parent instanceof CaptionPosition.Viewport || view instanceof NativeCaptionFormatting.AlternateWindow)
                && parent.getMeasuredWidth() > 0 && parent.getMeasuredHeight() > 0
                && (override || NativeCaptionFormatting.ordinary(window.patch_getStyledCue()))) {
            Bounds video = contentBounds(parent);
            var metrics = view.getResources().getDisplayMetrics();
            final float pixels = CaptionBaseStyle.fontPixels(metrics,
                    video == null ? parent.getMeasuredWidth() : video.width(),
                    video == null ? parent.getMeasuredHeight() : video.height(), percentage);
            return pixelsToSp(pixels, metrics);
        }
        return PublisherCaptionPolicy.scale(size, percentage, publisher && !override);
    }

    static void refreshBoundFontSize(View view) {
        FontSize previous = fontSizes.get(view);
        if (previous != null && view instanceof NativeCaptionFormatting.Window window
                && previous.applied != resolvedFontSize(view, previous.raw))
            window.patch_setCaptionFontSize(previous.raw);
    }

    /** Change the native presenter's font argument before the existing user-scale setter. */
    public static float publisherFontSize(ViewGroup presenter, View window, float size) {
        if (!CaptionsActive.captions()) return size;
        try {
            if (!(presenter instanceof CaptionPosition.Viewport viewport)
                    || !(window instanceof NativeCaptionFormatting.Window styled)
                    || !CaptionPosition.preservePublisherAnchor(styled.patch_getStyledCue())
                    || Settings.FULLSCREEN_VIDEO_SCALE.get() != FullscreenVideoScalePatch.VideoScaleMode.DEFAULT)
                return size;
            var video = contentBounds(presenter);
            float scale = viewport.patch_getCaptionUserScale();
            if (video == null || !Float.isFinite(scale) || scale <= 0) return size;
            var metrics = window.getResources().getDisplayMetrics();
            float pixels = CaptionViewportPolicy.publisherBaseFontPixels(video.width(), video.height(),
                    presenter.getMeasuredWidth(), presenter.getMeasuredHeight(), scale);
            final float sp = pixelsToSp(pixels, metrics);
            return Float.isFinite(sp) && sp > 0 ? sp : size;
        } catch (Exception ex) {
            Logger.printException(() -> "publisherFontSize fallback", ex);
            return size;
        }
    }

    @SuppressWarnings("deprecation")
    private static float pixelsToSp(float pixels, DisplayMetrics metrics) {
        return Build.VERSION.SDK_INT >= 34
                ? TypedValue.deriveDimension(TypedValue.COMPLEX_UNIT_SP, pixels, metrics)
                : pixels / metrics.scaledDensity;
    }

    /**
     * Injection point.
     */
    public static void onVideoId(String videoId) {
        if (!CaptionsActive.captions()) return;
        if (CaptionVideoGeometry.formats.select(videoId)) {
            if (CaptionPlaybackTrace.enabled()) CaptionPlaybackTrace.beginVideo();
            if (CaptionWidthTrace.enabled()) CaptionWidthTrace.beginVideo();
            remeasure();
        }
    }

    /**
     * Injection point.
     */
    public static List<VideoFormat.FormatInterface> onFormats(
            String videoId, List<VideoFormat.FormatInterface> formats) {
        if (!CaptionsActive.captions()) return formats;
        try {
            long bestArea = 0;
            int bestWidth = 0, bestHeight = 0;
            for (VideoFormat.FormatInterface format : formats) {
                String mimeType = format.patch_getMimeType();
                if (mimeType == null || !mimeType.startsWith("video/")) continue;
                final int width = format.patch_getWidth(), height = format.patch_getHeight();
                final long area = (long) width * height;
                if (area > bestArea) {
                    bestArea = area;
                    bestWidth = width;
                    bestHeight = height;
                }
            }
            if (bestArea > 0 && CaptionVideoGeometry.formats.record(videoId, bestWidth, bestHeight)) {
                remeasure();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onFormats failure", ex);
        }
        return formats;
    }

    /**
     * Injection point.
     *
     * @param width  Width of the subtitle overlay.
     * @param height Height of the subtitle overlay.
     * @return Height to calculate the caption font size with.
     */
    public static int normalizeHeight(View view, int width, int height) {
        if (!CaptionsActive.captions()) return height;
        try {
            if (latestView.get() != view) latestView = new WeakReference<>(view);
            PlayerType type = PlayerType.getCurrent();
            final boolean landscapeTransition = type == PlayerType.WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN
                    && view.getResources().getConfiguration().orientation
                    == Configuration.ORIENTATION_LANDSCAPE;
            final boolean fullscreenFit = (type == PlayerType.WATCH_WHILE_FULLSCREEN || landscapeTransition)
                    && !CaptionVideoGeometry.isCaptionPictureInPicture()
                    && Settings.FULLSCREEN_VIDEO_SCALE.get() == FullscreenVideoScalePatch.VideoScaleMode.DEFAULT;
            return CaptionVideoGeometry.formats.height(width, height, fullscreenFit, landscapeTransition);
        } catch (Exception ex) {
            Logger.printException(() -> "normalizeHeight failure", ex);
            return height;
        }
    }

    /** A paused cue must be resized even when no new subtitle or format arrives. */
    public static synchronized void onPresentationChanged() {
        if (!CaptionsActive.captions()) return;
        final boolean fullscreen = PlayerType.getCurrent() == PlayerType.WATCH_WHILE_FULLSCREEN;
        final boolean regular = CaptionVideoGeometry.isRegularCaptionViewport();
        final boolean compact = CaptionVideoGeometry.isCompactCaptionViewport();
        FullscreenVideoScalePatch.VideoScaleMode scale = Settings.FULLSCREEN_VIDEO_SCALE.get();
        CaptionPlaybackTrace.playerState(compact);
        if (fullscreen == lastFullscreen && regular == lastRegular && compact == lastCompact && scale == lastScale) return;
        lastFullscreen = fullscreen;
        lastRegular = regular;
        lastCompact = compact;
        lastScale = scale;
        remeasure();
    }

    private static void remeasure() {
        View view = latestView.get();
        Utils.runOnMainThreadNowOrLater(() -> {
            if (view != null) view.requestLayout();
            refreshVideoBounds(CaptionVideoGeometry.viewport());
        });
    }
}
