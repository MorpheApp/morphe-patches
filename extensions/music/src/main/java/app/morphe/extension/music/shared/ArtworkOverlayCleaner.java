/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6652
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared;

import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;

/**
 * Hides the views of the app that are drawn at the bounds of the player artwork, such as the
 * dimming of the double tap to seek overlay, while a patch draws its own artwork there.
 * <p>
 * More than one patch can hide the same views, such as the Apple Music player and the Canvas
 * player background. A view is restored only once no patch needs it hidden anymore.
 */
public final class ArtworkOverlayCleaner {

    /**
     * How deep views drawn over the artwork are searched.
     */
    private static final int MAX_OVERLAY_DEPTH = 5;
    /**
     * ImageView of the double tap to seek overlay that dims the artwork.
     */
    private static final int DARK_BACKGROUND_ID =
            ResourceUtils.getIdentifier(ResourceType.ID, "dark_background");
    private static final String PATCH_VIEW_PREFIX = "app.morphe.";
    /**
     * How much the bounds of a view may differ from the artwork to count as the same.
     */
    public static final float BOUNDS_TOLERANCE = 0.15f;

    private static final Map<View, Float> originalAlphas = new IdentityHashMap<>();
    private static final Map<View, Drawable> originalBackgrounds = new IdentityHashMap<>();
    private static final Map<View, Drawable> originalForegrounds = new IdentityHashMap<>();
    /**
     * Views hidden for each owner.
     */
    private static final Map<Object, Set<View>> ownerViews = new IdentityHashMap<>();

    // Reused for each frame.
    private static final int[] artworkLocation = new int[2];
    private static final int[] viewLocation = new int[2];

    private ArtworkOverlayCleaner() {
    }

    /**
     * The app keeps a black box with the bounds of the player artwork behind it,
     * which shows through the faded edge of the new artwork.
     *
     * @param owner   Identifies the caller in {@link #restore(Object)}.
     * @param artwork The view of the patch that draws the artwork.
     */
    public static void hideViewsBehind(Object owner, ImageView thumbnail, ViewGroup playerPage, View artwork) {
        hideBackground(owner, thumbnail);
        hideForeground(owner, thumbnail);

        View path = thumbnail;
        while (path != playerPage && path.getParent() instanceof ViewGroup group) {
            // Only views drawn before the artwork, which are behind it.
            for (int i = 0, end = group.indexOfChild(path); i < end; i++) {
                View child = group.getChildAt(i);
                if (child != artwork && hasArtworkBounds(child, thumbnail)) hideView(owner, child);
            }
            // A parent can't be made transparent, so only its background is removed.
            if (group != playerPage && hasArtworkBounds(group, thumbnail)) hideBackground(owner, group);
            path = group;
        }
    }

    /**
     * The double tap to seek overlay darkens a box where the player artwork was.
     * Only its dimming is removed. Touches and text are not changed.
     *
     * @param owner Identifies the caller in {@link #restore(Object)}.
     */
    public static void clearViewsAbove(Object owner, ImageView thumbnail, ViewGroup playerPage) {
        View path = thumbnail;
        while (path != playerPage && path.getParent() instanceof ViewGroup group) {
            for (int i = group.indexOfChild(path) + 1, count = group.getChildCount(); i < count; i++) {
                clearDimming(owner, thumbnail, group.getChildAt(i), 0);
            }
            path = group;
        }
    }

    /**
     * Restores the views that the owner hid, which no other owner needs hidden.
     */
    public static void restore(Object owner) {
        Set<View> views = ownerViews.remove(owner);
        if (views == null) return;

        for (View view : views) {
            if (isUsedByOtherOwner(view)) continue;

            Float alpha = originalAlphas.remove(view);
            if (alpha != null) view.setAlpha(alpha);
            Drawable background = originalBackgrounds.remove(view);
            if (background != null) view.setBackground(background);
            Drawable foreground = originalForegrounds.remove(view);
            if (foreground != null) view.setForeground(foreground);
        }
    }

    /**
     * @return If the view was added by a patch, such as the artwork itself.
     */
    public static boolean isPatchView(View view) {
        return view.getClass().getName().startsWith(PATCH_VIEW_PREFIX);
    }

    private static void clearDimming(Object owner, ImageView thumbnail, View view, int depth) {
        if (view.getVisibility() != View.VISIBLE || isPatchView(view)) return;

        final boolean matches = hasArtworkBounds(view, thumbnail);
        if (matches) {
            hideBackground(owner, view);
            hideForeground(owner, view);
        }

        if (view instanceof ViewGroup group) {
            if (depth >= MAX_OVERLAY_DEPTH) return;
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                clearDimming(owner, thumbnail, group.getChildAt(i), depth + 1);
            }
        } else if (matches && !(view instanceof TextView)
                // Other images are not dimming, such as the thumbnail of an upcoming live stream.
                && (!(view instanceof ImageView) || view.getId() == DARK_BACKGROUND_ID)) {
            hideView(owner, view);
        }
    }

    private static void hideView(Object owner, View view) {
        if (!originalAlphas.containsKey(view)) {
            originalAlphas.put(view, view.getAlpha());
            Logger.printDebug(() -> "Hiding view at the artwork: " + view);
        }
        addOwnerView(owner, view);
        if (view.getAlpha() != 0) view.setAlpha(0);
    }

    private static void hideBackground(Object owner, View view) {
        Drawable background = view.getBackground();
        if (background != null) {
            originalBackgrounds.put(view, background);
            view.setBackground(null);
        }
        if (originalBackgrounds.containsKey(view)) addOwnerView(owner, view);
    }

    private static void hideForeground(Object owner, View view) {
        Drawable foreground = view.getForeground();
        if (foreground != null) {
            originalForegrounds.put(view, foreground);
            view.setForeground(null);
        }
        if (originalForegrounds.containsKey(view)) addOwnerView(owner, view);
    }

    private static void addOwnerView(Object owner, View view) {
        Set<View> views = ownerViews.get(owner);
        if (views == null) {
            views = Collections.newSetFromMap(new IdentityHashMap<>());
            ownerViews.put(owner, views);
        }
        views.add(view);
    }

    private static boolean isUsedByOtherOwner(View view) {
        for (Set<View> views : ownerViews.values()) {
            if (views.contains(view)) return true;
        }
        return false;
    }

    /**
     * @return If the view is about as large as the player artwork and at the same place.
     * Larger views, such as the player background, are kept.
     */
    private static boolean hasArtworkBounds(View view, ImageView thumbnail) {
        view.getLocationInWindow(viewLocation);
        thumbnail.getLocationInWindow(artworkLocation);
        final int width = thumbnail.getWidth();
        final int height = thumbnail.getHeight();
        final float toleranceX = width * BOUNDS_TOLERANCE;
        final float toleranceY = height * BOUNDS_TOLERANCE;

        return Math.abs(view.getWidth() - width) <= toleranceX
                && Math.abs(view.getHeight() - height) <= toleranceY
                && Math.abs(viewLocation[0] - artworkLocation[0]) <= toleranceX
                && Math.abs(viewLocation[1] - artworkLocation[1]) <= toleranceY;
    }
}
