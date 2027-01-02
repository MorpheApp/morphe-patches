/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;

/** app media cache, read in process */
public final class AppCache {
    /** on the app's decrypting cache source */
    public interface Source {
        boolean patch_readsPlayerCache();

        Object patch_copy();

        long patch_open(String key, long position);

        int patch_read(byte[] buffer, int offset, int length);

        void patch_close();

        Set<?> patch_caches();

        Set<?> patch_keys(Object cache);
    }

    // kept for good, a weak ref got dropped soon after the player closed it and then nothing could read
    @Nullable
    private static volatile Source template;
    private static final ExecutorService reader = Threads.single("crossfade-cache");
    // set while reading for CacheScan so the tap skips it
    private static final ThreadLocal<Boolean> untapped = new ThreadLocal<>();

    private AppCache() {
    }

    /** Injection point. */
    public static void onSourceOpen(Object source) {
        if (!Engine.ENABLED || template != null || !(source instanceof Source s)) return;
        try {
            if (s.patch_readsPlayerCache()) {
                template = s;
                CacheScan.wake();
            }
        } catch (Throwable t) {
            CrossfadeLog.warn("app cache: source check failed", t);
        }
    }

    static void readLater(Runnable reads) {
        reader.execute(reads);
    }

    static long read(String key, long position) {
        Source source = copy();
        if (source == null) return -1;
        long start = System.currentTimeMillis(), total = 0;
        try {
            source.patch_open(key, position);
            byte[] buffer = new byte[64 * 1024];
            for (int n; (n = source.patch_read(buffer, 0, buffer.length)) >= 0; ) total += n;
        } catch (Throwable t) {
            CrossfadeLog.info("app cache: " + key + " at " + position / 1024 + " KB: " + t);
        } finally {
            try {
                source.patch_close();
            } catch (Throwable e) {
                CrossfadeLog.warn("app cache: not closed", e);
            }
        }
        CrossfadeLog.info(String.format(Locale.US, "app cache: read %s from %d KB, %d KB in %d ms",
                key, position / 1024, total / 1024, System.currentTimeMillis() - start));
        return total;
    }

    static boolean untapped() {
        return untapped.get() == Boolean.TRUE;
    }

    @Nullable
    static List<String> keys() {
        Source t = template;
        if (t == null) return null;
        List<String> keys = new ArrayList<>();
        try {
            for (Object cache : t.patch_caches()) {
                for (Object key : t.patch_keys(cache)) if (key instanceof String k) keys.add(k);
            }
        } catch (Throwable e) {
            CrossfadeLog.warn("app cache: listing keys failed", e);
            return null;
        }
        return keys;
    }

    @Nullable
    static byte[] readAll(String key, int max) {
        Source source = copy();
        if (source == null) return null;
        ByteArrayOutputStream out = new ByteArrayOutputStream(4 * 1024 * 1024);
        untapped.set(Boolean.TRUE);
        try {
            source.patch_open(key, 0);
            byte[] buffer = new byte[64 * 1024];
            for (int n; out.size() <= max && (n = source.patch_read(buffer, 0, buffer.length)) >= 0; ) {
                out.write(buffer, 0, n);
            }
        } catch (Throwable t) {
            CrossfadeLog.info("app cache: " + key + " read up to " + out.size() / 1024 + " KB: " + t);
        } finally {
            try {
                source.patch_close();
            } catch (Throwable e) {
                CrossfadeLog.warn("app cache: not closed", e);
            }
            untapped.remove();
        }
        return out.toByteArray();
    }

    @Nullable
    private static Source copy() {
        Source t = template;
        if (t == null) return null;
        try {
            return (Source) t.patch_copy();
        } catch (Throwable e) {
            CrossfadeLog.warn("app cache: copy failed", e);
            return null;
        }
    }
}
