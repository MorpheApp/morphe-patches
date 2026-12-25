/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.shared;

import android.graphics.Bitmap;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import androidx.annotation.Nullable;

import java.util.function.Consumer;
import java.util.function.ToLongFunction;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.ambientlight.LightSurface;

/**
 * Finds the view the video is drawn on.
 */
public final class VideoSurfaces {
    /** How many layouts above a view of the player are searched for the video. */
    private static final int MAX_PLAYER_ANCESTORS = 8;

    /**
     * Asynchronous, so a copy is shown with the next frame. Other messages wait until a frame that is
     * already requested is drawn, and the copy would be shown one frame later.
     */
    private static final Handler MAIN_HANDLER = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
            ? Handler.createAsync(Looper.getMainLooper())
            : new Handler(Looper.getMainLooper());

    private VideoSurfaces() {
    }

    /**
     * @param playerView A view of the player, such as a button.
     * @return The largest shown video surface in the closest layout above the view that has one, or null.
     */
    @Nullable
    public static View findVideoSurface(View playerView) {
        return findVideoSurface(playerView, MAX_PLAYER_ANCESTORS);
    }

    /**
     * @param playerView   A view of the player, such as a button.
     * @param maxAncestors How many layouts above the view are searched, more for a view deep in the controls.
     * @return The largest shown video surface in the closest layout above the view that has one, or null.
     */
    @Nullable
    public static View findVideoSurface(View playerView, int maxAncestors) {
        ViewParent parent = playerView.getParent();
        for (int i = 0; i < maxAncestors && parent instanceof ViewGroup group;
             i++, parent = parent.getParent()) {
            View surface = findLargestSurface(group, view -> (long) view.getWidth() * view.getHeight());
            if (surface != null) return surface;
        }
        return null;
    }

    /**
     * @param view The view that is or holds the video surfaces.
     * @param area How large a video surface is. One with an area of 0 is not found.
     * @return The largest shown video surface, or null.
     */
    @Nullable
    public static View findLargestSurface(View view, ToLongFunction<View> area) {
        return findLargestSurface(view, area, null);
    }

    /**
     * @return If the view can show a video. Ambient light draws on surfaces around the video.
     */
    public static boolean isVideoSurface(View view) {
        return (view instanceof SurfaceView && !(view instanceof LightSurface)) || view instanceof TextureView;
    }

    @Nullable
    private static View findLargestSurface(View view, ToLongFunction<View> area, @Nullable View best) {
        // YouTube can hide a video surface that is being replaced by setting its alpha to 0.
        if (view.getVisibility() != View.VISIBLE || view.getAlpha() == 0) return best;

        if (isVideoSurface(view)
                && area.applyAsLong(view) > (best == null ? 0 : area.applyAsLong(best))) {
            best = view;
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                best = findLargestSurface(group.getChildAt(i), area, best);
            }
        }
        return best;
    }

    /**
     * Copies what a video surface shows, scaled to the size of the bitmap.
     *
     * @param worker   A background thread, as the copy blocks the thread before Android 14.
     * @param onCopied Called later on the main thread, with false if the video could not be copied, such as a video
     *                 with DRM.
     */
    public static void copy(View video, Bitmap bitmap, Handler worker, Consumer<Boolean> onCopied) {
        if (video instanceof SurfaceView surface) {
            worker.post(() -> {
                try {
                    if (surface.getHolder().getSurface().isValid()) {
                        PixelCopy.request(surface, bitmap,
                                result -> onCopied.accept(result == PixelCopy.SUCCESS), MAIN_HANDLER);
                        return;
                    }
                } catch (IllegalArgumentException ex) {
                    Logger.printDebug(() -> "The video surface went away during the copy", ex);
                }
                MAIN_HANDLER.post(() -> onCopied.accept(false));
            });
        } else {
            final boolean copied = video instanceof TextureView texture && texture.isAvailable()
                    && texture.getBitmap(bitmap) != null;
            MAIN_HANDLER.post(() -> onCopied.accept(copied));
        }
    }
}
