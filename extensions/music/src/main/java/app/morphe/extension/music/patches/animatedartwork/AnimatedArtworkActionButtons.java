/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5858
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.animatedartwork;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.ImageView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.ui.glass.GlassCapsuleDrawable;

/** Applies the optional glass style to the full player's action buttons, independently of artwork. */
final class AnimatedArtworkActionButtons implements ViewTreeObserver.OnPreDrawListener,
        View.OnAttachStateChangeListener {

    private static final int PLAYER_PAGE_ID = ResourceUtils.getIdentifier(ResourceType.ID, "player_page");
    private static final int ACTION_BAR_ID = ResourceUtils.getIdentifier(ResourceType.ID, "video_action_bar");
    private static final AnimatedArtworkActionButtons INSTANCE = new AnimatedArtworkActionButtons();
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
            return true;
        }
    };

    private final Map<View, Drawable> originalBackgrounds = new IdentityHashMap<>();
    private WeakReference<ImageView> thumbnailRef = new WeakReference<>(null);
    private WeakReference<View> rootRef = new WeakReference<>(null);
    @Nullable
    private ViewTreeObserver observer;

    private AnimatedArtworkActionButtons() {
    }

    static void setPlayerThumbnail(ImageView thumbnail) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            INSTANCE.track(thumbnail);
        } else {
            thumbnail.post(() -> INSTANCE.track(thumbnail));
        }
    }

    private void track(ImageView thumbnail) {
        try {
            ImageView previous = thumbnailRef.get();
            if (previous != thumbnail) {
                unregisterObserver();
                restoreBackgrounds();
                if (previous != null) previous.removeOnAttachStateChangeListener(this);
                thumbnailRef = new WeakReference<>(thumbnail);
                thumbnail.addOnAttachStateChangeListener(this);
            }
            if (thumbnail.isAttachedToWindow()) registerObserver(thumbnail);
        } catch (Exception ex) {
            Logger.printException(() -> "Action button style registration failure", ex);
        }
    }

    private void registerObserver(ImageView thumbnail) {
        View root = thumbnail.getRootView();
        ViewTreeObserver next = root.getViewTreeObserver();
        if (observer == next && next.isAlive()) {
            rootRef = new WeakReference<>(root);
            update();
            return;
        }

        unregisterObserver();
        restoreBackgrounds();
        rootRef = new WeakReference<>(root);
        observer = next;
        if (next.isAlive()) next.addOnPreDrawListener(this);
        update();
    }

    @Override
    public boolean onPreDraw() {
        try {
            update();
        } catch (Exception ex) {
            Logger.printException(() -> "Action button style update failure", ex);
        }
        return true;
    }

    private void update() {
        View root = rootRef.get();
        if (!Settings.IMPROVED_ACTION_BUTTONS.get() || root == null || !root.isShown() || ACTION_BAR_ID == 0) {
            restoreBackgrounds();
            return;
        }

        View playerPage = findPlayerPage(thumbnailRef.get());
        View actionBarView = playerPage == null ? null : playerPage.findViewById(ACTION_BAR_ID);
        if (actionBarView == null) actionBarView = root.findViewById(ACTION_BAR_ID);
        if (!(actionBarView instanceof ViewGroup actionBar) || !actionBar.isShown()) {
            restoreBackgrounds();
            return;
        }

        ViewGroup itemsHost = findActionBarItemsHost(actionBar);
        if (itemsHost == null) {
            restoreBackgrounds();
            return;
        }

        List<View> buttons = new ArrayList<>();
        collectClickableLeaves(itemsHost, buttons);
        for (View previous : new ArrayList<>(originalBackgrounds.keySet())) {
            if (!buttons.contains(previous)) restoreBackground(previous);
        }
        for (View button : buttons) {
            if (!originalBackgrounds.containsKey(button)) {
                originalBackgrounds.put(button, button.getBackground());
                button.setBackground(createGlassBackground(button));
            }
        }
    }

    @Nullable
    private static View findPlayerPage(@Nullable View thumbnail) {
        for (View view = thumbnail; view != null; ) {
            if (view.getId() == PLAYER_PAGE_ID) return view;
            ViewParent parent = view.getParent();
            view = parent instanceof View parentView ? parentView : null;
        }
        return null;
    }

    @Nullable
    private static ViewGroup findActionBarItemsHost(View view) {
        if (!(view instanceof ViewGroup group)) return null;
        if (group.getChildCount() >= 2 && findFirstClickable(group.getChildAt(0)) != null
                && findFirstClickable(group.getChildAt(1)) != null) {
            return group;
        }
        for (int i = 0; i < group.getChildCount(); i++) {
            ViewGroup found = findActionBarItemsHost(group.getChildAt(i));
            if (found != null) return found;
        }
        return null;
    }

    @Nullable
    private static View findFirstClickable(View view) {
        if (view.isClickable() && view.getVisibility() == View.VISIBLE) return view;
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findFirstClickable(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void collectClickableLeaves(View view, List<View> buttons) {
        int descendantsBefore = buttons.size();
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                collectClickableLeaves(group.getChildAt(i), buttons);
            }
        }
        if (buttons.size() == descendantsBefore && view.isClickable() && view.getVisibility() == View.VISIBLE) {
            buttons.add(view);
        }
    }

    private Drawable createGlassBackground(View button) {
        float density = button.getResources().getDisplayMetrics().density;
        float radius = 1000f * density;
        GlassCapsuleDrawable glass = new GlassCapsuleDrawable(button, GLASS_HOST, 0.65f, true, 0.9f);
        glass.setTintColor(Color.LTGRAY);

        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(radius);
        return new RippleDrawable(ColorStateList.valueOf(0x55FFFFFF), glass, mask);
    }

    private void restoreBackground(View button) {
        if (!originalBackgrounds.containsKey(button)) return;
        button.setBackground(originalBackgrounds.remove(button));
    }

    private void restoreBackgrounds() {
        for (View button : new ArrayList<>(originalBackgrounds.keySet())) restoreBackground(button);
    }

    private void unregisterObserver() {
        ViewTreeObserver previous = observer;
        observer = null;
        if (previous != null && previous.isAlive()) previous.removeOnPreDrawListener(this);
        rootRef = new WeakReference<>(null);
    }

    @Override
    public void onViewAttachedToWindow(View view) {
        if (view instanceof ImageView thumbnail) registerObserver(thumbnail);
    }

    @Override
    public void onViewDetachedFromWindow(View view) {
        unregisterObserver();
        restoreBackgrounds();
    }
}
