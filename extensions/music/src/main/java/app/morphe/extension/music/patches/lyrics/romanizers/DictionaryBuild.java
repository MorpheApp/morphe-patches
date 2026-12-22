/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import app.morphe.extension.shared.Logger;

/**
 * Builds a dictionary on a worker thread of its own, one build at a time,
 * and tells the listener that waits for it how far the build is.
 */
final class DictionaryBuild {

    interface Task {
        void run() throws Exception;
    }

    /**
     * The listener of the build. The build reports its progress to it.
     */
    final RomanizationDictionary.Channel channel = new RomanizationDictionary.Channel();

    private final AtomicBoolean running = new AtomicBoolean();
    private final ExecutorService worker;
    private final String failureMessage;

    /**
     * @param failureMessage Logged when the build fails, such as "Thai dictionary build failed".
     */
    DictionaryBuild(String threadName, String failureMessage) {
        this.failureMessage = failureMessage;
        worker = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, threadName);
            thread.setDaemon(true);
            return thread;
        });
    }

    boolean isRunning() {
        return running.get();
    }

    /**
     * Makes the listener the listener of the build, and starts the build if none is going.
     */
    void start(RomanizationDictionary.Listener listener, Task task) {
        channel.attach(listener, running.get());
        if (!running.compareAndSet(false, true)) return;

        worker.execute(() -> {
            try {
                task.run();
            } catch (Exception ex) {
                Logger.printDebug(() -> failureMessage, ex);
                channel.onFailed();
            } finally {
                running.set(false);
                channel.detach();
            }
        });
    }
}
