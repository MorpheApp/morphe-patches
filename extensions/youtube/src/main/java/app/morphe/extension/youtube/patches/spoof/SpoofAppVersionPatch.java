/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.spoof;

import static app.morphe.extension.shared.spoof.SpoofAppVersionPatch.isSpoofingToLessThan;

import app.morphe.extension.youtube.patches.VersionCheckPatch;

@SuppressWarnings("unused")
public class SpoofAppVersionPatch {

    /**
     * If the app has the bold icons and player buttons of 20.31, which it does not show
     * while it is spoofed to an older version.
     */
    public static final boolean HAS_EXPERIMENTAL_ICONS = VersionCheckPatch.IS_20_31_OR_GREATER
            && !isSpoofingToLessThan("20.31.00");

    private static final boolean DISABLE_BOLD_ICONS = isSpoofingToLessThan("20.30.00");

    /**
     * Injection point.
     * Used on YouTube 20.31 ~ 21.04.
     */
    public static boolean disableShortsBoldIcons(boolean original) {
        return !DISABLE_BOLD_ICONS && original;
    }

    /**
     * Injection point.
     * Used on YouTube 21.05+.
     * <p>
     * Called from the '/reel/create_reel_items', '/reel/reel_item_watch', and '/reel/reel_watch_sequence' endpoints.
     */
    public static String getShortsAppVersionOverride(String version) {
        return DISABLE_BOLD_ICONS
                ? "20.30.40" // Oldest version that supports new Shorts overlay endpoint response.
                : version;
    }
}
