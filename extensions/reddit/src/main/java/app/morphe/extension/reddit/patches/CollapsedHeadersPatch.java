/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5804
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import app.morphe.extension.reddit.settings.Settings;

@SuppressWarnings("unused")
public final class CollapsedHeadersPatch {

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
     * @param expanded If the header would start expanded.
     * @return If the header should start expanded.
     */
    public static boolean initialHeaderExpanded(boolean expanded) {
        return !Settings.COLLAPSED_PAGE_HEADERS.get() && expanded;
    }

    /**
     * Injection point.
     *
     * @param isSubscriber If the user is subscribed to the community.
     * @param isModerator If the user is a moderator of the community.
     * @return If the community header should start collapsed.
     */
    public static boolean collapseSubredditHeader(boolean isSubscriber, boolean isModerator) {
        return Settings.COLLAPSED_PAGE_HEADERS.get() || (isSubscriber && !isModerator);
    }
}
