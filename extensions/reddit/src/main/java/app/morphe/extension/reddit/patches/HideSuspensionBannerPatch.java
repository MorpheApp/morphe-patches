/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5577
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import app.morphe.extension.reddit.settings.Settings;

@SuppressWarnings("unused")
public final class HideSuspensionBannerPatch {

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
    public static boolean hideSuspensionBanner() {
        return Settings.HIDE_SUSPENSION_BANNER.get();
    }

    /**
     * Injection point. Before Reddit 2026.37.0.
     *
     * @param isSuspended If the account is suspended.
     * @return If the suspension banner is shown.
     */
    public static boolean showSuspensionBannerLegacy(boolean isSuspended) {
        return isSuspended && !Settings.HIDE_SUSPENSION_BANNER.get();
    }
}
