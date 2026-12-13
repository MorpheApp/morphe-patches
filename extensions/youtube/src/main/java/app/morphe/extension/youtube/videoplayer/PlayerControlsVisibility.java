/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6359
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.videoplayer;

import android.view.View;

import java.lang.ref.WeakReference;
import java.util.function.Supplier;

import app.morphe.extension.shared.Utils;

/**
 * Fades a view that is outside the player controls, such as the skip button of SponsorBlock,
 * in and out together with them.
 */
public final class PlayerControlsVisibility {

    public enum ButtonVisibility {
        ENABLED,
        DISABLED,
        FORCE_SHOW
    }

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

    public static void follow(View view, Supplier<ButtonVisibility> visibility) {
        view.setVisibility(View.GONE);
        // The listener stays with the window, which can outlive the view.
        WeakReference<View> viewRef = new WeakReference<>(view);
        view.getViewTreeObserver().addOnPreDrawListener(() -> {
            View followingView = viewRef.get();
            if (followingView != null) {
                update(followingView, visibility.get());
            }
            return true;
        });
    }

    private static void update(View view, ButtonVisibility buttonVisibility) {
        View sourceButton = sourceButtonRef.get();
        if (sourceButton == null) return;

        final float alpha = switch (buttonVisibility) {
            case ENABLED -> sourceButton.getAlpha();
            case DISABLED -> 0;
            case FORCE_SHOW -> 1;
        };
        final int visibility = switch (buttonVisibility) {
            case ENABLED -> sourceButton.getVisibility();
            case DISABLED -> View.GONE;
            case FORCE_SHOW -> View.VISIBLE;
        };

        if (view.getAlpha() != alpha) {
            view.setAlpha(alpha);
        }
        if (view.getVisibility() != visibility) {
            view.setVisibility(visibility);
        }
    }
}
