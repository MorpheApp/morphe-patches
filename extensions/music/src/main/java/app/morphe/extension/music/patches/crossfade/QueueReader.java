/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.music.patches.AdaptiveCrossfadePatch;
import app.morphe.extension.music.patches.jam.YouTubeMusicBridge;
import app.morphe.extension.music.patches.jam.YouTubeMusicBridge.QueueAccess;

/** reads which track the app's queue plays after the current one */
final class QueueReader {
    private static final long TIMEOUT_MS = 2000;
    static final int UPCOMING = 3;

    private static volatile List<String> upcoming = Collections.emptyList();
    private static volatile String wrapsOnto;

    private QueueReader() {
    }

    @Nullable
    static String[] currentAndNext(@Nullable String playing) {
        QueueAccess access = YouTubeMusicBridge.current();
        if (access == null) return null;
        return onQueueThread(access, () -> read(access, playing));
    }

    static long currentItem() {
        try {
            QueueAccess access = YouTubeMusicBridge.current();
            Object[] items = access == null ? null : access.patch_jamItems();
            int at = items == null ? -1 : access.patch_jamCurrent();
            return at < 0 || at >= items.length || items[at] == null ? 0 : access.patch_jamItemId(items[at]);
        } catch (Exception e) {
            CrossfadeLog.warn("queue item not read", e);
            return 0;
        }
    }

    static boolean wrapsOnto(String id) {
        return AdaptiveCrossfadePatch.repeatsQueue() && id.equals(wrapsOnto);
    }

    static List<String> upcoming() {
        return upcoming;
    }

    private static List<String> upcoming(QueueAccess access, Object[] items, int current) {
        List<String> ids = new ArrayList<>();
        if (items != null && current >= 0) {
            for (int i = current + 1; i < items.length && ids.size() < UPCOMING; i++) add(ids, access, items[i]);
        }
        Object[] after = afterEnd(access, items, current);
        if (after != null) {
            for (int i = 0; i < after.length && ids.size() < UPCOMING; i++) add(ids, access, after[i]);
        }
        return Collections.unmodifiableList(ids);
    }

    @Nullable
    private static Object[] afterEnd(QueueAccess access, @Nullable Object[] items, int current) {
        if (AdaptiveCrossfadePatch.repeatsQueue() && items != null && current >= 0 && current < items.length) {
            return Arrays.copyOf(items, current + 1);
        }
        return access.patch_jamAutoplayItems();
    }

    private static void add(List<String> ids, QueueAccess access, Object item) {
        String id = item == null ? null : access.patch_jamVideoId(item);
        if (id != null && !ids.contains(id)) ids.add(id);
    }

    @Nullable
    private static <T> T onQueueThread(QueueAccess access, Callable<T> read) {
        // queue lists are only consistent on the queue's own thread
        FutureTask<T> task = new FutureTask<>(read);
        try {
            Executor executor = access.patch_jamExecutor();
            if (executor == null) return null;
            executor.execute(task);
            return task.get(TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            task.cancel(false);
            CrossfadeLog.info("queue read failed: " + e);
            return null;
        }
    }

    private static String[] read(QueueAccess access, @Nullable String playing) {
        Object[] items = access.patch_jamItems();
        int current = playingAt(access, items, access.patch_jamCurrent(), playing);
        upcoming = upcoming(access, items, current);
        wrapsOnto = items != null && items.length > 0 && current == items.length - 1 && items[current] != null
                && isAt(access, items, 0, access.patch_jamVideoId(items[current])) ? access.patch_jamVideoId(items[0]) : null;
        Object currentItem = items != null && current >= 0 && current < items.length ? items[current] : null;
        Object nextItem = null;
        if (items != null && current >= 0 && current + 1 < items.length) {
            nextItem = items[current + 1];
        } else {
            Object[] after = afterEnd(access, items, current);
            if (after != null && after.length > 0) nextItem = after[0];
        }
        return new String[]{
                currentItem == null ? null : access.patch_jamVideoId(currentItem),
                currentItem == null ? null : titleOf(access, currentItem),
                nextItem == null ? null : access.patch_jamVideoId(nextItem),
                nextItem == null ? null : titleOf(access, nextItem)};
    }

    // queue index if playing is there, else its nearest copy, else the index as is
    private static int playingAt(QueueAccess access, Object[] items, int current, @Nullable String playing) {
        if (items == null || playing == null || playing.isEmpty() || isAt(access, items, current, playing)) return current;
        int from = current >= 0 && current < items.length ? current : 0;
        for (int d = 1; d < items.length; d++) {
            if (isAt(access, items, from - d, playing)) return from - d;
            if (isAt(access, items, from + d, playing)) return from + d;
        }
        return isAt(access, items, from, playing) ? from : current;
    }

    private static boolean isAt(QueueAccess access, Object[] items, int i, String id) {
        return i >= 0 && i < items.length && items[i] != null && id.equals(access.patch_jamVideoId(items[i]));
    }

    private static String titleOf(QueueAccess access, Object item) {
        try {
            return access.patch_jamTitle(item);
        } catch (Exception e) {
            CrossfadeLog.warn("queue title not read", e);
            return null;
        }
    }
}
