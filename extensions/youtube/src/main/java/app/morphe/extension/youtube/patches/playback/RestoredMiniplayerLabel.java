/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5436
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.playback;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.LocaleList;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.ViewDirection;
import app.morphe.extension.youtube.patches.MiniplayerPatch;
import app.morphe.extension.youtube.shared.PlayerType;

/** Draws the restored session label above the visible floating player. */
public final class RestoredMiniplayerLabel implements ViewTreeObserver.OnPreDrawListener,
        View.OnAttachStateChangeListener {
    private static final int RESUME_LABEL_ID =
            ResourceUtils.getStringIdentifier("continue_watching_ready_to_resume");
    private static final int LABEL_TEXT_SIZE_SP = 10;
    private static final int LABEL_BACKGROUND_COLOR = 0xE6212121;

    private static final int RIVE_ANIMATION_ID = ResourceUtils.getIdIdentifier("rive_animation");

    private static volatile WeakReference<RestoredMiniplayerLabel> currentRef = new WeakReference<>(null);
    private static volatile boolean splashScreenShowing;
    private static volatile WeakReference<View> splashAnimationView = new WeakReference<>(null);
    private static volatile boolean splashAnimationViewShown;

    private final ViewGroup decor;
    private final ViewTreeObserver observer;
    private final int watchPlayerId;
    private final Rect playerBounds = new Rect();
    private final LabelDrawable badgeLabel;
    @Nullable private LocaleList displayLocales;
    private int availableWidth;
    private int layoutDirection = -1;
    private boolean added;

    private RestoredMiniplayerLabel(ViewGroup decor) {
        this.decor = decor;
        observer = decor.getViewTreeObserver();
        watchPlayerId = ResourceUtils.getIdIdentifier("watch_player");
        badgeLabel = new LabelDrawable(createLabel());
    }

    /**
     * The label of the native startup miniplayer of YouTube Premium, translated by YouTube.
     */
    public static String resumeLabel() {
        return ResourceUtils.getString(RESUME_LABEL_ID);
    }

    public static void setBadge(TextView label, boolean visible) {
        int badge = visible ? ResourceUtils.getDrawableIdentifier("morphe_miniplayer_restore_badge") : 0;
        label.setCompoundDrawablesRelativeWithIntrinsicBounds(badge, 0, 0, 0);
        label.setCompoundDrawablePadding(visible ? Dim.dp4 : 0);
    }

    /**
     * Called when a new activity is created, before the app sets up its startup animation.
     */
    public static void resetSplashScreenShowing() {
        splashScreenShowing = false;
        splashAnimationView = new WeakReference<>(null);
        splashAnimationViewShown = false;
    }

    public static void setSplashScreenShowing(boolean showing) {
        splashScreenShowing = showing;
    }

    /**
     * Called when the app creates the startup animation view.
     */
    public static void setSplashAnimationView(@Nullable View view) {
        if (view == null) return;
        splashAnimationView = new WeakReference<>(view);
        splashAnimationViewShown = false;
    }

    /**
     * Called when the startup animation is removed from the window.
     */
    public static void onSplashScreenRemoved() {
        splashScreenShowing = false;
        refresh();
    }

    /**
     * Returns if the startup animation is still drawn. The lifetime of the animation view can
     * differ from the app callbacks that show and remove it, especially when the app is launched
     * while another app plays audio, so the view itself is checked whenever it is known.
     */
    private boolean isSplashScreenShowing() {
        View animationView = splashAnimationView.get();
        if (animationView != null) {
            if (animationView.getRootView() == decor) {
                boolean visible = isEffectivelyVisible(animationView);
                if (visible) splashAnimationViewShown = true;
                return visible;
            }
            if (splashAnimationViewShown) return false;
        }

        if (RIVE_ANIMATION_ID != 0) {
            View riveAnimation = decor.findViewById(RIVE_ANIMATION_ID);
            if (riveAnimation != null) {
                boolean visible = isEffectivelyVisible(riveAnimation);
                if (visible) {
                    splashAnimationView = new WeakReference<>(riveAnimation);
                    splashAnimationViewShown = true;
                    return true;
                }
                if (splashAnimationViewShown) return false;
            } else if (splashAnimationViewShown) {
                return false;
            }
        }

        return splashScreenShowing;
    }

    private boolean isEffectivelyVisible(View view) {
        if (view.getRootView() != decor) return false;
        View current = view;
        while (current != null) {
            if (!current.isShown() || current.getVisibility() != View.VISIBLE || current.getAlpha() <= 0f) {
                return false;
            }
            if (current == decor) return true;
            if (!(current.getParent() instanceof View parent)) return false;
            current = parent;
        }
        return false;
    }

    static void refresh() {
        if (currentRef.get() == null && !PlaybackSessionPatch.showRestoredMiniplayer(PlayerType.getCurrent())) return;
        Utils.runOnMainThreadNowOrLater(() -> {
            View decor = PlaybackSessionPatch.restoredMiniplayerDecor();
            RestoredMiniplayerLabel active = currentRef.get();
            if (active != null) {
                if (active.decor == decor) {
                    decor.invalidate();
                    return;
                }
                active.stop();
            }
            if (!(decor instanceof ViewGroup root) || !root.isAttachedToWindow()) return;

            var type = MiniplayerPatch.getCurrentMiniplayerType();
            if (type == MiniplayerPatch.MiniplayerType.MINIMAL_BAR
                    || type == MiniplayerPatch.MiniplayerType.MINIMAL_BAR_2
                    || type == MiniplayerPatch.MiniplayerType.CLASSIC) return;

            var presenter = new RestoredMiniplayerLabel(root);
            currentRef = new WeakReference<>(presenter);
            root.addOnAttachStateChangeListener(presenter);
            presenter.observer.addOnPreDrawListener(presenter);
            root.invalidate();
        });
    }

    private TextView createLabel() {
        var view = new TextView(decor.getContext());
        view.setTextColor(Color.WHITE);
        view.setTextSize(LABEL_TEXT_SIZE_SP);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setIncludeFontPadding(false);
        view.setPadding(Dim.dp4, Dim.dp2, Dim.dp4, Dim.dp2);
        var background = new GradientDrawable();
        background.setColor(LABEL_BACKGROUND_COLOR);
        background.setCornerRadius(Dim.dp4);
        view.setBackground(background);
        setBadge(view, true);
        return view;
    }

    @Override public boolean onPreDraw() {
        if (PlaybackSessionPatch.restoredMiniplayerDecor() != decor) {
            stop();
            return true;
        }

        // The label is drawn in the window overlay, which the app's startup animation covers.
        if (isSplashScreenShowing()) {
            removeLabel();
            return true;
        }

        View player = findVisiblePlayer();
        if (player == null) {
            removeLabel();
            return true;
        }

        int margin = Dim.dp6;
        int width = playerBounds.width() - 2 * margin;
        if (width <= 0 || playerBounds.height() <= 2 * margin) {
            removeLabel();
            return true;
        }
        TextView label = badgeLabel.label;
        LocaleList locales = player.getResources().getConfiguration().getLocales();
        int direction = player.getLayoutDirection();
        if (width != availableWidth || direction != layoutDirection || !locales.equals(displayLocales)) {
            measureLabel(label, resumeLabel(), direction, width);
            availableWidth = width;
            layoutDirection = direction;
            displayLocales = locales;
            badgeLabel.invalidateSelf();
        }
        placeLabel(badgeLabel, playerBounds, label.getWidth(), label.getHeight(), margin,
                ViewDirection.isRightToLeft(player));
        if (!added) {
            // The decor overlay stays above video surfaces and has no touch targets.
            decor.getOverlay().add(badgeLabel);
            added = true;
            Logger.printDebug(() -> "Showing restored miniplayer label at " + badgeLabel.getBounds());
        }
        return true;
    }

    static void measureLabel(TextView label, CharSequence text, int direction, int width) {
        // The drawable draws this unattached TextView. Android needs layout parameters
        // when text changes after the first layout, even without a parent.
        if (label.getLayoutParams() == null) {
            label.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        label.setLayoutDirection(direction);
        label.setText(text, TextView.BufferType.NORMAL);
        label.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        label.layout(0, 0, label.getMeasuredWidth(), label.getMeasuredHeight());
    }

    static void placeLabel(Drawable badge, Rect player, int width, int height, int margin, boolean rtl) {
        int left = rtl ? player.right - margin - width : player.left + margin;
        int bottom = player.bottom - margin;
        badge.setBounds(left, bottom - height, left + width, bottom);
    }

    @Nullable
    private View findVisiblePlayer() {
        View player = watchPlayerId == 0 ? null : decor.findViewById(watchPlayerId);
        if (isVisiblePlayer(player)) {
            return player;
        }
        player = PlaybackSessionPatch.observedWatchPlayer();
        return isVisiblePlayer(player) ? player : null;
    }

    private boolean isVisiblePlayer(@Nullable View player) {
        return player != null && player.getRootView() == decor && player.isShown()
                && player.getGlobalVisibleRect(playerBounds);
    }

    private void removeLabel() {
        if (!added) return;
        decor.getOverlay().remove(badgeLabel);
        added = false;
    }

    private void stop() {
        removeLabel();
        if (observer.isAlive()) observer.removeOnPreDrawListener(this);
        decor.removeOnAttachStateChangeListener(this);
        if (currentRef.get() == this) currentRef = new WeakReference<>(null);
    }

    @Override public void onViewAttachedToWindow(@NonNull View view) { }
    @Override public void onViewDetachedFromWindow(@NonNull View view) { stop(); }

    private static final class LabelDrawable extends Drawable {
        private final TextView label;

        private LabelDrawable(TextView label) {
            this.label = label;
        }

        @Override public void draw(Canvas canvas) {
            int save = canvas.save();
            canvas.translate(getBounds().left, getBounds().top);
            label.draw(canvas);
            canvas.restoreToCount(save);
        }

        @Override public void setAlpha(int alpha) { label.setAlpha(alpha / 255f); }
        @Override public void setColorFilter(@Nullable ColorFilter colorFilter) { }
        @Deprecated
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
