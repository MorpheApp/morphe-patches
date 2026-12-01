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
    public static void addToCommunities(List<Object> list, Object row) {
        if (!Settings.CUSTOM_FEEDS_SIDEBAR_ROW.get()) {
            list.add(row);
        }
    }

    /**
     * Injection point.
     */
    public static void addStandaloneRow(List<Object> list, Object row) {
        if (Settings.CUSTOM_FEEDS_SIDEBAR_ROW.get() && row != null) {
            list.add(row);
        }
    }
}
