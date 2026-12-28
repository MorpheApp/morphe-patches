/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7228
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import app.morphe.extension.shared.Utils;

@SuppressWarnings("unused")
public final class FixOfflineStartupPatch {

    /**
     * Injection point.
     * <p>
     * Without a connection the startup tasks and the first page wait for each other.
     */
    public static boolean skipStartupTasksWait() {
        return !Utils.isNetworkConnected();
    }
}
