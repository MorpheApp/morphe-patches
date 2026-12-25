/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.requests;

import java.io.IOException;
import java.net.SocketTimeoutException;

import app.morphe.extension.shared.Logger;

public final class RequestErrors {

    private RequestErrors() {
    }

    /**
     * Logs why a request failed. A timeout or another network error can always happen,
     * so only the other failures are logged as an error.
     *
     * @param name What was requested.
     */
    public static void log(String name, Exception ex) {
        if (ex instanceof SocketTimeoutException) {
            Logger.printInfo(() -> name + " connection timeout", ex);
        } else if (ex instanceof IOException) {
            Logger.printInfo(() -> name + " network error", ex);
        } else {
            Logger.printException(() -> name + " failed", ex);
        }
    }
}
