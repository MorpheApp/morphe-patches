/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import java.util.List;

import app.morphe.extension.reddit.settings.Settings;

@SuppressWarnings("unused")
public final class CustomFeedsSidebarRowPatch {

    public interface SidebarPresenterInterface {
        // Methods are added during patching.
        Object patch_getCustomFeedsRow();
    }

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point.
     * Adds the Custom Feeds row to the Communities section.
     */
    public static void addCommunitiesRow(List<Object> list, Object row) {
        if (!Settings.CUSTOM_FEEDS_SIDEBAR_ROW.get()) {
            list.add(row);
        }
    }

    /**
     * Injection point.
     * Called right before the Favorites section is added.
     */
    public static void addStandaloneRow(List<Object> list, SidebarPresenterInterface presenter) {
        if (Settings.CUSTOM_FEEDS_SIDEBAR_ROW.get()) {
            list.add(presenter.patch_getCustomFeedsRow());
        }
    }
}
