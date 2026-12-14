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
     * Injection point.
     *
     * @param flag Inbox row flag that adds the swipe to delete action,
     *             or menu flag that More was opened by swiping (which hides Delete).
     */
    public static boolean filterSwipeFlag(boolean flag) {
        return flag && !Settings.DISABLE_NOTIFICATION_SWIPE_DELETE.get();
    }

    /**
     * Injection point. Menu before 2026.40.
     * <p>
     * Older Inbox rows can be swiped to hide based on showHideNotificationOption
     * instead of the DELETE action. If More was opened by swiping, check that flag too
     * so the swipe action is still in the menu.
     */
    public static boolean checkHideOption(boolean checkHide, boolean useDelete, boolean fromSwipe) {
        return checkHide || (!useDelete && fromSwipe && Settings.DISABLE_NOTIFICATION_SWIPE_DELETE.get());
    }
}
