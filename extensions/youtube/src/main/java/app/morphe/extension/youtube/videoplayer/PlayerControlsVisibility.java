/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6359
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.videoplayer;

import android.view.View;
import android.view.ViewTreeObserver;
import android.view.animation.AnimationUtils;

import java.lang.ref.WeakReference;
import java.util.function.Supplier;

import app.morphe.extension.shared.Utils;

/**
 * Fades a view that is outside the player controls, such as the skip button of SponsorBlock,
 * in and out together with them, or on its own.
 */
public final class PlayerControlsVisibility {

    public enum ButtonVisibility {
        ENABLED,
        DISABLED,
        FORCE_SHOW
    }

    private static final float FADE_DURATION_MILLISECONDS = 150;

    /**
     * Settings button of the app. The app fades the player controls one by one.
     */
    private static WeakReference<View> sourceButtonRef = new WeakReference<>(null);

    private PlayerControlsVisibility() {
    }

    /**
     * @param controlsView Root view of the player controls.
     */
    static void setControls(View controlsView) {
        View sourceButton = sourceButtonRef.get();
        // The controls are created again if the activity is.
        if (sourceButton == null || !sourceButton.isAttachedToWindow()) {
            sourceButtonRef = new WeakReference<>(
                    Utils.getChildViewByResourceName(controlsView, "player_overflow_button"));
        }
    }

    /**
     * The supplier is read each time the window is drawn, so the window must be drawn after its value changes.
     */
    public static void follow(View view, Supplier<ButtonVisibility> visibility) {
        view.setVisibility(View.GONE);
        view.getViewTreeObserver().addOnPreDrawListener(new Follower(view, visibility));
    }

    private static final class Follower implements ViewTreeObserver.OnPreDrawListener {
        /**
         * The listener stays with the window, which can outlive the view.
         */
        private final WeakReference<View> viewRef;
        private final Supplier<ButtonVisibility> visibility;
        /**
         * Time of the last frame of the fade, or zero if the view is not fading.
         */
        private long lastFrameTime;

        private Follower(View view, Supplier<ButtonVisibility> visibility) {
            viewRef = new WeakReference<>(view);
            this.visibility = visibility;
        }

        @Override
        public boolean onPreDraw() {
            View view = viewRef.get();
            if (view != null) {
                update(view);
            }
            return true;
        }

        private void update(View view) {
            View sourceButton = sourceButtonRef.get();
            final float targetAlpha = switch (visibility.get()) {
                case ENABLED -> sourceButton != null && sourceButton.getVisibility() == View.VISIBLE
                        ? sourceButton.getAlpha()
                        : 0;
                case DISABLED -> 0;
                case FORCE_SHOW -> 1;
            };

            // The view must not be used while it fades out.
            final boolean enabled = targetAlpha > 0;
            if (view.isEnabled() != enabled) {
                view.setEnabled(enabled);
            }

            float alpha = view.getVisibility() == View.VISIBLE ? view.getAlpha() : 0;
            if (alpha == targetAlpha) {
                lastFrameTime = 0;
            } else {
                final long now = AnimationUtils.currentAnimationTimeMillis();
                // The controls fade slower than this, so a view that is shown with them has the same alpha.
                final float step = lastFrameTime == 0 ? 0 : (now - lastFrameTime) / FADE_DURATION_MILLISECONDS;
                lastFrameTime = now;
                alpha = alpha < targetAlpha
                        ? Math.min(targetAlpha, alpha + step)
                        : Math.max(targetAlpha, alpha - step);
                // The window may have nothing else to draw.
                view.getRootView().postInvalidateOnAnimation();
            }

            if (view.getAlpha() != alpha) {
                view.setAlpha(alpha);
            }
            final int viewVisibility = alpha > 0 || enabled ? View.VISIBLE : View.GONE;
            if (view.getVisibility() != viewVisibility) {
                view.setVisibility(viewVisibility);
            }
        }
    }
}
