/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;

import androidx.annotation.Nullable;

/**
 * Handler of a background thread, which is started when the handler is used the first time.
 */
public final class BackgroundHandler {
    private final String threadName;
    private final int threadPriority;

    @Nullable
    private Handler handler;

    public BackgroundHandler(String threadName) {
        this(threadName, Process.THREAD_PRIORITY_BACKGROUND);
    }

    /**
     * @param threadPriority Priority of {@link Process}. The system gives little time and only the slow cores
     *                       to {@link Process#THREAD_PRIORITY_BACKGROUND}.
     */
    public BackgroundHandler(String threadName, int threadPriority) {
        this.threadName = threadName;
        this.threadPriority = threadPriority;
    }

    public synchronized Handler get() {
        if (handler == null) {
            HandlerThread thread = new HandlerThread(threadName, threadPriority);
            thread.start();
            handler = new Handler(thread.getLooper());
        }
        return handler;
    }

    /**
     * @return The handler, or null if the thread was not started.
     */
    @Nullable
    public synchronized Handler getIfStarted() {
        return handler;
    }
}
