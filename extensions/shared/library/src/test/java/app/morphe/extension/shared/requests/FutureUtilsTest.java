/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.requests;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import java.util.concurrent.CompletableFuture;

import app.morphe.extension.shared.TestEnvironment;

public class FutureUtilsTest {

    private static final long TIMEOUT_MILLISECONDS = 1;

    @BeforeClass
    public static void setUp() {
        TestEnvironment.bootstrap();
    }

    @Test
    public void onlyGetOrCancelStopsACallThatIsNotDone() {
        CompletableFuture<String> future = new CompletableFuture<>();

        assertNull(FutureUtils.getOrNull(future, TIMEOUT_MILLISECONDS, "test"));
        assertFalse(future.isCancelled());

        assertNull(FutureUtils.getOrCancel(future, TIMEOUT_MILLISECONDS, "test"));
        assertTrue(future.isCancelled());

        // Already cancelled.
        assertNull(FutureUtils.getOrNull(future, TIMEOUT_MILLISECONDS, "test"));
    }

    @Test
    public void interruptIsKept() {
        CompletableFuture<String> future = new CompletableFuture<>();
        Thread.currentThread().interrupt();

        assertNull(FutureUtils.getOrNull(future, TIMEOUT_MILLISECONDS, "test"));

        // Also clears the flag for the other tests.
        assertTrue(Thread.interrupted());
        assertFalse(future.isCancelled());
    }
}
