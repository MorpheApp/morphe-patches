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

    @Nullable
    private Handler handler;

    public BackgroundHandler(String threadName) {
        this.threadName = threadName;
    }

    public synchronized Handler get() {
        if (handler == null) {
            HandlerThread thread = new HandlerThread(threadName, Process.THREAD_PRIORITY_BACKGROUND);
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
