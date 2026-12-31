/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.io.FileWriter;
import java.io.Writer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.DebugLevel;
import app.morphe.extension.shared.Utils;

/** crossfade debug log */
public final class CrossfadeLog {
    public static final String TAG = "Crossfade";
    private static final long MAX_FILE_BYTES = 1_000_000;
    static final boolean TITLES = false;

    private static volatile Boolean announced;
    private static final ExecutorService writer = Threads.single("crossfade-log");
    private static final SimpleDateFormat TIME = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US);
    private static final Map<String, Long> lastProgressMs = new ConcurrentHashMap<>();

    private CrossfadeLog() {
    }

    public static boolean enabled() {
        if (!Engine.ENABLED) return false;
        boolean on = Settings.CROSSFADE_DEBUG_LOG.get() || Settings.DEBUG_LEVEL.get() != DebugLevel.DISABLED;
        if (announced == null || announced != on) {
            announced = on;
            Log.i(TAG, on
                    ? "debug log on"
                    : "debug log off: turn on Crossfade > Debug log in Morphe settings");
        }
        return on;
    }

    public static void info(String message) {
        if (!enabled()) return;
        Log.i(TAG, message);
        save(message, null);
    }

    public static void info(Logger.LogMessage message) {
        if (enabled()) info(message.buildMessageString());
    }

    public static void progress(String key, long intervalMs, Logger.LogMessage message) {
        if (!enabled()) return;
        long now = SystemClock.uptimeMillis();
        Long last = lastProgressMs.get(key);
        if (last != null && now - last < intervalMs) return;
        lastProgressMs.put(key, now);
        info(message.buildMessageString());
    }

    public static void warn(String message, Throwable error) {
        Logger.printInfo(() -> "Crossfade: " + message + ": " + error);
        if (!enabled()) return;
        Log.w(TAG, message + ": " + error);
        save(message, error);
    }

    public static void error(String message, Throwable error) {
        Logger.printException(() -> "Crossfade: " + message, error);
        if (!enabled()) return;
        Log.e(TAG, message, error);
        save(message, error);
    }

    public static boolean isSaved() {
        return saved().length > 0;
    }

    // the saved files, older one first
    public static File[] saved() {
        File[] files = files();
        List<File> found = new ArrayList<>();
        for (int i = files.length - 1; i >= 0; i--) if (files[i].isFile()) found.add(files[i]);
        return found.toArray(new File[0]);
    }

    // a song in the log: its id, titles only in test builds as the log gets shared
    static String song(String videoId, CharSequence title) {
        return !TITLES || title == null || title.length() == 0 || videoId.contentEquals(title)
                ? videoId : videoId + " \"" + title + "\"";
    }

    public static void delete() {
        writer.execute(() -> {
            for (File file : files()) {
                if (file.isFile() && !file.delete()) Logger.printInfo(() -> "Could not delete " + file.getName());
            }
        });
    }

    static void save(String message, Throwable error) {
        if (!Settings.CROSSFADE_DEBUG_LOG.get()) return;
        final long wall = System.currentTimeMillis();
        final String thread = Thread.currentThread().getName();
        writer.execute(() -> {
            try {
                if (!Settings.CROSSFADE_DEBUG_LOG.get()) return;
                File[] files = files();
                if (files.length == 0) return;
                File file = files[0];
                File dir = file.getParentFile();
                if (!dir.isDirectory() && !dir.mkdirs()) return;
                if (file.length() > MAX_FILE_BYTES) {
                    File old = files[1];
                    //noinspection ResultOfMethodCallIgnored
                    old.delete();
                    //noinspection ResultOfMethodCallIgnored
                    file.renameTo(old);
                }
                try (Writer w = new FileWriter(file, true)) {
                    String time;
                    synchronized (TIME) {
                        time = TIME.format(new Date(wall));
                    }
                    w.write(time + " [" + thread + "] " + message + "\n");
                    if (error != null) w.write("    " + error + "\n");
                }
            } catch (Exception ex) {
                Logger.printInfo(() -> "Crossfade: log line not saved", ex);
            }
        });
    }

    private static File[] files() {
        Context context = Utils.getContext();
        if (context == null) return new File[0];
        File base = context.getExternalFilesDir(null);
        if (base == null) base = context.getFilesDir();
        File dir = new File(base, "crossfade");
        return new File[]{new File(dir, "log.txt"), new File(dir, "log.1.txt")};
    }
}
