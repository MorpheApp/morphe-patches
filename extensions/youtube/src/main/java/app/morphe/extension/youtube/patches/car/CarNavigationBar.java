/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4933
 *
 * Adapted from
 * https://codeberg.org/JohnInNL/nl-morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.car;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.ui.WindowTouchInterceptor;
import app.morphe.extension.youtube.settings.Settings;

/**
 * On a car display, hides the navigation bar after a few seconds and shows it again on a swipe up
 * from the bottom edge.
 * <p>
 * The navigation bar is collapsed instead of made gone: the app gives the pages room for the
 * navigation bar from its laid out height, so only a navigation bar with no height gives that room
 * to the pages.
 */
final class CarNavigationBar {
    private static final long ANIMATION_MILLISECONDS = 200;
    /** Height of the area at the bottom of the window where a swipe up shows the navigation bar. */
    private static final float SWIPE_EDGE_DP = 48;
    /** How far a swipe up from the bottom edge must travel to show the navigation bar. */
    private static final float SWIPE_DISTANCE_DP = 24;

    /** The navigation bar of the latest main activity, which follows the moves to and from the car display. */
    private static WeakReference<CarNavigationBar> currentRef = new WeakReference<>(null);

    /** The latest navigation bar of each window that has its touches observed. */
    private static final Map<Window, CarNavigationBar> windowHiders = new WeakHashMap<>();

    private final WeakReference<View> containerRef;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable hideRunnable = () -> {
        try {
            hide();
        } catch (RuntimeException ex) {
            Logger.printException(() -> "hide failure", ex);
        }
    };
    private final long hideDelayMilliseconds;
    private final float density;

    private boolean hidden;
    private int shownHeight;
    private int originalLayoutHeight;
    @Nullable
    private ValueAnimator animator;

    private boolean swipeCandidate;
    private float swipeStartX;
    private float swipeStartY;

    static void install(View bottomBarContainer) {
        Activity activity = Utils.findActivity(bottomBarContainer.getContext());
        if (activity == null || activity.getWindow() == null) {
            Logger.printDebug(() -> "Bottom bar container is not in an activity");
            return;
        }
        Window window = activity.getWindow();
        CarNavigationBar hider = new CarNavigationBar(bottomBarContainer);
        CarNavigationBar previous = windowHiders.put(window, hider);
        if (previous != null) {
            previous.cancelHide();
        } else {
            WindowTouchInterceptor.install(window, (source, event) -> {
                CarNavigationBar current = windowHiders.get(window);
                if (current != null) current.onTouchEvent(event, window);
                return false;
            }, null);
        }
        currentRef = new WeakReference<>(hider);
        if (CarDisplay.isOnCarDisplay()) {
            hider.scheduleHide();
        }
    }

    /** The activity moved to or from the car display, and is not recreated. */
    static void onCarDisplayChanged() {
        CarNavigationBar hider = currentRef.get();
        if (hider == null) return;

        if (CarDisplay.isOnCarDisplay()) {
            hider.scheduleHide();
        } else {
            // The navigation bar is the one of the phone again.
            hider.cancelHide();
            hider.show();
        }
    }

    private CarNavigationBar(View container) {
        containerRef = new WeakReference<>(container);
        hideDelayMilliseconds = SeekBarPreference.clampToRange(
                Settings.CHANGE_FORM_FACTOR_CAR_DISPLAY_HIDE_NAVIGATION_BAR_DELAY) * 1000L;
        density = container.getResources().getDisplayMetrics().density;
        ViewGroup.LayoutParams params = container.getLayoutParams();
        originalLayoutHeight = params == null ? ViewGroup.LayoutParams.WRAP_CONTENT : params.height;
    }

    private void scheduleHide() {
        handler.removeCallbacks(hideRunnable);
        handler.postDelayed(hideRunnable, hideDelayMilliseconds);
    }

    private void cancelHide() {
        handler.removeCallbacks(hideRunnable);
    }

    private void hide() {
        View container = containerRef.get();
        if (container == null || hidden || !CarDisplay.isOnCarDisplay()) return;

        final int height = container.getHeight();
        if (container.getVisibility() != View.VISIBLE || height <= 0) {
            // Not laid out yet, or hidden by the app such as in the player.
            scheduleHide();
            return;
        }
        ViewGroup.LayoutParams params = container.getLayoutParams();
        if (params == null) return;
        if (params.height != 0) originalLayoutHeight = params.height;

        shownHeight = height;
        hidden = true;
        animateHeight(container, height, 0, null);
    }

    private void show() {
        View container = containerRef.get();
        if (container == null || !hidden) return;

        hidden = false;
        animateHeight(container, 0, shownHeight, () -> {
            ViewGroup.LayoutParams params = container.getLayoutParams();
            if (params != null && !hidden) {
                params.height = originalLayoutHeight;
                container.setLayoutParams(params);
            }
        });
    }

    private void animateHeight(View container, int from, int to, @Nullable Runnable onEnd) {
        if (animator != null) animator.cancel();

        ValueAnimator heightAnimator = ValueAnimator.ofInt(from, to);
        heightAnimator.setDuration(ANIMATION_MILLISECONDS);
        heightAnimator.addUpdateListener(animation -> {
            ViewGroup.LayoutParams params = container.getLayoutParams();
            if (params == null) return;
            params.height = (int) animation.getAnimatedValue();
            container.setLayoutParams(params);
        });
        heightAnimator.addListener(new AnimatorListenerAdapter() {
            private boolean canceled;

            @Override
            public void onAnimationCancel(Animator animation) {
                canceled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (animator == animation) animator = null;
                if (!canceled && onEnd != null) onEnd.run();
            }
        });
        animator = heightAnimator;
        heightAnimator.start();
    }

    /** Observes the touches of the window, without consuming them. */
    void onTouchEvent(MotionEvent event, Window window) {
        try {
            if (!CarDisplay.isOnCarDisplay()) return;
            View container = containerRef.get();
            if (container == null) return;

            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    swipeCandidate = false;
                    if (hidden) {
                        final float edge = SWIPE_EDGE_DP * density;
                        if (event.getY() >= window.getDecorView().getHeight() - edge) {
                            swipeCandidate = true;
                            swipeStartX = event.getX();
                            swipeStartY = event.getY();
                        }
                    } else if (isInside(container, event)) {
                        // Using the navigation bar keeps it.
                        scheduleHide();
                    }
                }
                case MotionEvent.ACTION_MOVE -> {
                    if (!swipeCandidate) return;
                    final float up = swipeStartY - event.getY();
                    final float sideways = Math.abs(event.getX() - swipeStartX);
                    if (isSwipeUp(up, sideways, density)) {
                        swipeCandidate = false;
                        show();
                        scheduleHide();
                    }
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    swipeCandidate = false;
                    if (!hidden && isInside(container, event)) scheduleHide();
                }
                default -> {
                }
            }
        } catch (RuntimeException ex) {
            Logger.printException(() -> "onTouchEvent failure", ex);
        }
    }

    /** Whether a movement from the bottom edge is a swipe up, in pixels. */
    static boolean isSwipeUp(float up, float sideways, float density) {
        return up >= SWIPE_DISTANCE_DP * density && up > sideways;
    }

    private static boolean isInside(View view, MotionEvent event) {
        int[] location = new int[2];
        view.getLocationInWindow(location);
        final float x = event.getX();
        final float y = event.getY();
        return x >= location[0] && x < location[0] + view.getWidth()
                && y >= location[1] && y < location[1] + view.getHeight();
    }
}
