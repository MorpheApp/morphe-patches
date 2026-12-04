/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5841
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;

@SuppressWarnings("unused")
public final class HideExitHintPatch {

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
     * @return If the "swipe again to exit" hint is hidden.
     */
    public static boolean hideExitHint() {
        try {
            return Settings.HIDE_EXIT_HINT.get();
        } catch (Exception ex) {
            Logger.printException(() -> "hideExitHint failure", ex);
            return false;
        }
    }
}
