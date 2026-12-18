/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5993
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.keyboard;

import android.app.Activity;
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
 * Finds if a key is a shortcut or text the user is typing.
 * <p>
 * The app can close its search and its comment box without telling the input method. The input
 * method then keeps receiving all keys for a text field that is gone, and the activity never
 * receives them. The input method only lets go of a field after something else is focused, so the
 * focus is moved to a view that is not a text field.
 */
final class TypingFocus {

    /**
     * How long a focused text field must be off screen before it is no longer used for typing.
     * Search and the comment box are animated, and can be off screen while opening.
     */
    private static final long ABANDONED_FIELD_MILLISECONDS = 500;

    private static WeakReference<View> offScreenFieldRef = new WeakReference<>(null);
    private static long offScreenSince;

    /**
     * The last off screen field that was released, so each field is released only once.
     */
    private static WeakReference<View> releasedFieldRef = new WeakReference<>(null);

    /**
     * The last text field that was typed in.
     */
    private static WeakReference<View> typingFieldRef = new WeakReference<>(null);

    private static WeakReference<View> focusHolderRef = new WeakReference<>(null);

    /**
     * If the input method was released since the last time a text field was focused.
     */
    private static boolean inputMethodReleased;

    private TypingFocus() {
    }

    /**
     * @return If the focused view is a text field the user can type in.
     */
    static boolean isTyping(Activity activity) {
        View focus = activity.getCurrentFocus();

        // A web view does not report its own text fields.
        if (focus == null || !(focus instanceof WebView || focus.onCheckIsTextEditor())) {
            offScreenFieldRef.clear();
            return false;
        }

        if (isOnScreen(focus)) {
            offScreenFieldRef.clear();
            inputMethodReleased = false;
            if (typingFieldRef.get() != focus) {
                typingFieldRef = new WeakReference<>(focus);
            }
            return true;
        }

        final long now = SystemClock.uptimeMillis();
        if (offScreenFieldRef.get() != focus) {
            offScreenFieldRef = new WeakReference<>(focus);
            offScreenSince = now;
        }
        return now - offScreenSince < ABANDONED_FIELD_MILLISECONDS;
    }

    /**
     * Called before each frame.
     */
    static void releaseAbandonedTextField(Activity activity) {
        // Typing in another window, such as a dialog, also uses the input method.
        if (!activity.hasWindowFocus() || isTyping(activity)) {
            return;
        }

        View offScreenField = offScreenFieldRef.get();
        if (offScreenField != null) {
            if (releasedFieldRef.get() != offScreenField) {
                releasedFieldRef = new WeakReference<>(offScreenField);
                releaseTextField(activity, offScreenField);
            }
        } else if (!inputMethodReleased && isInputMethodAbandoned(activity)) {
            releaseTextField(activity, typingFieldRef.get());
        }
    }

    /**
     * @return If no text field is focused, but the input method still receives the keys.
     */
    private static boolean isInputMethodAbandoned(Activity activity) {
        View typingField = typingFieldRef.get();
        if (typingField != null) {
            // The user can return to a field that is still on screen.
            return !isOnScreen(typingField);
        }

        return activity.getSystemService(InputMethodManager.class).isAcceptingText();
    }

    private static boolean isOnScreen(View view) {
        return view.isShown() && view.getGlobalVisibleRect(new Rect());
    }

    static void leaveTextField(Activity activity) {
        releaseTextField(activity, activity.getCurrentFocus());
    }

    private static void releaseTextField(Activity activity, @Nullable View field) {
        Logger.printDebug(() -> "Releasing text field: " + field);

        inputMethodReleased = true;
        typingFieldRef.clear();

        if (field != null) {
            field.clearFocus();
        }

        View focusHolder = getFocusHolder(activity);
        focusHolder.setFocusable(true);
        focusHolder.setFocusableInTouchMode(true);
        focusHolder.requestFocus();

        activity.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(
                activity.getWindow().getDecorView().getWindowToken(), 0);
    }

    /**
     * @return A view that is not a text field and can be focused. Focusing a view of the app
     *         could instead focus the same text field again.
     */
    private static View getFocusHolder(Activity activity) {
        ViewGroup content = activity.findViewById(android.R.id.content);

        View existing = focusHolderRef.get();
        if (existing != null && existing.getParent() == content) {
            return existing;
        }

        View focusHolder = new View(activity);
        focusHolder.setDefaultFocusHighlightEnabled(false);
        focusHolder.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        // Keyboard navigation should not stop on this view.
        focusHolder.setOnFocusChangeListener((view, hasFocus) -> {
            if (!hasFocus) {
                view.setFocusable(false);
            }
        });
        // A view without a size cannot be focused.
        content.addView(focusHolder, new ViewGroup.LayoutParams(1, 1));
        focusHolderRef = new WeakReference<>(focusHolder);
        return focusHolder;
    }
}
