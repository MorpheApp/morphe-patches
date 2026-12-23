/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.shared;

import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import androidx.annotation.Nullable;

import app.morphe.extension.youtube.ambientlight.LightSurface;

/**
 * Finds the view the video is drawn on.
 */
public final class VideoSurfaces {
    /** How many layouts above a view of the player are searched for the video. */
    private static final int MAX_PLAYER_ANCESTORS = 8;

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
            View surface = findLargestSurface(group, null);
            if (surface != null) return surface;
        }
        return null;
    }

    /**
     * @return If the view can show a video. Ambient light draws on surfaces around the video.
     */
    public static boolean isVideoSurface(View view) {
        return (view instanceof SurfaceView && !(view instanceof LightSurface)) || view instanceof TextureView;
    }

    @Nullable
    private static View findLargestSurface(View view, @Nullable View best) {
        // YouTube can hide a video surface that is being replaced by setting its alpha to 0.
        if (view.getVisibility() != View.VISIBLE || view.getAlpha() == 0) return best;

        if (isVideoSurface(view)) {
            final long area = (long) view.getWidth() * view.getHeight();
            if (area > 0 && (best == null || area > (long) best.getWidth() * best.getHeight())) {
                best = view;
            }
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                best = findLargestSurface(group.getChildAt(i), best);
            }
        }
        return best;
    }
}
