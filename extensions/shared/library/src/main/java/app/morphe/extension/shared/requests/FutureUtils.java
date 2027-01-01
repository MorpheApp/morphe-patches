/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.requests;

import androidx.annotation.Nullable;

import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import app.morphe.extension.shared.Logger;

/**
 * Waits for the result of a background call, and logs why there is none.
 */
public final class FutureUtils {

    private FutureUtils() {
    }

    /**
     * If the call is not done in time it keeps running, so a later call can get the result.
     *
     * @param name Name of the call, used only for logging.
     * @return The result, or null if the call failed, was cancelled or is not done in time.
     */
    @Nullable
    public static <T> T getOrNull(Future<T> future, long timeoutMilliseconds, String name) {
        return get(future, timeoutMilliseconds, name, false);
    }

    /**
     * Same as {@link #getOrNull(Future, long, String)}, but cancels a call that is not done in time.
     */
    @Nullable
    public static <T> T getOrCancel(Future<T> future, long timeoutMilliseconds, String name) {
        return get(future, timeoutMilliseconds, name, true);
    }

    @Nullable
    private static <T> T get(Future<T> future, long timeoutMilliseconds, String name, boolean cancelIfNotDone) {
        try {
            return future.get(timeoutMilliseconds, TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            Logger.printInfo(() -> name + " timed out", ex);
            if (cancelIfNotDone) future.cancel(true);
        } catch (CancellationException ex) {
            Logger.printInfo(() -> name + " was previously cancelled");
        } catch (InterruptedException ex) {
            // Not an error, the caller was told to stop waiting.
            Logger.printInfo(() -> name + " interrupted", ex);
            if (cancelIfNotDone) future.cancel(true);
            Thread.currentThread().interrupt(); // Restore interrupt status flag.
        } catch (ExecutionException ex) {
            Logger.printException(() -> name + " failure", ex);
        }
        return null;
    }
}
