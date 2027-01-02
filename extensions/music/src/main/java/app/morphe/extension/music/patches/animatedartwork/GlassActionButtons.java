/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6024
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.animatedartwork;

import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import app.morphe.extension.music.shared.PlayerActionBar;
import app.morphe.extension.music.shared.PlayerPage;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.theme.ThemeColorPatch;
import app.morphe.extension.shared.ui.glass.GlassBackdrop;
import app.morphe.extension.shared.ui.glass.GlassCapsuleDrawable;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlass;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassNavBar;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassPlace;

/**
 * Draws the action buttons of the full player, such as like and share, as glass capsules,
 * so they stay readable over animated artwork. It works without any animated artwork enabled.
 * <p>
 * The buttons are Litho views that the app can rebind or reuse elsewhere at any time, so the buttons
 * are checked before each frame, and a view that left the action bar gets its own background back.
 */
public final class GlassActionButtons implements ViewTreeObserver.OnPreDrawListener,
        View.OnAttachStateChangeListener {

    private static final int ACTION_BAR_ID = ResourceUtils.getIdentifier(ResourceType.ID, "video_action_bar");

    private static final float GLASS_OPACITY_SCALE = 0.65f;
    private static final float GLASS_RIM_SCALE = 0.9f;
    private static final int RIPPLE_COLOR = 0x55FFFFFF;
    /**
     * Larger than any button, as the corner radius is limited to half the height, so the ripple is a pill.
     */
    private static final float RIPPLE_CORNER_RADIUS = 10_000;

    /**
     * The buttons are inside the player page, whose background is behind them.
     */
    private static final LiquidGlassPlace LIQUID_GLASS =
            new LiquidGlassPlace(LiquidGlassPlace.Kind.ACTION_BUTTON, 0, 0, true, null);

    private static final GlassCapsuleDrawable.Host GLASS_HOST = new GlassCapsuleDrawable.Host() {
        @Override
        public void getCapsule(Rect bounds, RectF capsule) {
            capsule.set(bounds);
        }

        @Nullable
        @Override
        public View getSelectedTabView() {
            return null;
        }

        @Override
        public boolean isOverVideo() {
            // The liquid glass bends the player background, the other glass lets it show through.
            return !LiquidGlass.isBending();
        }

        @Nullable
        @Override
        public GlassBackdrop.SurfaceDrawer getSurfaceDrawer() {
            return LiquidGlass.isBending() ? AnimatedArtworkPatch.PlayerBackgroundDrawer.INSTANCE : null;
        }

        @Override
        public boolean drawCapsule(GlassCapsuleDrawable drawable, Canvas canvas, RectF capsule) {
            return LiquidGlassNavBar.draw(LIQUID_GLASS, drawable, this, canvas, capsule);
        }
    };

    private static final GlassActionButtons INSTANCE = new GlassActionButtons();

    /**
     * The background the app gave a button, and the glass background it has instead.
     */
    private record StyledButton(@Nullable Drawable original, Drawable glass) {
    }

    private final Map<View, StyledButton> styledButtons = new IdentityHashMap<>();

    /**
     * Reused by each update, so no list is made for every frame.
     */
    private final List<View> buttons = new ArrayList<>();

    private WeakReference<ImageView> thumbnailRef = new WeakReference<>(null);
    private WeakReference<View> actionBarRef = new WeakReference<>(null);

    @Nullable
    private ViewTreeObserver observer;

    private GlassActionButtons() {
    }

    /**
     * @param thumbnail Artwork of the player, used to find the player page.
     */
    static void setPlayerThumbnail(ImageView thumbnail) {
        try {
            // Inverted theme colors turn the dark glass into a gray capsule
            // with a dark rim, while the plain buttons of the app invert into light ones.
            if (ThemeColorPatch.isInverted()) return;

            INSTANCE.track(thumbnail);
        } catch (Exception ex) {
            Logger.printException(() -> "setPlayerThumbnail failure", ex);
        }
    }

    private void track(ImageView thumbnail) {
        ImageView previous = thumbnailRef.get();
        if (previous == thumbnail) return;

        if (previous != null) previous.removeOnAttachStateChangeListener(this);
        stop();
        thumbnailRef = new WeakReference<>(thumbnail);
        thumbnail.addOnAttachStateChangeListener(this);
        if (thumbnail.isAttachedToWindow()) start(thumbnail);
    }

    private void start(View thumbnail) {
        stop();
        ViewTreeObserver treeObserver = thumbnail.getViewTreeObserver();
        treeObserver.addOnPreDrawListener(this);
        observer = treeObserver;
    }

    private void stop() {
        ViewTreeObserver treeObserver = observer;
        observer = null;
        if (treeObserver != null && treeObserver.isAlive()) {
            treeObserver.removeOnPreDrawListener(this);
        }
        actionBarRef = new WeakReference<>(null);
        buttons.clear();
        restoreBackgrounds();
    }

    @Override
    public void onViewAttachedToWindow(@NonNull View view) {
        try {
            start(view);
        } catch (Exception ex) {
            Logger.printException(() -> "onViewAttachedToWindow failure", ex);
        }
    }

    @Override
    public void onViewDetachedFromWindow(@NonNull View view) {
        try {
            stop();
        } catch (Exception ex) {
            Logger.printException(() -> "onViewDetachedFromWindow failure", ex);
        }
    }

    @Override
    public boolean onPreDraw() {
        try {
            update();
        } catch (Exception ex) {
            Logger.printException(() -> "onPreDraw failure", ex);
        }
        return true;
    }

    private void update() {
        buttons.clear();
        View actionBar = findActionBar();
        if (actionBar != null && actionBar.isShown()) {
            ViewGroup itemsHost = PlayerActionBar.findItemsHost(actionBar);
            if (itemsHost != null) {
                for (int i = 0, count = itemsHost.getChildCount(); i < count; i++) {
                    collectCell(itemsHost.getChildAt(i));
                }
            }
        }
        restoreBackgrounds();

        for (View button : buttons) {
            StyledButton styled = styledButtons.get(button);
            Drawable background = button.getBackground();
            if (styled == null) {
                styled = new StyledButton(background, createGlassBackground(button));
            } else if (background != styled.glass) {
                // The app rebound the button with a new background.
                styled = new StyledButton(background, styled.glass);
            } else {
                continue;
            }
            styledButtons.put(button, styled);
            button.setBackground(styled.glass);
        }
    }

    /**
     * Collects the buttons of a cell of the action bar. Several buttons of one cell, such as like
     * and dislike, share one pill with a divider, which their parents draw and which has no background
     * to replace. So the pill gets one glass capsule, as glass behind each button shows the pill between them.
     */
    private void collectCell(View cell) {
        final int first = buttons.size();
        collectButtons(cell);
        List<View> cellButtons = buttons.subList(first, buttons.size());
        if (cellButtons.size() < 2) return;

        cellButtons.clear();
        buttons.add(findPill(cell));
    }

    /**
     * @return The first view of the cell narrower than the cell, as the cell also has the space between
     *         the cells, or the innermost view that holds all the buttons of the cell.
     */
    private static View findPill(View cell) {
        View view = cell;
        while (view.getWidth() >= cell.getWidth() && view instanceof ViewGroup group && group.getChildCount() == 1) {
            view = group.getChildAt(0);
        }
        return view;
    }

    @Nullable
    private View findActionBar() {
        View actionBar = actionBarRef.get();
        if (actionBar != null && actionBar.isAttachedToWindow()) return actionBar;

        View thumbnail = thumbnailRef.get();
        if (thumbnail == null) return null;

        // Prefer the action bar of the player page, but some layouts have it outside the page.
        View playerPage = PlayerPage.find(thumbnail);
        actionBar = playerPage == null ? null : playerPage.findViewById(ACTION_BAR_ID);
        if (actionBar == null) actionBar = thumbnail.getRootView().findViewById(ACTION_BAR_ID);
        actionBarRef = new WeakReference<>(actionBar);
        return actionBar;
    }

    /**
     * Adds the visible clickable views that have no clickable descendant.
     */
    private void collectButtons(View view) {
        final int countBefore = buttons.size();
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                collectButtons(group.getChildAt(i));
            }
        }
        if (buttons.size() == countBefore && view.isClickable() && view.getVisibility() == View.VISIBLE) {
            buttons.add(view);
        }
    }

    /**
     * @return Glass in the style of the action buttons, drawn as a capsule that fills its bounds.
     */
    public static GlassCapsuleDrawable createGlass(View view) {
        GlassCapsuleDrawable glass = new GlassCapsuleDrawable(view, GLASS_HOST, GLASS_OPACITY_SCALE, true, GLASS_RIM_SCALE);
        // The liquid glass is tinted dark, as it would hide the white icons with a light tint.
        if (!LiquidGlass.isBending()) glass.setTintColor(Color.LTGRAY);
        return glass;
    }

    private static Drawable createGlassBackground(View button) {
        GlassCapsuleDrawable glass = createGlass(button);

        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(RIPPLE_CORNER_RADIUS);
        return new RippleDrawable(ColorStateList.valueOf(RIPPLE_COLOR), glass, mask);
    }

    /**
     * Gives back the backgrounds of the views that are no longer buttons of the action bar.
     */
    private void restoreBackgrounds() {
        Iterator<Map.Entry<View, StyledButton>> iterator = styledButtons.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<View, StyledButton> entry = iterator.next();
            View view = entry.getKey();
            if (buttons.contains(view)) continue;

            StyledButton styled = entry.getValue();
            if (view.getBackground() == styled.glass) view.setBackground(styled.original);
            iterator.remove();
        }
    }
}
