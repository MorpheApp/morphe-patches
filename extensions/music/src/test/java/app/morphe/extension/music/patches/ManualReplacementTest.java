package app.morphe.extension.music.patches;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import org.junit.Test;
import static org.junit.Assert.*;
import app.morphe.extension.music.patches.jam.QueueCommand;

public final class ManualReplacementTest {
    private static final String A = "UTOZWO1rGzE", B = "bXJl5HbHfI0", C = "yfgu1ZJEDR4";

    private static final class Queue implements EnableAudioVideoSwitchPatch.QueueAccess {
        final ArrayList<Object> rows = new ArrayList<>(List.of(C, new String(A), new String(A)));
        int enqueues;
        public void patch_atvEnqueue(byte[] command) { enqueues++; rows.add(1, new String(QueueCommand.decode(command)[0])); }
        public Executor patch_atvExecutor() { return Runnable::run; }
        public int patch_atvCurrentIndex() { return 0; }
        public Object[] patch_atvItems() { return rows.toArray(); }
        public String patch_atvVideoId(Object item) { return (String)item; }
        public void patch_atvRemove(Object row) { rows.remove(ManualQueue.index(rows.toArray(), row)); }
        public void patch_atvMove(int from, int to) { rows.add(to, rows.remove(from)); }
        public Object patch_atvPrimaryLane() { return this; }
        public void patch_atvAddListener(Object lane, Object listener) {}
        public boolean patch_atvLocal() { return true; }
        String replace(Object row, String id) throws Exception {
            return ManualSongReplacement.replaceVerified(null, this, this, row, (String) row, id, () -> true);
        }
    }

    @Test public void currentRowCannotSkipWhenPlayerAlreadyReceivedTarget() throws Exception {
        Queue queue = new Queue();
        EnableAudioVideoSwitchPatch.capture(queue);
        var id = app.morphe.extension.music.shared.VideoInformation.class.getDeclaredField("videoId");
        id.setAccessible(true);
        Object old = id.get(null);
        try {
            id.set(null, B);
            assertEquals("Queue selection changed", queue.replace(queue.rows.get(0), B));
            assertEquals(0, queue.enqueues);
            assertEquals(List.of(C, A, A), queue.rows);
        } finally {
            id.set(null, old);
        }
    }

    @Test public void existingTargetAndDuplicateSourcesKeepTheirOwnSlots() throws Exception {
        Queue queue = new Queue();
        queue.rows.add(new String(B));
        EnableAudioVideoSwitchPatch.capture(queue);
        Object originalTarget = queue.rows.get(3), untouchedSource = queue.rows.get(1);
        assertEquals("Song replaced", queue.replace(queue.rows.get(2), B));
        assertEquals(List.of(C, A, B, B), queue.rows);
        assertSame(untouchedSource, queue.rows.get(1));
        assertSame(originalTarget, queue.rows.get(3));
        assertEquals(A, ManualSongReplacement.original(queue, queue.rows.get(2)));
        assertNull(ManualSongReplacement.original(queue, originalTarget));
    }

    @Test public void staleMappingCannotCommit() throws Exception {
        Queue queue = new Queue();
        EnableAudioVideoSwitchPatch.capture(queue);
        Object source = queue.rows.get(2);
        int[] checks = {0};
        assertEquals("Queue selection changed", ManualSongReplacement.replaceVerified(
                null, queue, queue, source, A, B, () -> ++checks[0] < 3));
        assertEquals(List.of(C, A, A), queue.rows);
        assertSame(source, queue.rows.get(2));
    }

    @Test public void duplicateChangeRestoreAndStaleWork() throws Exception {
        Queue queue = new Queue();
        EnableAudioVideoSwitchPatch.capture(queue);
        Object first = queue.rows.get(1), second = queue.rows.get(2);
        assertEquals("Song replaced", queue.replace(second, B));
        assertSame(first, queue.rows.get(1));
        assertEquals(List.of(C,A,B), queue.rows);
        assertNull(ManualSongReplacement.original(queue, first));
        assertEquals(A, ManualSongReplacement.original(queue, queue.rows.get(2)));
        assertEquals("Queue selection changed", queue.replace(second, C));
        assertEquals("Song replaced", queue.replace(queue.rows.get(2), C));
        String original = ManualSongReplacement.original(queue, queue.rows.get(2));
        assertEquals(A, original);
        assertEquals("Song replaced", queue.replace(queue.rows.get(2), original));
        assertEquals(List.of(C,A,A), queue.rows);
        assertSame(first, queue.rows.get(1));
    }
}
