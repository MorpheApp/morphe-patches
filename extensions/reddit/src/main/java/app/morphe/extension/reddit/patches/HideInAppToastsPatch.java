/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6300
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.view.WindowManager;

import app.morphe.extension.reddit.settings.Settings;

@SuppressWarnings("unused")
public final class HideInAppToastsPatch {

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point.
     */
    public static boolean hideToasts() {
        return Settings.HIDE_IN_APP_TOASTS.get();
    }

    /**
     * Injection point.
     * <p>
     * The window is still added, so the toast dismisses itself as usual.
     * It is only made invisible and lets touches pass through.
     */
    public static void hideToastWindow(WindowManager.LayoutParams params) {
        if (Settings.HIDE_IN_APP_TOASTS.get()) {
            params.alpha = 0f;
            params.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        }
    }
}
