/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.utils;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

/**
 * Named threads that do not keep the process of the app running.
 */
public final class DaemonThreads {

    private DaemonThreads() {
    }

    public static ThreadFactory factory(String name) {
        return runnable -> {
            Thread thread = new Thread(runnable, name);
            thread.setDaemon(true);
            return thread;
        };
    }

    /**
     * @return An executor that runs one task at a time, in the order they are added.
     *         The thread is created with the first task.
     */
    public static ExecutorService newSingleThreadExecutor(String name) {
        return Executors.newSingleThreadExecutor(factory(name));
    }

    /**
     * Same as {@link #newSingleThreadExecutor(String)}, for work that gives way to all other threads.
     */
    public static ExecutorService newLowPriorityExecutor(String name) {
        ThreadFactory factory = factory(name);
        return Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = factory.newThread(runnable);
            thread.setPriority(Thread.MIN_PRIORITY);
            return thread;
        });
    }
}
