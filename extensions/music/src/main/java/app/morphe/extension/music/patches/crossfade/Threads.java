/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import android.os.Process;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

final class Threads {
    private Threads() {
    }

    static ExecutorService single(String name) {
        return Executors.newSingleThreadExecutor(daemon(name));
    }

    static ThreadFactory daemon(String name) {
        return r -> {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            return t;
        };
    }

    // background priority so it lands on the slow cores
    static ThreadFactory background(String name) {
        ThreadFactory daemon = daemon(name);
        return r -> daemon.newThread(() -> {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
            r.run();
        });
    }

    static ExecutorService render(String name) {
        return Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, name);
            t.setPriority(Thread.NORM_PRIORITY - 1);
            return t;
        });
    }
}
