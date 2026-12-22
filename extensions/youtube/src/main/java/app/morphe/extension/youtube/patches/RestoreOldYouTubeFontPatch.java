/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6855
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public final class RestoreOldYouTubeFontPatch {

    /**
     * Injection point.
     */
    public static boolean useNewFont(boolean original) {
        return original && !Settings.RESTORE_OLD_YOUTUBE_FONT.get();
    }
}
