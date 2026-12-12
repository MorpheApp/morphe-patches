/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/4149
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.app.Activity;
import android.content.res.Configuration;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Build;
import android.text.Layout;
import android.text.Spanned;
import android.text.style.ParagraphStyle;
import android.text.style.ReplacementSpan;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;

import java.lang.ref.WeakReference;
import java.text.BreakIterator;
import java.util.ArrayList;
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
    private static final CaptionViewportPolicy policy = new CaptionViewportPolicy();
    // Native font setter can run before a window receives its first cue.
    private record FontSize(float raw, float applied) {}
    private static final WeakHashMap<View, FontSize> fontSizes = new WeakHashMap<>();
    private static volatile WeakReference<View> latestView = new WeakReference<>(null);
    private static WeakReference<ViewGroup> latestWidthViewport = new WeakReference<>(null);
    private static WeakReference<View> videoPlayer = new WeakReference<>(null);
    private static Bounds transformedVideo, visibleVideo;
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

    static boolean isRegularCaptionViewport() {
        // Android can enter PiP while the native player still reports the watch layout.
        return PlayerType.getCurrent().isMaximizedOrFullscreen() && !isCaptionPictureInPicture();
    }

    static boolean isCompactCaptionViewport() {
        return PlayerType.getCurrent() == PlayerType.WATCH_WHILE_MINIMIZED || isCaptionPictureInPicture();
    }

    static boolean useBilingualAppearance() {
        return (isRegularCaptionViewport() || isCompactCaptionViewport()) && CaptionTracks.hasBilingualAppearance();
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
            return isRegularCaptionViewport() ? limitWatchWindowWidth(window, widthSpec) : widthSpec;
        } catch (Exception ex) {
            Logger.printException(() -> "limitWindowWidth failure", ex);
            return widthSpec;
        }
    }

    /** Both width hooks must use the same bound cue and eligibility rules. */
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
        boolean bilingual = useBilingualAppearance();
        return Settings.automaticCaptionWidth(bilingual,
                (bilingual ? Settings.BILINGUAL_CAPTION_WIDTH_MODE : Settings.CAPTION_WIDTH_MODE).get());
    }

    static boolean usesAutomaticWidth(View window) {
        return isRegularCaptionViewport() && automaticWidthProfile() && eligibleForAutomaticWidth(window);
    }

    private static boolean eligibleForAutomaticWidth(View window) {
        if (!Settings.STABLE_CAPTION_BLOCKS.get() || !(window.getParent() instanceof CaptionPosition.Viewport)
                || !(window instanceof StableCaptionBlocks.Window captionWindow)
                || !(captionWindow.patch_getCaptionCue() instanceof StableCaptionBlocks.Cue cue)) return false;
        StableCaptionBlocks.Frame frame = cue.patch_getBlockFrame();
        return frame != null && frame.usesBlockLayout() && CaptionPosition.hasDefaultHorizontalPlacement(window);
    }

    private static int limitWatchWindowWidth(View window, int widthSpec) {
        if (PublisherCaptionPolicy.protectsWindow(window)) return widthSpec;
        boolean automatic = automaticWidthProfile();
        if (automatic && !eligibleForAutomaticWidth(window)) return widthSpec;
        int percentage = automatic ? 100 : SeekBarPreference.clampToRange(
                useBilingualAppearance() ? Settings.BILINGUAL_CAPTION_WIDTH : Settings.CAPTION_WIDTH);
        if (!(window.getParent() instanceof ViewGroup viewport)
                || !(viewport instanceof CaptionPosition.Viewport)) {
            traceWidth(window, widthSpec, widthSpec, percentage, "outside-watch-viewport");
            return widthSpec;
        }
        if (!CaptionPosition.hasDefaultHorizontalPlacement(window)) {
            traceWidth(window, widthSpec, widthSpec, percentage, "authored-or-missing-cue");
            return widthSpec;
        }
        if (!(window instanceof StableCaptionBlocks.Window captionWindow)
                || !(captionWindow.patch_getCaptionMeasureRow() instanceof View rowView)
                || !(rowView instanceof StableCaptionBlocks.Row row)) {
            traceWidth(window, widthSpec, widthSpec, percentage, "missing-row");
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
        traceWidth(window, widthSpec, result, percentage, automatic ? "automatic" : reference > padding ? "video" : "native");
        return result;
    }

    private static void traceWidth(View window, int nativeSpec, int effectiveSpec, int percentage, String basis) {
        if (!CaptionWidthTrace.enabled()) return;
        boolean bilingual = useBilingualAppearance();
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
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;
        try {
            View previousPlayer = videoPlayer.get();
            if (previousPlayer != player) {
                ViewGroup viewport = latestWidthViewport.get();
                if (viewport != null && previousPlayer != null && sharedPlayerClip(previousPlayer, viewport) != null
                        && sharedPlayerClip(player, viewport) == null) return;
                videoPlayer = new WeakReference<>(player);
                transformedVideo = null;
            }
            refreshVideoBounds(latestWidthViewport.get());
            NekoCapPlayback.onPlayerLayout(player);
        } catch (Exception ex) {
            Logger.printException(() -> "onPlayerViewLayout failure", ex);
        }
    }

    /** Receives player-local video bounds after fullscreen scaling or alignment. */
    public static void onVideoTransform(View player, Bounds content, boolean matrixChanged) {
        if (player == null || videoPlayer.get() != player) return;
        if (!matrixChanged && Objects.equals(transformedVideo, content)) return;
        transformedVideo = content;
        refreshVideoBounds(latestWidthViewport.get());
        NekoCapPlayback.onPlayerLayout(player);
    }

    static CaptionViewportPolicy.VideoSize communityVideoSize() {
        return policy.videoSize();
    }

    static Bounds communityVideoBounds(ViewGroup host) {
        return resolveBounds(host, host, policy.aspect());
    }

    static void onViewportLayout(ViewGroup viewport) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || !isRegularCaptionViewport()) return;
        if (latestWidthViewport.get() != viewport) {
            latestWidthViewport = new WeakReference<>(viewport);
            visibleVideo = null;
        }
        refreshVideoBounds(viewport);
        boolean bilingual = useBilingualAppearance();
        if (lastBilingualAppearance != bilingual) {
            lastBilingualAppearance = bilingual;
            requestViewportMeasurement(viewport);
        }
    }

    static Bounds contentBounds(ViewGroup viewport) {
        if (latestWidthViewport.get() != viewport || visibleVideo == null
                || viewport.getMeasuredWidth() != viewportMeasuredWidth
                || viewport.getMeasuredHeight() != viewportMeasuredHeight
                || visibleVideoAspect != policy.aspect()) return null;
        return visibleVideo;
    }

    private static void refreshVideoBounds(ViewGroup viewport) {
        if (viewport == null || !isRegularCaptionViewport()) return;
        double aspect = policy.aspect();
        Bounds bounds = resolveBounds(videoPlayer.get(), viewport, aspect);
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
            if (target != null && target == latestWidthViewport.get() && target.isAttachedToWindow()) onWidthChanged();
        });
    }

    private static Rect sharedPlayerClip(View player, ViewGroup viewport) {
        if (!player.isAttachedToWindow() || !viewport.isAttachedToWindow() || !player.isShown()
                || player.getRootView() != viewport.getRootView()) return null;
        Rect playerVisible = new Rect(), captionVisible = new Rect();
        if (!player.getGlobalVisibleRect(playerVisible) || !viewport.getGlobalVisibleRect(captionVisible)) return null;
        boolean matched = isDescendant(viewport, player)
                || playerVisible.contains(captionVisible.centerX(), captionVisible.centerY())
                || captionVisible.contains(playerVisible.centerX(), playerVisible.centerY());
        return matched && playerVisible.intersect(captionVisible) ? playerVisible : null;
    }

    private static Bounds resolveBounds(View player, ViewGroup viewport, double aspect) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return unavailable("android-9-or-older");
        if (!(player instanceof FullscreenVideoScalePatch.PlayerViewInterface playerView)) {
            return unavailable("missing-watch-player");
        }
        Rect clip = sharedPlayerClip(player, viewport);
        if (clip == null) return unavailable("player-viewport-do-not-overlap");

        View contentView = player;
        Bounds content = transformedVideo;
        String source = "morphe-transform";
        if (content == null) {
            View renderer = playerView.patch_getVideoView();
            if (renderer == null || !renderer.isShown() || !isDescendant(renderer, player)) {
                return unavailable("missing-video-renderer");
            }
            // The wrapper can be measured to the full watch player. YouTube lays out
            // the actual SurfaceView using the renderer's video dimensions inside it.
            ArrayList<View> surfaces = new ArrayList<>(2);
            collectVideoSurfaces(renderer, surfaces);
            if (surfaces.size() == 1) {
                contentView = surfaces.get(0);
                content = new Bounds(0, 0, contentView.getWidth(), contentView.getHeight());
                source = "video-surface";
                Rect surfaceClip = new Rect();
                if (!contentView.getGlobalVisibleRect(surfaceClip) || !clip.intersect(surfaceClip)) {
                    return unavailable("video-surface-outside-viewport");
                }
            } else {
                contentView = renderer;
                content = CaptionViewportPolicy.fit(renderer.getWidth(), renderer.getHeight(), aspect);
                source = "format-fit";
                if (content == null) {
                    return unavailable(surfaces.isEmpty() ? "no-surface-or-format" : "ambiguous-surfaces-no-format");
                }
            }
        }

        Matrix map = new Matrix();
        RectF pixels = new RectF(content.left(), content.top(), content.right(), content.bottom());
        if (contentView instanceof TextureView texture
                && (!texture.getTransform(map).mapRect(pixels)
                || !pixels.intersect(0, 0, texture.getWidth(), texture.getHeight()))) {
            return unavailable("unsupported-texture-transform");
        }
        map.reset();
        contentView.transformMatrixToGlobal(map);
        if (!map.mapRect(pixels)) return unavailable("nonrectangular-video-transform");
        // getGlobalVisibleRect reports root-local coordinates. Bring both clips
        // into the same coordinate space as the player's transformed content.
        RectF visibleClip = new RectF(clip);
        map.reset();
        viewport.getRootView().transformMatrixToGlobal(map);
        if (!map.mapRect(visibleClip) || !pixels.intersect(visibleClip)) return unavailable("video-clipped");
        map.reset();
        viewport.transformMatrixToLocal(map);
        if (!map.mapRect(pixels)) return unavailable("nonrectangular-caption-transform");
        Bounds result = new Bounds(pixels.left, pixels.top, pixels.right, pixels.bottom)
                .intersect(new Bounds(0, 0, viewport.getWidth(), viewport.getHeight()));
        if (CaptionWidthTrace.enabled()) {
            CaptionWidthTrace.log("geometry", "source=" + source + " playerType=" + PlayerType.getCurrent()
                    + " view=" + contentView.getWidth() + 'x' + contentView.getHeight() + " aspect=" + aspect
                    + " viewport=" + viewport.getWidth() + 'x' + viewport.getHeight()
                    + " measured=" + viewport.getMeasuredWidth() + 'x' + viewport.getMeasuredHeight()
                    + " video=" + result);
        }
        return result;
    }

    private static boolean isDescendant(View child, View parent) {
        for (View view = child; view.getParent() instanceof View ancestor; view = ancestor) {
            if (ancestor == parent) return true;
        }
        return false;
    }

    private static void collectVideoSurfaces(View view, List<View> surfaces) {
        if (view.getVisibility() != View.VISIBLE || view.getAlpha() == 0f) return;
        if ((view instanceof SurfaceView || view instanceof TextureView)
                && view.getWidth() > 0 && view.getHeight() > 0) {
            surfaces.add(view);
        } else if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount() && surfaces.size() < 2; i++) {
                collectVideoSurfaces(group.getChildAt(i), surfaces);
            }
        }
    }

    private static Bounds unavailable(String reason) {
        if (CaptionWidthTrace.enabled()) {
            CaptionWidthTrace.log("geometry", "unavailable=" + reason + " playerType=" + PlayerType.getCurrent());
        }
        return null;
    }

    /** Maps the visible presenter and its ancestor clips into native viewport coordinates. */
    static Bounds positionClip(ViewGroup viewport) {
        // The clip is mapped with the view matrices of Android 10. Without a clip, the captions keep
        // their native placement, as when the viewport is not shown.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null;
        Rect clip = new Rect();
        View player = videoPlayer.get();
        if (PlayerType.getCurrent() != PlayerType.WATCH_WHILE_FULLSCREEN && player != null) {
            Rect shared = sharedPlayerClip(player, viewport);
            if (shared == null) return null;
            clip.set(shared);
        } else if (!viewport.getGlobalVisibleRect(clip)) {
            return null;
        }
        View root = viewport.getRootView();
        var insets = root.getRootWindowInsets();
        if (insets != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            var bars = insets.getInsets(android.view.WindowInsets.Type.systemBars()
                    | android.view.WindowInsets.Type.displayCutout());
            if (!clip.intersect(bars.left, bars.top, root.getWidth() - bars.right,
                    root.getHeight() - bars.bottom)) return null;
        }
        RectF local = new RectF(clip);
        Matrix matrix = new Matrix();
        root.transformMatrixToGlobal(matrix);
        if (!matrix.mapRect(local)) return null;
        matrix.reset();
        viewport.transformMatrixToLocal(matrix);
        if (!matrix.mapRect(local)) return null;
        return new Bounds(local.left, local.top, local.right, local.bottom);
    }

    public static void onAppearanceChanged() {
        // Let the editor finish before reapplying the installed presentation.
        Utils.runOnMainThread(() -> {
            try {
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
        ViewGroup viewport = latestWidthViewport.get();
        if (viewport == null) return;
        for (int i = 0; i < viewport.getChildCount(); i++) {
            View window = viewport.getChildAt(i);
            if (window instanceof StableCaptionBlocks.Window) window.forceLayout();
        }
        viewport.requestLayout();
    }

    public static float scaleFontSize(View view, float size) {
        float applied = resolvedFontSize(view, size);
        if (view instanceof NativeCaptionFormatting.Window) {
            FontSize previous = fontSizes.get(view);
            if (previous == null || previous.raw != size || previous.applied != applied)
                fontSizes.put(view, new FontSize(size, applied));
        }
        return applied;
    }

    private static float resolvedFontSize(View view, float size) {
        boolean bilingual = useBilingualAppearance();
        return PublisherCaptionPolicy.scale(size, SeekBarPreference.clampToRange(
                bilingual ? Settings.BILINGUAL_CAPTION_SCALE : Settings.CAPTION_SCALE),
                PublisherCaptionPolicy.protectsWindow(view));
    }

    static void refreshBoundFontSize(View view) {
        FontSize previous = fontSizes.get(view);
        if (previous != null && view instanceof NativeCaptionFormatting.Window window
                && previous.applied != resolvedFontSize(view, previous.raw))
            window.patch_setCaptionFontSize(previous.raw);
    }

    /** Change the native presenter's font argument before the existing user-scale setter. */
    public static float publisherFontSize(ViewGroup presenter, View window, float size) {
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
            float sp = Build.VERSION.SDK_INT >= 34
                    ? TypedValue.deriveDimension(TypedValue.COMPLEX_UNIT_SP, pixels, metrics)
                    : legacyPixelsToSp(pixels, metrics);
            return Float.isFinite(sp) && sp > 0 ? sp : size;
        } catch (Exception ex) {
            Logger.printException(() -> "publisherFontSize fallback", ex);
            return size;
        }
    }

    @SuppressWarnings("deprecation")
    private static float legacyPixelsToSp(float pixels, DisplayMetrics metrics) {
        return pixels / metrics.scaledDensity;
    }

    private static boolean isCaptionPictureInPicture() {
        if (!Settings.CAPTIONS_IN_PIP.get()) return false;
        Activity activity = Utils.getActivity();
        return activity != null && activity.isInPictureInPictureMode();
    }

    /**
     * Injection point.
     */
    public static void onVideoId(String videoId) {
        if (policy.select(videoId)) remeasure();
    }

    /**
     * Injection point.
     */
    public static List<VideoFormat.FormatInterface> onFormats(
            String videoId, List<VideoFormat.FormatInterface> formats) {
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
            if (bestArea > 0 && policy.record(videoId, bestWidth, bestHeight)) {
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
        try {
            if (latestView.get() != view) latestView = new WeakReference<>(view);
            PlayerType type = PlayerType.getCurrent();
            final boolean landscapeTransition = type == PlayerType.WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN
                    && view.getResources().getConfiguration().orientation
                    == Configuration.ORIENTATION_LANDSCAPE;
            final boolean fullscreenFit = (type == PlayerType.WATCH_WHILE_FULLSCREEN || landscapeTransition)
                    && !isCaptionPictureInPicture()
                    && Settings.FULLSCREEN_VIDEO_SCALE.get() == FullscreenVideoScalePatch.VideoScaleMode.DEFAULT;
            return policy.height(width, height, fullscreenFit, landscapeTransition);
        } catch (Exception ex) {
            Logger.printException(() -> "normalizeHeight failure", ex);
            return height;
        }
    }

    /** A paused cue must be resized even when no new subtitle or format arrives. */
    public static synchronized void onPresentationChanged() {
        CaptionPlaybackTrace.playerState();
        final boolean fullscreen = PlayerType.getCurrent() == PlayerType.WATCH_WHILE_FULLSCREEN;
        final boolean regular = isRegularCaptionViewport();
        final boolean compact = isCompactCaptionViewport();
        FullscreenVideoScalePatch.VideoScaleMode scale = Settings.FULLSCREEN_VIDEO_SCALE.get();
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
            refreshVideoBounds(latestWidthViewport.get());
        });
    }
}
