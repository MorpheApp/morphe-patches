/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared;

import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.IdentityHashMap;
import java.util.Map;

import app.morphe.extension.shared.Logger;

/**
 * Hides the dimming that the app draws at the bounds of the player artwork, such as the double
 * tap to seek overlay, while a patch draws its own artwork in the same place.
 */
public final class ArtworkOverlayCleaner {

    /**
     * How deep views drawn over the artwork are searched.
     */
    private static final int MAX_OVERLAY_DEPTH = 5;
    private static final String PATCH_VIEW_PREFIX = "app.morphe.";
    /**
     * How much the bounds of a view may differ from the artwork to count as the same.
     */
    private static final float BOUNDS_TOLERANCE = 0.15f;

    private final ImageView thumbnail;
    private final Map<View, Float> hiddenAlphas = new IdentityHashMap<>();
    private final Map<View, Drawable> hiddenBackgrounds = new IdentityHashMap<>();
    private final Map<View, Drawable> hiddenForegrounds = new IdentityHashMap<>();
    private final int[] thumbnailLocation = new int[2];
    private final int[] viewLocation = new int[2];

    public ArtworkOverlayCleaner(ImageView thumbnail) {
        this.thumbnail = thumbnail;
    }

    /**
     * The app keeps a black box with the bounds of the player artwork behind it,
     * which shows through the faded edge of the new artwork.
     */
    public void hideViewsBehind(ViewGroup playerPage, View artwork) {
        hideBackground(thumbnail);
        hideForeground(thumbnail);

        View path = thumbnail;
        while (path != playerPage && path.getParent() instanceof ViewGroup group) {
            // Only views drawn before the artwork, which are behind it.
            for (int i = 0, end = group.indexOfChild(path); i < end; i++) {
                View child = group.getChildAt(i);
                if (child != artwork && hasArtworkBounds(child)) hideView(child);
            }
            // A parent can't be made transparent, so only its background is removed.
            if (group != playerPage && hasArtworkBounds(group)) hideBackground(group);
            path = group;
        }
    }

    /**
     * The double tap to seek overlay darkens a box where the player artwork was.
     * Only its dimming is removed. Touches and text are not changed.
     */
    public void clearViewsAbove(ViewGroup playerPage) {
        View path = thumbnail;
        while (path != playerPage && path.getParent() instanceof ViewGroup group) {
            for (int i = group.indexOfChild(path) + 1, count = group.getChildCount(); i < count; i++) {
                clearDimming(group.getChildAt(i), 0);
            }
            path = group;
        }
    }

    private void clearDimming(View view, int depth) {
        if (view.getVisibility() != View.VISIBLE || isPatchView(view)) return;

        final boolean matches = hasArtworkBounds(view);
        if (matches) {
            hideBackground(view);
            hideForeground(view);
        }

        if (view instanceof ViewGroup group) {
            if (depth >= MAX_OVERLAY_DEPTH) return;
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                clearDimming(group.getChildAt(i), depth + 1);
            }
        } else if (matches && !(view instanceof TextView) && !(view instanceof ImageView)) {
            hideView(view);
        }
    }

    /**
     * @return If the view was added by a patch, such as the artwork itself.
     */
    private static boolean isPatchView(View view) {
        return view.getClass().getName().startsWith(PATCH_VIEW_PREFIX);
    }

    private void hideView(View view) {
        if (!hiddenAlphas.containsKey(view)) {
            hiddenAlphas.put(view, view.getAlpha());
            Logger.printDebug(() -> "Hiding view at the artwork: " + view);
        }
        if (view.getAlpha() != 0) view.setAlpha(0);
    }

    private void hideBackground(View view) {
        Drawable background = view.getBackground();
        if (background == null) return;
        hiddenBackgrounds.put(view, background);
        view.setBackground(null);
    }

    private void hideForeground(View view) {
        Drawable foreground = view.getForeground();
        if (foreground == null) return;
        hiddenForegrounds.put(view, foreground);
        view.setForeground(null);
    }

    /**
     * @return If the view is about as large as the player artwork and at the same place.
     * Larger views, such as the player background, are kept.
     */
    private boolean hasArtworkBounds(View view) {
        view.getLocationInWindow(viewLocation);
        thumbnail.getLocationInWindow(thumbnailLocation);
        final int width = thumbnail.getWidth();
        final int height = thumbnail.getHeight();
        final float toleranceX = width * BOUNDS_TOLERANCE;
        final float toleranceY = height * BOUNDS_TOLERANCE;

        return Math.abs(view.getWidth() - width) <= toleranceX
                && Math.abs(view.getHeight() - height) <= toleranceY
                && Math.abs(viewLocation[0] - thumbnailLocation[0]) <= toleranceX
                && Math.abs(viewLocation[1] - thumbnailLocation[1]) <= toleranceY;
    }

    public void restore() {
        for (Map.Entry<View, Float> entry : hiddenAlphas.entrySet()) {
            entry.getKey().setAlpha(entry.getValue());
        }
        for (Map.Entry<View, Drawable> entry : hiddenBackgrounds.entrySet()) {
            entry.getKey().setBackground(entry.getValue());
        }
        for (Map.Entry<View, Drawable> entry : hiddenForegrounds.entrySet()) {
            entry.getKey().setForeground(entry.getValue());
        }
        hiddenAlphas.clear();
        hiddenBackgrounds.clear();
        hiddenForegrounds.clear();
    }
}
