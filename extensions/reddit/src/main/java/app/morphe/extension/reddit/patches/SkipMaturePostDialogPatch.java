/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5614
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import app.morphe.extension.reddit.settings.Settings;

@SuppressWarnings("unused")
public final class SkipMaturePostDialogPatch {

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
     * @param shown If the "Mature post" confirmation was already shown.
     * @return If the confirmation is treated as shown.
     */
    public static boolean skipDialog(boolean shown) {
        return shown || Settings.SKIP_MATURE_POST_DIALOG.get();
    }
}
