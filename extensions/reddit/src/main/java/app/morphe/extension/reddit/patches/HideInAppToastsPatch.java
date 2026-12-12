/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.view.WindowManager.LayoutParams;

import app.morphe.extension.reddit.settings.Settings;

@SuppressWarnings("unused")
public final class HideInAppToastsPatch {
    public static boolean isPatchIncluded() {
        return false;
    }

    public static boolean hideToasts() {
        return Settings.HIDE_IN_APP_TOASTS.get();
    }

    // Keep the window attached so Reddit still receives its normal dismissal callbacks.
    public static void updateToastWindow(LayoutParams params) {
        if (hideToasts()) {
            params.alpha = 0f;
            params.flags |= LayoutParams.FLAG_NOT_TOUCHABLE;
        }
    }
}
