/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/4149
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.app.Activity;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Build;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.FullscreenVideoScalePatch;
import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy.Bounds;
import app.morphe.extension.youtube.shared.PlayerType;

/** Resolves the video aperture and presenter clip from the same watched player, window and transform. */
final class CaptionVideoGeometry {
    static final CaptionViewportPolicy formats = new CaptionViewportPolicy();
    private static WeakReference<View> videoPlayer = new WeakReference<>(null);
    private static WeakReference<ViewGroup> watchViewport = new WeakReference<>(null);
    @Nullable private static Bounds transformedVideo;

    private CaptionVideoGeometry() {}

    @Nullable
    static ViewGroup viewport() {
        return watchViewport.get();
    }

    static boolean bindViewport(ViewGroup viewport) {
        if (viewport == viewport()) return false;
        watchViewport = new WeakReference<>(viewport);
        return true;
    }

    /** The community overlay and caption presenter can be siblings, even when paused. */
    static void requestCaptionLayout() {
        ViewGroup viewport = viewport();
        if (viewport != null) viewport.requestLayout();
    }

    static boolean sharesPlayer(@Nullable View player, ViewGroup viewport) {
        return player != null && player == videoPlayer.get() && viewport == viewport()
                && sharedPlayerClip(player, viewport) != null;
    }

    static boolean bindPlayer(View player, @Nullable ViewGroup viewport) {
        View previous = videoPlayer.get();
        if (previous == player) return true;
        if (viewport != null && previous != null && sharedPlayerClip(previous, viewport) != null
                && sharedPlayerClip(player, viewport) == null) return false;
        videoPlayer = new WeakReference<>(player);
        transformedVideo = null;
        return true;
    }

    static boolean updateTransform(@Nullable View player, @Nullable Bounds content, boolean matrixChanged) {
        if (player == null || videoPlayer.get() != player || !matrixChanged && Objects.equals(transformedVideo, content)) return false;
        transformedVideo = content;
        return true;
    }

    @Nullable
    static Bounds bounds(ViewGroup viewport, double aspect) {
        return resolveBounds(videoPlayer.get(), viewport, aspect);
    }

    static boolean isRegularCaptionViewport() {
        // Android can enter PiP while the native player still reports the watch layout.
        return PlayerType.getCurrent().isMaximizedOrFullscreen() && !isCaptionPictureInPicture();
    }

    static boolean isCompactCaptionViewport() {
        return PlayerType.getCurrent() == PlayerType.WATCH_WHILE_MINIMIZED || isCaptionPictureInPicture();
    }

    static boolean isCaptionPictureInPicture() {
        if (PlayerType.getCurrent() == PlayerType.WATCH_WHILE_PICTURE_IN_PICTURE) return true;
        Activity activity = Utils.getActivity();
        return activity != null && activity.isInPictureInPictureMode();
    }

    @Nullable
    static Bounds communityVideoBounds(ViewGroup host) {
        Bounds content = resolveBounds(host, host, formats.aspect());
        return content == null ? null : content.pixelAperture();
    }

    @Nullable
    private static Rect sharedPlayerClip(View player, ViewGroup viewport) {
        if (!player.isAttachedToWindow() || !viewport.isAttachedToWindow() || !player.isShown() || !viewport.isShown()
                || player.getRootView() != viewport.getRootView()) return null;
        Rect playerVisible = new Rect(), captionVisible = new Rect();
        if (!player.getGlobalVisibleRect(playerVisible) || !viewport.getGlobalVisibleRect(captionVisible)) return null;
        final boolean matched = isDescendant(viewport, player)
                || playerVisible.contains(captionVisible.centerX(), captionVisible.centerY())
                || captionVisible.contains(playerVisible.centerX(), playerVisible.centerY());
        return matched && playerVisible.intersect(captionVisible) ? playerVisible : null;
    }

    @Nullable
    private static Bounds resolveBounds(@Nullable View player, ViewGroup viewport, double aspect) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return unavailable("android-9-or-older");
        if (!(player instanceof FullscreenVideoScalePatch.PlayerViewInterface playerView)) {
            return unavailable("missing-watch-player");
        }
        Rect clip = sharedPlayerClip(player, viewport);
        if (clip == null) return unavailable("player-viewport-do-not-overlap");

        View contentView = player;
        Bounds content = player == videoPlayer.get() ? transformedVideo : null;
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
                if (!surfaces.isEmpty()) return unavailable("ambiguous-video-surfaces");
                contentView = renderer;
                content = CaptionViewportPolicy.fit(renderer.getWidth(), renderer.getHeight(), aspect);
                source = "format-fit";
                if (content == null) {
                    return unavailable("no-surface-or-format");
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

    @Nullable
    private static Bounds unavailable(String reason) {
        if (CaptionWidthTrace.enabled()) {
            CaptionWidthTrace.log("geometry", "unavailable=" + reason + " playerType=" + PlayerType.getCurrent());
        }
        return null;
    }

    /** Maps the visible presenter and its ancestor clips into native viewport coordinates. */
    @Nullable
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
}
