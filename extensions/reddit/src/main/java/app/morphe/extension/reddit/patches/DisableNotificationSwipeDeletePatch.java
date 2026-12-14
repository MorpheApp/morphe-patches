/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6398
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import app.morphe.extension.reddit.settings.Settings;

@SuppressWarnings("unused")
public final class DisableNotificationSwipeDeletePatch {

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point for the row's swipe-to-delete flag and the menu's swipe-origin flag.
     */
    public static boolean filterSwipeFlag(boolean flag) {
        return flag && !Settings.DISABLE_NOTIFICATION_SWIPE_DELETE.get();
    }

    /**
     * Older Inbox rows can be swiped based on showHideNotificationOption
     * instead of the DELETE action. Let Reddit check that flag in More too.
     */
    public static boolean checkHideOption(boolean checkHide, boolean useDelete, boolean fromSwipe) {
        return checkHide || (!useDelete && fromSwipe && Settings.DISABLE_NOTIFICATION_SWIPE_DELETE.get());
    }
}
