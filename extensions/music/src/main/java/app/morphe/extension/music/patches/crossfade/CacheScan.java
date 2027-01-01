/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** analyzes songs from the app's media cache that the feature store lacks */
public final class CacheScan {
    private static final long POLL_MS = 250;
    private static final int MAX_BYTES = 32 * 1024 * 1024;
    // player's usual format first
    private static final int[] PREFERRED_ITAGS = {251, 250, 249, 140};

    private static final ExecutorService thread = Executors.newSingleThreadExecutor(Threads.background("crossfade-scan"));
    private static final AtomicBoolean queued = new AtomicBoolean();
    private static volatile List<String> upcoming = Collections.emptyList();
    private static final Set<String> tried = ConcurrentHashMap.newKeySet();
    private static volatile boolean looking;
    private static final Set<String> left = ConcurrentHashMap.newKeySet();
    private static volatile boolean toldNoReader;

    private CacheScan() {
    }

    /** decode in parts gave its threads back to the phone, starts over after */
    static final class GaveWay extends InterruptedException {
        GaveWay(String reason) {
            super(reason);
        }
    }

    /** app cached only part of a song, like a skipped one */
    static final class PartlyCached extends Exception {
        PartlyCached(String message) {
            super(message);
        }
    }

    static void wake() {
        if (!Engine.ENABLED) return;
        looking = true;
        if (!queued.compareAndSet(false, true)) return;
        thread.execute(() -> {
            queued.set(false);
            try {
                scan();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Throwable t) {
                CrossfadeLog.warn("cache scan failed", t);
            }
        });
    }

    static void queueRead(List<String> next) {
        if (next.equals(upcoming)) return;
        upcoming = next;
        wake();
    }

    static long pauseForRoom(String videoId) throws InterruptedException {
        String reason = TrackLibrary.busyReason();
        if (reason == null) return 0;
        long start = SystemClock.uptimeMillis();
        CrossfadeLog.info("cache scan: " + videoId + " waits, " + reason);
        while ((reason = TrackLibrary.busyReason()) != null) {
            Thread.sleep(POLL_MS);
        }
        long waited = SystemClock.uptimeMillis() - start;
        CrossfadeLog.info(() -> String.format(Locale.US, "cache scan: %s goes on after %.1f s", videoId, waited / 1000.0));
        return waited;
    }

    static long pauseParts() throws InterruptedException {
        String reason = TrackLibrary.busyReason();
        if (reason != null) throw new GaveWay(reason);
        return 0;
    }

    static boolean mayAnalyze(String videoId) {
        return looking && upcoming.contains(videoId) || left.contains(videoId);
    }

    private static void scan() throws InterruptedException {
        try {
            scanQueue();
        } finally {
            left.clear();
            looking = queued.get();
        }
    }

    private static void scanQueue() throws InterruptedException {
        List<String> keys = AppCache.keys();
        if (keys == null) {
            if (!toldNoReader) CrossfadeLog.info("cache scan: waits for the app's cache reader, which comes with the first song it replays");
            toldNoReader = true;
            return;
        }
        List<String> queue = upcoming;
        if (queue.isEmpty()) return;
        Map<String, String> todo = songsToAnalyze(keys, queue);
        if (todo.isEmpty()) return;
        // one from an earlier measure gets planned as is, nothing waits for the new one
        for (String videoId : todo.keySet()) if (!FeatureStore.has(videoId, true)) left.add(videoId);
        looking = queued.get();
        CrossfadeLog.info(String.format(Locale.US, "cache scan: %d of the queue's next %d songs not analyzed, in the app's cache: %s",
                todo.size(), queue.size(), todo.keySet()));
        int analyzed = 0, partly = 0, failed = 0;
        long start = SystemClock.uptimeMillis();
        while (!todo.isEmpty()) {
            String videoId = pick(todo);
            String key = todo.remove(videoId);
            pauseForRoom(videoId);
            if (TrackLibrary.needsNoScan(videoId)) {
                left.remove(videoId);
                continue;
            }
            tried.add(key);
            long readStart = SystemClock.uptimeMillis();
            byte[] bytes = AppCache.readAll(key, MAX_BYTES);
            if (bytes == null) {
                CrossfadeLog.info("cache scan: the app's cache reader is gone, stopped");
                break;
            }
            long readMs = SystemClock.uptimeMillis() - readStart;
            try {
                if (bytes.length > MAX_BYTES) throw new IllegalStateException("larger than a song");
                String found = analyze(videoId, bytes, key);
                if (found == null) {
                    CrossfadeLog.info(() -> "cache scan: " + videoId + " was analyzed for the queue meanwhile");
                } else {
                    analyzed++;
                    CrossfadeLog.info(String.format(Locale.US, "cache scan: analyzed %s from the app's cache: %s, read %d KB in %d ms",
                            key, found, bytes.length / 1024, readMs));
                }
            } catch (InterruptedException e) {
                throw e;
            } catch (PartlyCached e) {
                partly++;
                CrossfadeLog.info(String.format(Locale.US, "cache scan: %s not analyzed, %d KB cached, only part of it: %s",
                        key, bytes.length / 1024, e.getMessage()));
            } catch (Throwable t) {
                failed++;
                CrossfadeLog.info(String.format(Locale.US, "cache scan: %s not analyzed, %d KB cached: %s",
                        key, bytes.length / 1024, t.getMessage() != null ? t.getMessage() : t.toString()));
            } finally {
                left.remove(videoId);
            }
        }
        if (analyzed > 0 || partly > 0 || failed > 0) {
            CrossfadeLog.info(String.format(Locale.US, "cache scan: done, %d analyzed, %d only partly cached, %d failed, %d left, in %.0f s",
                    analyzed, partly, failed, todo.size(), (SystemClock.uptimeMillis() - start) / 1000.0));
        }
    }

    @Nullable
    private static String analyze(String videoId, byte[] bytes, String key) throws Exception {
        while (true) {
            try {
                return TrackLibrary.analyzeCached(videoId, bytes, "app cache " + key);
            } catch (GaveWay e) {
                CrossfadeLog.info("cache scan: " + videoId + " gives way, " + e.getMessage() + ", starts over after");
                pauseForRoom(videoId);
                if (TrackLibrary.needsNoScan(videoId)) return null;
            }
        }
    }

    private static Map<String, String> songsToAnalyze(List<String> keys, List<String> only) {
        Map<String, String> todo = new LinkedHashMap<>();
        Map<String, Integer> rank = new LinkedHashMap<>();
        for (String key : keys) {
            if (tried.contains(key)) continue;
            int first = key.indexOf('.'), last = key.lastIndexOf('.');
            if (first <= 0 || last <= first) continue;
            String videoId = key.substring(0, first);
            if (!only.contains(videoId)) continue;
            String format = key.substring(first + 1, last);
            int colon = format.indexOf(':');
            int itag;
            try {
                itag = Integer.parseInt(colon < 0 ? format : format.substring(0, colon));
            } catch (NumberFormatException e) {
                continue;
            }
            if (!MediaTap.isAudio(itag) || TrackLibrary.needsNoScan(videoId)) continue;
            int r = preference(itag);
            Integer had = rank.get(videoId);
            if (had != null && had <= r) continue;
            rank.put(videoId, r);
            todo.put(videoId, key);
        }
        Map<String, String> ordered = new LinkedHashMap<>();
        for (String videoId : only) if (todo.containsKey(videoId)) ordered.put(videoId, todo.get(videoId));
        return ordered;
    }

    private static int preference(int itag) {
        for (int i = 0; i < PREFERRED_ITAGS.length; i++) if (PREFERRED_ITAGS[i] == itag) return i;
        return PREFERRED_ITAGS.length;
    }

    private static String pick(Map<String, String> todo) {
        @Nullable String next = TrackLibrary.nextId();
        if (next != null && todo.containsKey(next)) return next;
        Iterator<String> it = todo.keySet().iterator();
        return it.next();
    }
}
