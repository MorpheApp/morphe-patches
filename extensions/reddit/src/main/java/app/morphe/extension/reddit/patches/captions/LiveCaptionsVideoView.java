/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches.captions;

import android.app.Activity;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Logger;

/**
 * A view on top of the window that follows the playing video. Only used on the main thread.
 *
 * @param <T> Type of the view.
 */
abstract class LiveCaptionsVideoView<T extends View> {

    final LiveCaptionsVideoFinder videoFinder = new LiveCaptionsVideoFinder();
    /**
     * Visible part of the video in the window.
     */
    final Rect videoRect = new Rect();

    /**
     * Null if not attached to a window.
     */
    @Nullable
    T view;

    private WeakReference<Activity> activityRef = new WeakReference<>(null);
    private WeakReference<ViewGroup> decorRef = new WeakReference<>(null);
    private boolean preDrawRegistered;

    private final ViewTreeObserver.OnPreDrawListener preDrawListener = () -> {
        try {
            onPreDraw();
        } catch (Exception ex) {
            Logger.printException(() -> "onPreDraw failure", ex);
        }
        return true;
    };

    /**
     * Called before each frame while {@link #registerPreDraw()} is active.
     */
    abstract void onPreDraw();

    /**
     * Called when the view is needed and not attached. Must set {@link #view} and add it to the window.
     */
    abstract void createView(Activity activity, ViewGroup decor);

    static boolean isUsable(@Nullable Activity activity) {
        return activity != null && !activity.isFinishing() && !activity.isDestroyed();
    }

    /**
     * Removes the view from the previous activity.
     */
    final void setActivity(Activity activity) {
        if (activityRef.get() != activity) {
            detachView();
            activityRef = new WeakReference<>(activity);
        }
    }

    @Nullable
    final Activity getActivity() {
        return activityRef.get();
    }

    @Nullable
    final ViewGroup getDecor() {
        return decorRef.get();
    }

    final boolean isFullScreen() {
        return LiveCaptionsVideoFinder.isFullScreen(getActivity());
    }

    final void attachIfNeeded() {
        Activity activity = getActivity();
        if (!isUsable(activity) || !(activity.getWindow().getDecorView() instanceof ViewGroup decor)
                || (view != null && view.getParent() == decor)) {
            return;
        }
        detachView();
        decorRef = new WeakReference<>(decor);
        createView(activity, decor);
    }

    void detach() {
        detachView();
        activityRef.clear();
    }

    void detachView() {
        unregisterPreDraw();
        videoFinder.reset();
        decorRef.clear();
        View old = view;
        view = null;
        if (old != null && old.getParent() instanceof ViewGroup parent) {
            parent.removeView(old);
        }
    }

    final void setVisible(boolean visible) {
        final int visibility = visible ? View.VISIBLE : View.INVISIBLE;
        if (view != null && view.getVisibility() != visibility) {
            view.setVisibility(visibility);
        }
    }

    /**
     * Shows the view at a position in the window.
     */
    final void showAt(int left, int top) {
        if (view.getTranslationX() != left) {
            view.setTranslationX(left);
        }
        if (view.getTranslationY() != top) {
            view.setTranslationY(top);
        }
        setVisible(true);
    }

    final void registerPreDraw() {
        View decor = getDecor();
        if (preDrawRegistered || decor == null) {
            return;
        }
        ViewTreeObserver observer = decor.getViewTreeObserver();
        if (observer.isAlive()) {
            observer.addOnPreDrawListener(preDrawListener);
            preDrawRegistered = true;
        }
    }

    final void unregisterPreDraw() {
        View decor = getDecor();
        if (preDrawRegistered && decor != null) {
            decor.getViewTreeObserver().removeOnPreDrawListener(preDrawListener);
        }
        preDrawRegistered = false;
    }
}
