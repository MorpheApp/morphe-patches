/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.keyboard;

import android.app.Activity;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;

/**
 * Reaching the buttons a shortcut stands for.
 *
 * <p>Several of these shortcuts have no way into the player behind them, only a button on screen.
 * Pressing that button is both the least a patch can do and the most faithful: whatever the app
 * does when it is tapped is exactly what the shortcut does.
 */
final class Views {

    private Views() {
    }

    /**
     * @return Every view in the window carrying the given identifier.
     *
     * <p>More than one can carry it. The inline player and the full screen player each build their
     * own controls, and only one of them is on screen.
     */
    static List<View> byIdName(String name) {
        Activity activity = Utils.getActivity();
        if (activity == null) {
            return List.of();
        }

        final int id = ResourceUtils.getIdentifier(activity, ResourceType.ID, name);
        if (id == 0) {
            Logger.printDebug(() -> "No identifier named " + name + " in this version");
            return List.of();
        }

        return collect(view -> view.getId() == id);
    }

    /**
     * @return Every view in the window of the given class, for views the app builds in code
     * without an identifier.
     */
    static List<View> byClassName(String className) {
        return collect(view -> view.getClass().getName().equals(className));
    }

    private static List<View> collect(Predicate<View> matches) {
        Activity activity = Utils.getActivity();
        if (activity == null) {
            return List.of();
        }

        List<View> found = new ArrayList<>();
        collect(activity.getWindow().getDecorView(), matches, found);
        return found;
    }

    /**
     * Presses the named button.
     *
     * <p>Goes to whichever one can be pressed rather than to the first one found, because the
     * controls that are not on screen are still in the window.
     *
     * @return Whether a button was found to press.
     */
    static boolean click(String idName) {
        for (View view : byIdName(idName)) {
            if (view.isClickable() && view.isEnabled()) {
                Logger.printDebug(() -> "Pressing " + idName);
                view.performClick();
                return true;
            }
        }

        Logger.printDebug(() -> "Nothing to press named " + idName);
        return false;
    }

    /**
     * Sends a real tap through the activity at the visible named view.
     *
     * <p>The modern miniplayer's expand icon has no click listener of its own. Its parent handles
     * touch coordinates, so {@link View#performClick()} cannot reproduce tapping it.
     */
    static boolean tap(String idName) {
        Activity activity = Utils.getActivity();
        if (activity == null) {
            return false;
        }

        Rect bounds = new Rect();
        for (View view : byIdName(idName)) {
            if (!view.isEnabled() || !view.isShown() || !view.getGlobalVisibleRect(bounds)) {
                continue;
            }

            long now = SystemClock.uptimeMillis();
            float x = bounds.exactCenterX();
            float y = bounds.exactCenterY();
            MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0);
            MotionEvent up = MotionEvent.obtain(now, now + 50, MotionEvent.ACTION_UP, x, y, 0);
            try {
                activity.dispatchTouchEvent(down);
                boolean handled = activity.dispatchTouchEvent(up);
                Logger.printDebug(() -> "Tapped " + idName + ", handled: " + handled);
                return handled;
            } finally {
                down.recycle();
                up.recycle();
            }
        }

        Logger.printDebug(() -> "Nothing visible to tap named " + idName);
        return false;
    }

    /**
     * Presses the button the app labels with the given string resource.
     *
     * <p>For buttons whose identifier says nothing about which one they are. The toolbar numbers
     * its items in the order they happen to be built, so search is not always the same one, but
     * the app gives it a description and that description is the app's own translated word for
     * search.
     *
     * @param stringName The app's resource name for the label.
     * @return Whether a button was found to press.
     */
    static boolean clickByDescription(String stringName) {
        Activity activity = Utils.getActivity();
        if (activity == null) {
            return false;
        }

        String description = ResourceUtils.getString(stringName);
        if (description == null || description.isEmpty()) {
            Logger.printDebug(() -> "No string named " + stringName + " in this version");
            return false;
        }

        View found = describedBy(activity.getWindow().getDecorView(), description);
        if (found == null) {
            Logger.printDebug(() -> "Nothing to press described as " + description);
            return false;
        }

        Logger.printDebug(() -> "Pressing the button described as " + description);
        found.performClick();
        return true;
    }

    @Nullable
    private static View describedBy(View view, String description) {
        CharSequence actual = view.getContentDescription();
        if (actual != null && description.contentEquals(actual)
                && view.isClickable() && view.isEnabled()) {
            return view;
        }

        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View match = describedBy(group.getChildAt(i), description);
                if (match != null) {
                    return match;
                }
            }
        }

        return null;
    }

    private static void collect(View view, Predicate<View> matches, List<View> found) {
        if (matches.test(view)) {
            found.add(view);
        }

        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                collect(group.getChildAt(i), matches, found);
            }
        }
    }
}
