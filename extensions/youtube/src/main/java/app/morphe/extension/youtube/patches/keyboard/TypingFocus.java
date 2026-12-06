/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.keyboard;

import android.app.Activity;
import android.content.Context;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.webkit.WebView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Logger;

/**
 * Whether what is being pressed is a shortcut or someone writing.
 *
 * <p>The app closes its search and its comment box without the input method being told that the
 * writing is over. Until it is told, the keyboard keeps the field it was given: every key goes to
 * the input method before the activity sees it, is put into a field that is no longer on screen,
 * and no shortcut answers it. Nothing ends that on its own, which is why it lasted until the app
 * was started again.
 *
 * <p>Letting go of the focus is not enough to end it, and neither is hiding the keyboard. The
 * input method holds on to the field until it is handed another one, so the focus is given to a
 * view of this patch's own that is not a text field, which is what makes the app start the input
 * method again with nothing to write in.
 *
 * <p>A field that has left the screen is watched for rather than looked up when a key arrives,
 * because by then the keyboard has already taken the key. The same watching answers for the field
 * the app let go of by itself: the focus is gone but the input method still has it, and that is
 * only visible by asking the input method rather than by looking at what has the focus.
 */
final class TypingFocus {

    /**
     * How long a field has to be off screen before it counts as left behind rather than as one
     * that is on its way in or out. Both search and the comment box are animated, and a field
     * halfway through arriving is one somebody is about to write in.
     */
    private static final long LEFT_BEHIND_AFTER_MS = 500;

    private static WeakReference<View> watchedRoot = new WeakReference<>(null);

    private static WeakReference<View> offScreenField = new WeakReference<>(null);
    private static long offScreenSince;

    private static WeakReference<View> releasedField = new WeakReference<>(null);
    private static WeakReference<View> reportedField = new WeakReference<>(null);

    /**
     * Somewhere for the focus to go that is not a text field, one for each window it is added to.
     */
    private static WeakReference<View> ground = new WeakReference<>(null);

    /**
     * Whether the input method has already been let go of since anybody last wrote anything, so
     * that one which will not let go is not chased on every frame.
     */
    private static boolean letGo;

    private TypingFocus() {
    }

    /**
     * Starts watching this window for a field left focused after it has gone, if it is not being
     * watched already. Cheap enough to call for every key.
     */
    static void watch(@Nullable Activity activity) {
        if (activity == null) {
            return;
        }

        View root = activity.getWindow().getDecorView();
        if (watchedRoot.get() == root) {
            return;
        }

        watchedRoot = new WeakReference<>(root);

        // The watcher outlives the window it was added to, so it must not be what keeps the
        // activity alive.
        WeakReference<Activity> watched = new WeakReference<>(activity);
        root.getViewTreeObserver().addOnPreDrawListener(() -> {
            assess(watched.get(), true);
            return true;
        });
        Logger.printDebug(() -> "Watching for text fields left focused after they are gone");
    }

    /**
     * @return Whether the key belongs to whatever the person is writing.
     */
    static boolean isTyping(@Nullable Activity activity) {
        return assess(activity, false);
    }

    /**
     * Stops writing, for somebody whose hands are on the keyboard.
     *
     * <p>The app leaves a field the moment anything else is touched, and there is no touching
     * anything when the keyboard is all there is. Watching for a field that has gone puts the
     * shortcuts back by itself, but only once the field has gone; this is for the field that is
     * still there and no longer wanted.
     */
    static void leave(@Nullable Activity activity) {
        if (activity != null) {
            release(activity, activity.getCurrentFocus(), "asked to leave it");
        }
    }

    /**
     * @param release Whether a field found to have been left behind should be let go of, rather
     *                than only reported as one nobody is writing in.
     * @return Whether the focus is a field being written in.
     */
    private static boolean assess(@Nullable Activity activity, boolean release) {
        View focus = activity == null ? null : activity.getCurrentFocus();

        // A web view runs its own text fields, which it does not report as editors.
        if (focus == null || !(focus instanceof WebView || focus.onCheckIsTextEditor())) {
            offScreenField.clear();
            if (release && !letGo && stillHoldingTheKeys(activity)) {
                // Nothing has the focus, and yet the keys are still going somewhere: the app let
                // go of a field without the input method hearing about it.
                release(activity, reportedField.get(), "the writing is over");
            }
            return false;
        }

        if (isOnScreen(focus)) {
            offScreenField.clear();
            report(focus);
            return true;
        }

        if (offScreenField.get() != focus) {
            offScreenField = new WeakReference<>(focus);
            offScreenSince = SystemClock.uptimeMillis();
            return true;
        }

        if (SystemClock.uptimeMillis() - offScreenSince < LEFT_BEHIND_AFTER_MS) {
            return true;
        }

        // The field stays counted as left behind from here on: the timing above is deliberately
        // not started again, so that a field which cannot be let go of at least stops taking the
        // shortcuts with it rather than turning them off and on every half second. Letting go is
        // tried once, and again only if the focus moves to a different field.
        if (release && releasedField.get() != focus) {
            releasedField = new WeakReference<>(focus);
            release(activity, focus, "left focused off screen");
        }
        return false;
    }

    /**
     * @return Whether the input method is still taking the keys for a field nobody is writing in,
     * which is the state the shortcuts cannot answer from because the keys never arrive.
     */
    private static boolean stillHoldingTheKeys(@Nullable Activity activity) {
        if (activity == null) {
            return false;
        }

        View written = reportedField.get();
        if (written != null) {
            // A field still on screen is one somebody may be about to go back to, whatever holds
            // the focus at this moment.
            return !isOnScreen(written);
        }

        InputMethodManager inputMethod = inputMethod(activity);
        return inputMethod != null && inputMethod.isAcceptingText();
    }

    private static boolean isOnScreen(View view) {
        return view.isShown() && view.getGlobalVisibleRect(new Rect());
    }

    /**
     * Says which field is being written in, once for each one that takes the focus. A shortcut
     * that does nothing is a field holding the keys somewhere, and this is what says which.
     */
    private static void report(View field) {
        letGo = false;

        if (reportedField.get() == field) {
            return;
        }
        reportedField = new WeakReference<>(field);

        Rect bounds = new Rect();
        field.getGlobalVisibleRect(bounds);
        Logger.printDebug(() -> "Writing in a " + field.getClass().getSimpleName()
                + " at " + bounds.toShortString() + ", shortcuts are off until it is left");
    }

    /**
     * Tells the input method the writing is over, which is what stops it taking the keys and what
     * brings the navigation bar back.
     *
     * @param field The field being let go of, or null when the app has already let go of it and
     *              only the input method is still holding on.
     */
    private static void release(Activity activity, @Nullable View field, String reason) {
        Logger.printDebug(() -> "Letting go of "
                + (field == null ? "the keyboard" : "a " + field.getClass().getSimpleName())
                + ", " + reason);

        letGo = true;
        reportedField.clear();

        if (field != null) {
            field.clearFocus();
        }

        // Clearing the focus is not what ends it. The input method keeps the field it was last
        // given until it is given another, so the focus is put on a view that is not a text
        // field, which is what makes the app start the input method again with nothing to write
        // in. Somewhere of this patch's own rather than whatever the window offers, because
        // asking a layout for the focus hands it to the first thing under it that wants it, and
        // the field just let go of is one of those things.
        View somewhereElse = groundIn(activity);
        if (somewhereElse != null) {
            somewhereElse.requestFocus();
        }

        InputMethodManager inputMethod = inputMethod(activity);
        if (inputMethod != null) {
            inputMethod.hideSoftInputFromWindow(
                    activity.getWindow().getDecorView().getWindowToken(), 0);
        }
    }

    /**
     * @return A view in this window that can take the focus and is not a text field, made once
     * for each window and kept for as long as it is there.
     */
    @Nullable
    private static View groundIn(Activity activity) {
        View content = activity.findViewById(android.R.id.content);
        if (!(content instanceof ViewGroup)) {
            return null;
        }

        View existing = ground.get();
        if (existing != null && existing.getParent() == content) {
            return existing;
        }

        View made = new View(activity);
        made.setFocusable(true);
        made.setFocusableInTouchMode(true);
        // Nothing to see: it is only ever somewhere for the focus to sit.
        ((ViewGroup) content).addView(made, new ViewGroup.LayoutParams(0, 0));
        ground = new WeakReference<>(made);
        return made;
    }

    @Nullable
    private static InputMethodManager inputMethod(Activity activity) {
        return (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
    }
}
