/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.testing;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.runners.BlockJUnit4ClassRunner;
import org.junit.runners.model.InitializationError;
import org.junit.runners.model.RunnerScheduler;

/** runs a class's tests side by side, for those analyzing whole songs, they must share no state */
public final class ParallelTests extends BlockJUnit4ClassRunner {
    public ParallelTests(Class<?> type) throws InitializationError {
        super(type);
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(4, Runtime.getRuntime().availableProcessors()));
        setScheduler(new RunnerScheduler() {
            @Override
            public void schedule(Runnable test) {
                pool.execute(test);
            }

            @Override
            public void finished() {
                pool.shutdown();
                try {
                    if (!pool.awaitTermination(10, TimeUnit.MINUTES)) throw new IllegalStateException("tests still running");
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            }
        });
    }
}
