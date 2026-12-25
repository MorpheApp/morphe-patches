/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6935
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import app.morphe.extension.reddit.settings.Settings;

@SuppressWarnings("unused")
public final class HideSearchBarLogoPatch {
    /**
     * Read once, because the logo is skipped inside a composable. Changing the setting without
     * a restart must not add or remove the logo in a search bar that is already shown.
     */
    private static final boolean HIDE_SEARCH_BAR_LOGO = Settings.HIDE_SEARCH_BAR_LOGO.get();

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false;  // Modified during patching.
    }

    /**
     * Injection point.
     */
    public static boolean hideSearchBarLogo() {
        return HIDE_SEARCH_BAR_LOGO;
    }
}
