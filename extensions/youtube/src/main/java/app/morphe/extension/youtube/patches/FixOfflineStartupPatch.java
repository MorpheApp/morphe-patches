/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7228
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

@SuppressWarnings("unused")
public final class FixOfflineStartupPatch {

    /**
     * Value of the app if the kind of the first page is not known.
     * The startup tasks do not wait for the first page then.
     */
    private static final int FIRST_PAGE_UNKNOWN = 0;

    /**
     * Injection point.
     * <p>
     * The startup tasks wait until a video plays on the first page, but without a connection
     * no video plays, and the first page waits for one of these tasks.
     */
    public static int getFirstPageToWaitFor(int original) {
        try {
            if (!Utils.isNetworkConnected()) {
                Logger.printDebug(() -> "Not waiting for the first page, no connection");
                return FIRST_PAGE_UNKNOWN;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getFirstPageToWaitFor failure", ex);
        }

        return original;
    }
}
