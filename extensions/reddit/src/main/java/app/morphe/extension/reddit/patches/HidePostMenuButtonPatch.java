/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6900
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import app.morphe.extension.reddit.settings.Settings;

/**
 * Hides the menu button of posts in the feeds. The post detail screen still shows its menu button.
 */
@SuppressWarnings("unused")
public final class HidePostMenuButtonPatch {

    private HidePostMenuButtonPatch() {
    }

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false;  // Modified during patching.
    }

    /**
     * Injection point. Called by the constructors of the data of posts in the feeds.
     *
     * @param hidden If the app hides the menu button of the post.
     */
    public static boolean hideMenuButton(boolean hidden) {
        return hidden || Settings.HIDE_FEED_POST_MENU_BUTTON.get();
    }

    /**
     * Injection point. Called by the row above a recommended post, which shows the reason
     * for the recommendation.
     */
    public static boolean hideRecommendationMenuButton() {
        return Settings.HIDE_FEED_POST_MENU_BUTTON.get();
    }

    /**
     * Injection point. Called by the menu button of a post in the compact view.
     *
     * @param shown If the menu button is shown.
     * @return If an empty space is shown instead of the menu button.
     */
    public static boolean showMenuButtonSpace(boolean shown) {
        return !shown && Settings.HIDE_FEED_POST_MENU_BUTTON.get();
    }

    /**
     * Injection point. Called by the header of a post in the card view with the credit bar layout
     * of Reddit 2026.47.0 and newer.
     *
     * @param start Start padding of the header, which is the padding of the post content.
     * @param end   End padding of the header, which is smaller to make room for the padding
     *              of the menu button.
     */
    public static float getCreditBarEndPadding(float start, float end) {
        return Settings.HIDE_FEED_POST_MENU_BUTTON.get() ? Math.max(start, end) : end;
    }
}
