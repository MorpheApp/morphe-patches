/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6279
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.*;

import android.content.Context;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.QueueAccess;
import app.morphe.extension.music.patches.PlaylistTagsProto.Entry;
import app.morphe.extension.music.patches.jam.QueueCommand;
import app.morphe.extension.music.shared.VideoInformation;

/**
 * Replaces items of the local queue. Duplicate tracks are separate items, so items are compared by identity.
 */
final class ManualSongReplacement {
    /**
     * A music video source and its song replacement, which the audio/video switch switches between.
     */
    record Pair(String video, String audio) {
    }

    /**
     * An item that replaced a source track.
     *
     * @param explicitVideo If the user switched back to the source video.
     */
    private record Choice(WeakReference<Object> row, Entry entry, @Nullable Pair pair, boolean explicitVideo) {
    }

    /**
     * An enqueue of a replacement. The queue can add the item after the wait times out,
     * so it is kept until the queue shows it was added or the queue changes.
     */
    private record Insertion(QueueAccess queue, Object lane, Object[] before, Object source, String target) {
    }

    private static final long EXECUTOR_TIMEOUT_MILLISECONDS = 5_000;
    private static final long INSERT_WAIT_MILLISECONDS = 4_000;
    private static final long MOVE_WAIT_MILLISECONDS = 1_500;

    // Music video types of the renderer.
    private static final int MUSIC_VIDEO_TYPE_ATV = 1;
    private static final int MUSIC_VIDEO_TYPE_OMV = 2;
    private static final int MUSIC_VIDEO_TYPE_UGC = 3;
    private static final int[] MUSIC_VIDEO_TYPE_PATH = {7, 48_687_757, 136_656_028, 136_657_325};
    private static final int MUSIC_VIDEO_TYPE = 2;

    // Main thread readers must never wait for a lock held while the queue executor runs,
    // so the replaced items are a copy on write list. Writers hold queueEditLock.
    private static final List<Choice> replaced = new CopyOnWriteArrayList<>();
    private static volatile WeakReference<Object> replacedLane = new WeakReference<>(null);
    private static final Map<Object, Object> pending = new IdentityHashMap<>();

    @Nullable
    private static volatile Insertion insertion;
    @Nullable
    private static Object[] expectedAfterRemoval;

    private ManualSongReplacement() {
    }

    // region Replaced items

    @Nullable
    private static Choice choice(QueueAccess queue, Object row) {
        if (queue.patch_atvPrimaryLane() != replacedLane.get()) return null;
        for (Choice choice : replaced) {
            if (choice.row.get() == row) return choice;
        }
        return null;
    }

    private static void useLane(Object lane) {
        if (replacedLane.get() != lane) {
            replaced.clear();
            replacedLane = new WeakReference<>(lane);
        }
    }

    private static int musicVideoType(@Nullable byte[] payload) {
        return payload == null ? 0 : (int) QueueOrigin.renderer(payload).messagePath(MUSIC_VIDEO_TYPE_PATH)
                .varintField(MUSIC_VIDEO_TYPE);
    }

    /**
     * @return The pair if the source is a music video and the replacement is its song.
     */
    @Nullable
    private static Pair pair(Object row, @Nullable Entry entry) {
        if (entry == null) return null;
        var selection = ReplacementMappings.selection(entry.video());
        if (selection == null) return null;
        var saved = QueueOrigin.source(row);
        int sourceType = musicVideoType(saved == null ? QueueOrigin.payload(row) : saved.original());
        return (sourceType == MUSIC_VIDEO_TYPE_OMV || sourceType == MUSIC_VIDEO_TYPE_UGC)
                && musicVideoType(selection.renderer()) == MUSIC_VIDEO_TYPE_ATV
                ? new Pair(entry.video(), selection.target())
                : null;
    }

    /**
     * @return The video and song an item switches between, or null if it is not a replaced music video.
     */
    @Nullable
    static Pair manualPair(QueueAccess queue, Object row) {
        if (!ManualSongReplacementPatch.enabled()) return null;
        Choice choice = choice(queue, row);
        if (choice != null) {
            return choice.pair != null && choice.pair.audio.equals(ReplacementMappings.target(choice.entry.video()))
                    ? choice.pair
                    : null;
        }

        var saved = QueueOrigin.source(row);
        if (saved != null) {
            return saved.target().equals(ReplacementMappings.target(saved.entry().video()))
                    ? pair(row, saved.entry())
                    : null;
        }

        Insertion pendingInsert = insertion;
        if (pendingInsert != null && pendingInsert.queue == queue && pendingInsert.lane == queue.patch_atvPrimaryLane()
                && row != pendingInsert.source && pendingInsert.target.equals(queue.patch_atvVideoId(row))) {
            Object[] rows = queue.patch_atvItems();
            int at = index(rows, row);
            if (at >= 0 && inserted(pendingInsert.before, rows, at)) return manualPair(queue, pendingInsert.source);
        }

        byte[] payload = QueueOrigin.payload(row);
        return payload == null ? null : pair(row, QueueOrigin.entry(payload));
    }

    static boolean explicitVideo(QueueAccess queue, Object row) {
        Choice choice = choice(queue, row);
        if (choice != null) return choice.explicitVideo;
        var saved = QueueOrigin.source(row);
        return saved != null && saved.video();
    }

    /**
     * @return The source track of an item that plays a replacement, or null.
     */
    @Nullable
    static Entry replacedEntry(QueueAccess queue, Object row) {
        Choice choice = choice(queue, row);
        if (choice != null) return choice.entry;
        var saved = QueueOrigin.source(row);
        return saved == null ? null : saved.entry();
    }

    /**
     * @return If automatic version changes must leave the item at the index alone.
     */
    static boolean protectedAt(QueueAccess queue, int index) {
        if (!ManualSongReplacementPatch.enabled()) return false;
        if (ManualSongReplacementPatch.mapped(queue, index)) return true;
        if (replaced.isEmpty() && pending.isEmpty()) return false;
        Object[] rows = queue.patch_atvItems();
        return rows != null && index >= 0 && index < rows.length
                && (pending.containsKey(rows[index]) || choice(queue, rows[index]) != null);
    }

    /**
     * Moves the source of an item to the item that replaced it.
     *
     * @param video If the replacement is the source music video.
     */
    static void transfer(QueueAccess queue, Object before, Object after, @Nullable Pair pair, boolean video) {
        // The queue and the worker can both report the same new item.
        if (replacedEntry(queue, after) != null) return;
        Entry entry = replacedEntry(queue, before);
        if (entry == null) {
            byte[] payload = QueueOrigin.payload(before);
            entry = payload == null ? null : QueueOrigin.entry(payload);
        }
        if (entry == null) return;

        useLane(queue.patch_atvPrimaryLane());
        replaced.removeIf(choice -> choice.row.get() == null || choice.row.get() == before);
        replaced.add(new Choice(new WeakReference<>(after), entry, pair, video));

        // Save the source in the new item, so it is kept when the app restores the queue.
        if (after instanceof ManualSongReplacementPatch.Row targetRow) {
            var saved = QueueOrigin.source(before);
            byte[] original = saved == null ? QueueOrigin.payload(before) : saved.original();
            byte[] payload = QueueOrigin.payload(after);
            String target = ReplacementMappings.target(entry.video());
            if (original != null && payload != null && target != null) {
                targetRow.patch_setPlaylistPayload(QueueOrigin.mark(payload, original, target, video));
            }
        }
        if (pair != null) syncManualMode(queue, after, pair);
    }

    // endregion

    // region Pending insertion

    static boolean isRequestedTarget(String videoId) {
        Insertion pendingInsert = insertion;
        return pendingInsert != null && pendingInsert.target.equals(videoId);
    }

    static boolean sent(QueueAccess queue, Object[] before, Object source, String target) {
        if (insertion != null) return false;
        insertion = new Insertion(queue, queue.patch_atvPrimaryLane(), before.clone(), source, target);
        return true;
    }

    static void removing(Object[] expected) {
        expectedAfterRemoval = expected;
    }

    static void settled() {
        insertion = null;
        expectedAfterRemoval = null;
    }

    /**
     * Completes or undoes an enqueue that was not confirmed. Called with queueEditLock held.
     *
     * @return If no enqueue is pending anymore.
     */
    static boolean reconcile(QueueAccess queue) throws Exception {
        Insertion pendingInsert = insertion;
        if (pendingInsert == null) return true;
        if (pendingInsert.queue != queue || pendingInsert.lane != queue.patch_atvPrimaryLane()) {
            settled();
            return true;
        }

        return onExecutor(queue.patch_atvExecutor(), () -> {
            Object[] rows = queue.patch_atvItems();
            if (expectedAfterRemoval != null) {
                if (!sameRows(expectedAfterRemoval, rows)) return false;
                settled();
                return true;
            }
            if (rows == null || rows.length != pendingInsert.before.length + 1) return false;

            int at = -1;
            for (int i = 0; i < rows.length; i++) {
                if (pendingInsert.target.equals(queue.patch_atvVideoId(rows[i])) && inserted(pendingInsert.before, rows, i)) {
                    if (at >= 0) return false;
                    at = i;
                }
            }
            if (at < 0) return false;

            Object added = rows[at];
            if (queue.patch_atvCurrentIndex() == at) {
                // The user selected the new item. Complete the replacement only if
                // removing the source leaves the new item in the place of the source.
                int source = index(pendingInsert.before, pendingInsert.source);
                if (source < 0 || source != at && source + 1 != at) return false;
                Pair pair = manualPair(queue, pendingInsert.source);
                expectedAfterRemoval = pendingInsert.before.clone();
                expectedAfterRemoval[source] = added;
                queue.patch_atvRemove(pendingInsert.source);
                transfer(queue, pendingInsert.source, added, pair,
                        pair != null && pendingInsert.target.equals(pair.video));
            } else {
                expectedAfterRemoval = pendingInsert.before;
                queue.patch_atvRemove(added);
            }
            if (!sameRows(expectedAfterRemoval, queue.patch_atvItems())) return false;
            settled();
            return true;
        });
    }

    // endregion

    /**
     * Replaces a queue item with another track. Called on a background thread.
     *
     * @param stillSelected If the replacement is still wanted.
     * @return If the item was replaced.
     */
    static boolean replace(@Nullable Context context, QueueAccess queue, Object selected, String target,
                           BooleanSupplier stillSelected) throws Exception {
        String sourceId = queue.patch_atvVideoId(selected);
        if (sourceId.equals(target)) return false;

        Object ticket = new Object();
        synchronized (AutoSongVersionPatch.queueEditLock) {
            pending.put(selected, ticket);
        }
        try {
            synchronized (AutoSongVersionPatch.queueEditLock) {
                if (!stillSelected.getAsBoolean() || pending.get(selected) != ticket) return false;
                AutoSongVersionPatch.listenToQueue(queue);
                Object lane = queue.patch_atvPrimaryLane();
                if (queue.patch_atvExecutor() == null || !reconcile(queue)) return false;

                Object[] before = queue.patch_atvItems();
                int current = queue.patch_atvCurrentIndex();
                int position = index(before, selected);
                if (current < 0 || position < current) return false;
                if (position > current) return replaceUpcoming(queue, lane, selected, target, stillSelected);

                if (context == null || !sourceId.equals(VideoInformation.getVideoId())
                        || !switchManualInQueue(context, queue, sourceId, target)) return false;
                Object[] after = queue.patch_atvItems();
                if (!replaced(before, after, current) || !target.equals(queue.patch_atvVideoId(after[current]))) {
                    return false;
                }
                transfer(queue, selected, after[current], manualPair(queue, selected), false);
                return true;
            }
        } finally {
            synchronized (AutoSongVersionPatch.queueEditLock) {
                pending.remove(selected, ticket);
            }
        }
    }

    /**
     * Enqueues the target after the current item, moves it to the place of the source and removes the source.
     */
    private static boolean replaceUpcoming(QueueAccess queue, Object lane, Object selected, String target,
                                           BooleanSupplier stillSelected) throws Exception {
        Executor executor = queue.patch_atvExecutor();
        Object[] before = queue.patch_atvItems();
        int current = queue.patch_atvCurrentIndex();
        int position = index(before, selected);
        if (executor == null || current < 0 || position <= current || !sameQueue(queue, lane)) return false;

        final int next = current + 1;
        byte[] command = QueueCommand.encode(target, true);
        boolean sent = onExecutor(executor, () -> {
            if (!stillSelected.getAsBoolean() || !sameQueue(queue, lane) || current != queue.patch_atvCurrentIndex()
                    || !sameRows(before, queue.patch_atvItems()) || !sent(queue, before, selected, target)) return false;
            queue.patch_atvEnqueue(command);
            return true;
        });
        if (!sent) return false;

        Object[] added = new Object[1];
        boolean confirmed = await(() -> {
            if (!sameQueue(queue, lane) || current != queue.patch_atvCurrentIndex()) return true;
            Object[] rows = queue.patch_atvItems();
            if (!inserted(before, rows, next) || !target.equals(queue.patch_atvVideoId(rows[next]))) return false;
            added[0] = rows[next];
            return true;
        }, INSERT_WAIT_MILLISECONDS);
        Object insertedItem = added[0];
        if (!confirmed || insertedItem == null) {
            reconcile(queue);
            return false;
        }

        boolean committed = false;
        try {
            boolean moved = onExecutor(executor, () -> {
                Object[] rows = queue.patch_atvItems();
                if (!stillSelected.getAsBoolean() || !sameQueue(queue, lane) || queue.patch_atvCurrentIndex() != current
                        || !inserted(before, rows, next) || rows[next] != insertedItem) return false;
                if (next != position) queue.patch_atvMove(next, position);
                return true;
            });
            if (!moved || !await(() -> index(queue.patch_atvItems(), insertedItem) == position, MOVE_WAIT_MILLISECONDS)) {
                return false;
            }

            committed = onExecutor(executor, () -> {
                Object[] rows = queue.patch_atvItems();
                if (!stillSelected.getAsBoolean() || !sameQueue(queue, lane) || !inserted(before, rows, position)
                        || rows[position] != insertedItem || queue.patch_atvCurrentIndex() != current) return false;
                Object[] expected = before.clone();
                expected[position] = insertedItem;
                removing(expected);
                queue.patch_atvRemove(selected);
                return true;
            });
            if (!committed) return false;

            Entry entry = replacedEntry(queue, selected);
            if (entry == null) {
                byte[] payload = QueueOrigin.payload(selected);
                entry = payload == null ? null : QueueOrigin.entry(payload);
            }
            if (entry != null) {
                useLane(lane);
                replaced.removeIf(choice -> choice.row.get() == null || choice.row.get() == selected);
                replaced.add(new Choice(new WeakReference<>(insertedItem), entry, pair(selected, entry), false));
            }
            if (!await(() -> replaced(before, queue.patch_atvItems(), position, insertedItem), MOVE_WAIT_MILLISECONDS)) {
                return false;
            }
            settled();
            return true;
        } finally {
            if (!committed) {
                // Put the queue back how it was.
                onExecutor(executor, () -> {
                    if (!sameQueue(queue, lane)) return null;
                    Object[] rows = queue.patch_atvItems();
                    int at = index(rows, insertedItem);
                    if (at >= 0 && at != queue.patch_atvCurrentIndex() && index(rows, selected) >= 0) {
                        removing(before);
                        queue.patch_atvRemove(insertedItem);
                        if (sameRows(before, queue.patch_atvItems())) settled();
                    }
                    return null;
                });
            }
        }
    }

    private static <T> T onExecutor(Executor executor, Callable<T> action) throws Exception {
        FutureTask<T> task = new FutureTask<>(action);
        executor.execute(task);
        try {
            return task.get(EXECUTOR_TIMEOUT_MILLISECONDS, TimeUnit.MILLISECONDS);
        } finally {
            task.cancel(false);
        }
    }

    private static boolean sameQueue(QueueAccess queue, Object lane) {
        return capturedQueue() == queue && queue.patch_atvLocal() && queue.patch_atvPrimaryLane() == lane;
    }

    private static boolean sameRows(@Nullable Object[] left, @Nullable Object[] right) {
        if (left == null || right == null || left.length != right.length) return false;
        for (int i = 0; i < left.length; i++) {
            if (left[i] != right[i]) return false;
        }
        return true;
    }

    /**
     * @return The index of the item, or -1 if the items do not have it exactly once.
     */
    static int index(@Nullable Object[] items, @Nullable Object item) {
        if (items == null || item == null) return -1;
        int found = -1;
        for (int i = 0; i < items.length; i++) {
            if (items[i] != item) continue;
            if (found >= 0) return -1;
            found = i;
        }
        return found;
    }

    /**
     * @return If the items after differ from the items before only by the target at the index.
     */
    private static boolean replaced(@Nullable Object[] before, @Nullable Object[] after, int at, Object target) {
        if (before == null || after == null || at < 0 || at >= before.length || before.length != after.length) {
            return false;
        }
        for (int i = 0; i < before.length; i++) {
            if (after[i] != (i == at ? target : before[i])) return false;
        }
        return true;
    }

    private static boolean replaced(@Nullable Object[] before, @Nullable Object[] after, int at) {
        return after != null && at >= 0 && at < after.length && replaced(before, after, at, after[at]);
    }

    /**
     * @return If the items after are the items before with one new item added at the index.
     */
    static boolean inserted(@Nullable Object[] before, @Nullable Object[] after, int at) {
        if (before == null || after == null || at < 0 || at >= after.length || after.length != before.length + 1) {
            return false;
        }
        for (int i = 0; i < before.length; i++) {
            if (before[i] == after[at] || before[i] != after[i < at ? i : i + 1]) return false;
        }
        return true;
    }
}
