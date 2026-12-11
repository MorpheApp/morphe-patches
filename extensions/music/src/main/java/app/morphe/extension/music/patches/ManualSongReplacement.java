package app.morphe.extension.music.patches;

import android.content.Context;
import java.lang.ref.WeakReference;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.IdentityHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Callable;
import java.util.function.BooleanSupplier;
import app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.QueueAccess;
import app.morphe.extension.music.patches.jam.QueueCommand;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.music.settings.Settings;

import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.*;

final class ManualSongReplacement {
    // Writers hold queueEditLock; native/main-thread readers must never wait on a lock
    // held across queue executor work or player callbacks. Choices are few and written only
    // after a confirmed mutation, so a copy-on-write list avoids that lock inversion.
    record Pair(String video, String audio) {}
    private record Choice(WeakReference<Object> row, String original, PlaylistTagsProto.Entry entry,
                          Pair pair, boolean explicitVideo) {
        Choice(WeakReference<Object> row, String original, PlaylistTagsProto.Entry entry) {
            this(row, original, entry, null, false);
        }
    }
    static int type(byte[] payload) {
        if (payload == null) return 0;
        var proto = new ProtoMessage(payload);
        if (proto.stringField(10).isEmpty()) proto = proto.messagePath(1, 51779701);
        return (int) proto.messagePath(7, 48687757, 136656028, 136657325).varintField(2);
    }
    private static Pair pair(Object row, PlaylistTagsProto.Entry entry) {
        if (entry == null || !(row instanceof PlaylistReplacement.Row source)) return null;
        var selection = PlaylistReplacement.mappings.selection(entry);
        if (selection == null) return null;
        var saved = QueueOrigin.source(row);
        int sourceType = type(saved == null ? PlaylistTagsPatch.serialize(source.patch_playlistPayload()) : saved.original());
        return (sourceType == 2 || sourceType == 3) && type(selection.renderer()) == 1
                ? new Pair(entry.video(), selection.target()) : null;
    }
    static Pair manualPair(QueueAccess queue, Object row) {
        if (!PlaylistReplacement.enabled()) return null;
        if (queue.patch_atvPrimaryLane() == lane.get())
            for (var choice : originals) if (choice.row.get() == row) {
                return choice.pair != null && choice.pair.audio.equals(PlaylistReplacement.mappings.get(choice.original))
                        ? choice.pair : null;
            }
        var saved = QueueOrigin.source(row);
        if (saved != null) return saved.target().equals(PlaylistReplacement.mappings.get(saved.entry().video()))
                ? pair(row, saved.entry()) : null;
        Insertion tx = insertion;
        if (tx != null && tx.queue == queue && tx.owner == queue.patch_atvPrimaryLane() && row != tx.source
                && tx.target.equals(queue.patch_atvVideoId(row))) {
            Object[] rows = queue.patch_atvItems();
            int at = ManualQueue.index(rows, row);
            if (at >= 0 && ManualQueue.inserted(tx.before, rows, at)) return manualPair(queue, tx.source);
        }
        if (!(row instanceof PlaylistReplacement.Row source)) return null;
        var entry = PlaylistTagsProto.entry(PlaylistTagsPatch.serialize(source.patch_playlistPayload()));
        return pair(row, entry);
    }
    static boolean explicitVideo(QueueAccess queue, Object row) {
        if (queue.patch_atvPrimaryLane() == lane.get())
            for (var choice : originals) if (choice.row.get() == row) return choice.explicitVideo;
        var saved = QueueOrigin.source(row);
        return saved != null && saved.video();
    }
    static void transfer(QueueAccess queue, Object before, Object after, Pair pair, boolean video) {
        // Native completion and its worker may both acknowledge the same item.
        // Never replace its retained source with the newly inserted endpoint.
        if (replacedEntry(queue, after) != null) return;
        var entry = replacedEntry(queue, before);
        if (entry == null && before instanceof PlaylistReplacement.Row source)
            entry = PlaylistTagsProto.entry(PlaylistTagsPatch.serialize(source.patch_playlistPayload()));
        if (entry == null) return;
        if (lane.get() != queue.patch_atvPrimaryLane()) {
            originals.clear(); lane = new WeakReference<>(queue.patch_atvPrimaryLane());
        }
        originals.removeIf(choice -> choice.row.get() == null || choice.row.get() == before);
        originals.add(new Choice(new WeakReference<>(after), entry.video(), entry, pair, video));
        if (after instanceof PlaylistReplacement.Row targetRow) {
            var saved = QueueOrigin.source(before);
            byte[] original = saved == null ? QueueOrigin.payload(before) : saved.original();
            String mapped = PlaylistReplacement.mappings.get(entry.video());
            if (original != null && mapped != null) targetRow.patch_setPlaylistPayload(
                    QueueOrigin.mark(QueueOrigin.payload(after), original, mapped, video));
        }
        if (pair != null) EnableAudioVideoSwitchPatch.syncManualMode(queue, after, pair);
    }
    private static final CopyOnWriteArrayList<Choice> originals = new CopyOnWriteArrayList<>();
    private static final IdentityHashMap<Object, Object> pending = new IdentityHashMap<>();
    private static volatile WeakReference<Object> lane = new WeakReference<>(null);

    private static String lookup(Object row) {
        for (Choice choice : originals) if (choice.row.get() == row) return choice.original;
        return null;
    }

    // Test seam for the exact in-memory insertion receipt identity.
    static String original(QueueAccess queue, Object row) {
        return queue.patch_atvPrimaryLane() == lane.get() ? lookup(row) : null;
    }

    static PlaylistTagsProto.Entry replacedEntry(QueueAccess queue, Object row) {
        if (lane.get() == queue.patch_atvPrimaryLane())
            for (var choice : originals) if (choice.row.get() == row) return choice.entry;
        var saved = QueueOrigin.source(row);
        return saved == null ? null : saved.entry();
    }

    static boolean protectedAt(QueueAccess queue, int index) {
        if (!PlaylistReplacement.enabled()) return false;
        if (PlaylistReplacement.mapped(queue, index)) return true;
        if (originals.isEmpty() && pending.isEmpty()) return false;
        Object[] rows = queue.patch_atvItems();
        return rows != null && index >= 0 && index < rows.length && (pending.containsKey(rows[index])
                || queue.patch_atvPrimaryLane() == lane.get() && lookup(rows[index]) != null);
    }

    // One outstanding manual native enqueue. A timeout is not a cancellation:
    // retain its receipt until a native event proves insertion or the lane changes.
    private record Insertion(QueueAccess queue, Object owner, Object[] before, Object source,
                             String target, int at) {}
    private static volatile Insertion insertion;
    private static Object[] expectedAfterRemoval;

    static boolean requestedTarget(String id) {
        Insertion tx = insertion;
        return tx != null && tx.target.equals(id);
    }

    static boolean sent(QueueAccess queue, Object[] before, Object source, String target, int at) {
        if (insertion != null) return false;
        insertion = new Insertion(queue, queue.patch_atvPrimaryLane(), before.clone(), source, target, at);
        return true;
    }
    static void removing(Object[] expected) { expectedAfterRemoval = expected; }
    static void settled() { insertion = null; expectedAfterRemoval = null; }

    /** Called by workers holding queueEditLock; never by a native/main-thread callback. */
    static boolean reconcile(QueueAccess queue) throws Exception {
        Insertion tx = insertion;
        if (tx == null) return true;
        if (tx.queue != queue || tx.owner != queue.patch_atvPrimaryLane()) {
            settled();
            return true;
        }
        return read(queue.patch_atvExecutor(), () -> {
            Object[] rows = queue.patch_atvItems();
            if (expectedAfterRemoval != null) {
                if (!sameRows(expectedAfterRemoval, rows)) return false;
                settled();
                return true;
            }
            if (rows == null || rows.length != tx.before.length + 1) return false;
            int at = -1;
            for (int i = 0; i < rows.length; i++) {
                if (tx.target.equals(queue.patch_atvVideoId(rows[i])) && ManualQueue.inserted(tx.before, rows, i)) {
                    if (at >= 0) return false;
                    at = i;
                }
            }
            if (at < 0) return false;
            Object added = rows[at];
            int current = queue.patch_atvCurrentIndex();
            if (current == at) {
                int source = ManualQueue.index(tx.before, tx.source);
                // The user selected the inserted item. Complete only if removing A
                // leaves B in precisely A's original slot, otherwise defer cleanup.
                if (source < 0 || (source != at && source + 1 != at)) return false;
                Pair pair = manualPair(queue, tx.source);
                expectedAfterRemoval = tx.before.clone();
                expectedAfterRemoval[source] = added;
                queue.patch_atvRemove(tx.source);
                transfer(queue, tx.source, added, pair, pair != null && tx.target.equals(pair.video));
            } else {
                expectedAfterRemoval = tx.before;
                queue.patch_atvRemove(added); // exact identity, including duplicate IDs
            }
            if (!sameRows(expectedAfterRemoval, queue.patch_atvItems())) return false;
            settled();
            return true;
        });
    }

    private static <T> T read(Executor executor, Callable<T> action) throws Exception {
        FutureTask<T> task = new FutureTask<>(action);
        executor.execute(task);
        try {
            return task.get(5, TimeUnit.SECONDS);
        } finally {
            task.cancel(false);
        }
    }

    static String replace(Context context, QueueAccess queue, Object selected, String target, BooleanSupplier stillSelected) throws Exception {
        Object scope = queue.patch_atvPrimaryLane();
        String sourceId = queue.patch_atvVideoId(selected);
        if (sourceId.equals(target)) return "Already selected";
        Object ticket = new Object();
        synchronized (AutoSongVersionPatch.queueEditLock) {
            pending.put(selected, ticket);
        }
        try {
            synchronized (AutoSongVersionPatch.queueEditLock) {
                if (!stillSelected.getAsBoolean() || pending.get(selected) != ticket) return "A newer selection is pending";
                return replaceVerified(context, queue, scope, selected, sourceId, target, stillSelected);
            }
        } finally {
            synchronized (AutoSongVersionPatch.queueEditLock) {
                pending.remove(selected, ticket);
            }
        }
    }

    static String replaceVerified(Context context, QueueAccess queue, Object scope, Object selected,
                                  String sourceId, String target, BooleanSupplier stillSelected) throws Exception {
        AutoSongVersionPatch.listenToQueue(queue);
        synchronized (AutoSongVersionPatch.queueEditLock) {
            if (!stillSelected.getAsBoolean() || !sameQueue(queue, scope)) return "Queue selection changed";
            Executor executor = queue.patch_atvExecutor();
            if (executor == null) return "Queue unavailable";
            if (!reconcile(queue)) return "Native insertion pending";
            Object owner = queue.patch_atvPrimaryLane();
            Object[] before = queue.patch_atvItems();
            int current = queue.patch_atvCurrentIndex();
            int position = ManualQueue.index(before, selected);
            if (current < 0 || position < current) return "Queue selection changed";
            if (position == current) {
                if (context == null || !sourceId.equals(VideoInformation.getVideoId())) return "Queue selection changed";
                if (!switchManualInQueue(context, queue, sourceId, target)) return "Native switch could not be confirmed";
                Object[] after = queue.patch_atvItems();
                if (!onlyReplaced(before, after, current) || !target.equals(queue.patch_atvVideoId(after[current])))
                    return "Queue selection changed";
                if (lane.get() != owner) { originals.clear(); lane = new WeakReference<>(owner); }
                Pair pair = manualPair(queue, selected);
                transfer(queue, selected, after[current], pair, false);
                return "Song replaced";
            }
            return replaceUpcoming(queue, selected, target, stillSelected);
        }
    }

    static String replaceUpcoming(QueueAccess queue, Object selected, String target,
                                  BooleanSupplier stillSelected) throws Exception {
        synchronized (AutoSongVersionPatch.queueEditLock) {
            if (!reconcile(queue)) return "Native insertion pending";
            Executor executor = queue.patch_atvExecutor();
            Object owner = queue.patch_atvPrimaryLane();
            Object[] before = queue.patch_atvItems();
            int current = queue.patch_atvCurrentIndex();
            int position = ManualQueue.index(before, selected);
            String sourceId = queue.patch_atvVideoId(selected);
            if (executor == null || current < 0 || position <= current || !sameQueue(queue, owner))
                return "Queue selection changed";
            int next = current + 1;
            byte[] command = QueueCommand.encode(target, true);
            boolean sent = read(executor, () -> {
                if (!stillSelected.getAsBoolean() || !sameQueue(queue, owner) || current != queue.patch_atvCurrentIndex()
                        || !sameRows(before, queue.patch_atvItems())) return false;
                if (!sent(queue, before, selected, target, next)) return false;
                queue.patch_atvEnqueue(command);
                return true;
            });
            if (!sent) return "Queue selection changed";
            Object[] added = new Object[1];
            if (!await(() -> {
                if (!sameQueue(queue, owner) || current != queue.patch_atvCurrentIndex()) return true;
                Object[] rows = queue.patch_atvItems();
                if (!ManualQueue.inserted(before, rows, next) || !target.equals(queue.patch_atvVideoId(rows[next]))) return false;
                added[0] = rows[next];
                return true;
            }, 4000)) {
                reconcile(queue);
                return "Native insertion could not be confirmed";
            }
            if (added[0] == null) {
                reconcile(queue);
                return "Queue selection changed";
            }
            Object inserted = added[0];
            boolean committed = false;
            try {
                boolean prepared = read(executor, () -> {
                    Object[] rows = queue.patch_atvItems();
                    if (!stillSelected.getAsBoolean() || !sameQueue(queue, owner) || queue.patch_atvCurrentIndex() != current
                            || !ManualQueue.inserted(before, rows, next) || rows[next] != inserted) return false;
                    if (next != position) queue.patch_atvMove(next, position);
                    return true;
                });
                if (!prepared) return "Queue selection changed";
                int insertedAt = position;
                if (!await(() -> ManualQueue.index(queue.patch_atvItems(), inserted) == insertedAt, 1500))
                    return "Queue move was not confirmed";
                committed = read(executor, () -> {
                    Object[] rows = queue.patch_atvItems();
                    if (!stillSelected.getAsBoolean() || !sameQueue(queue, owner) || !ManualQueue.inserted(before, rows, insertedAt)
                            || rows[insertedAt] != inserted || queue.patch_atvCurrentIndex() != current)
                        return false;
                    Object[] expected = before.clone(); expected[position] = inserted;
                    removing(expected);
                    queue.patch_atvRemove(selected);
                    return true;
                });
                if (!committed) return "Queue selection changed";
                if (lane.get() != owner) {
                    originals.clear();
                    lane = new WeakReference<>(owner);
                }
                String first = lookup(selected);
                var entry = replacedEntry(queue, selected);
                if (entry == null && selected instanceof PlaylistReplacement.Row r) {
                    byte[] payload = PlaylistTagsPatch.serialize(r.patch_playlistPayload());
                    entry = PlaylistTagsProto.entry(payload);
                }
                originals.removeIf(choice -> choice.row.get() == null || choice.row.get() == selected);
                String originalId = entry != null ? entry.video() : first == null ? sourceId : first;
                originals.add(new Choice(new WeakReference<>(inserted), originalId, entry, pair(selected, entry), false));
                if (!await(() -> ManualQueue.replaced(before, queue.patch_atvItems(), position, inserted), 1500))
                    return "Queue removal could not be confirmed";
                settled();
                return "Song replaced";
            } finally {
                if (!committed) read(executor, () -> {
                    if (sameQueue(queue, owner)) {
                        Object[] rows = queue.patch_atvItems();
                        int at = ManualQueue.index(rows, inserted);
                        if (at >= 0 && at != queue.patch_atvCurrentIndex()
                                && ManualQueue.index(rows, selected) >= 0) {
                            removing(before);
                            queue.patch_atvRemove(inserted);
                            if (sameRows(before, queue.patch_atvItems())) settled();
                        }
                    }
                    return null;
                });
            }
        }
    }

    private static boolean sameQueue(QueueAccess queue, Object owner) {
        return capturedQueue() == queue && queue.patch_atvLocal() && queue.patch_atvPrimaryLane() == owner;
    }

    private static boolean sameRows(Object[] left, Object[] right) {
        if (left == null || right == null || left.length != right.length) return false;
        for (int i = 0; i < left.length; i++) if (left[i] != right[i]) return false;
        return true;
    }
}
