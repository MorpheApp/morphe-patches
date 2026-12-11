package app.morphe.extension.music.patches;

import android.content.Context;
import android.content.ContextWrapper;
import android.media.QueueTestAudioManager;
import app.morphe.extension.music.patches.jam.QueueCommand;
import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Utils;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.junit.*;
import static org.junit.Assert.*;

/** Exercises queue identity, player selection and callback order, not display metadata. */
public final class ReplacementPlaybackRegressionTest {
    private static final String A = "UTOZWO1rGzE", B = "bXJl5HbHfI0", C = "yfgu1ZJEDR4";
    private Context oldContext;
    private boolean oldManual, oldAuto;
    private String oldVideo;
    private final Queue queue = new Queue();

    static Field field(Class<?> type, String name) throws Exception {
        Field f = type.getDeclaredField(name); f.setAccessible(true); return f;
    }
    static Object call(Class<?> type, String name, Class<?>[] types, Object... args) throws Exception {
        var m = type.getDeclaredMethod(name, types); m.setAccessible(true); return m.invoke(null, args);
    }
    static byte[] text(int field, String value) {
        return NativePlaylistReplacement.appendBytes(new byte[0], field, value.getBytes(StandardCharsets.UTF_8));
    }
    record Row(String id, String occurrence, boolean wrapped) implements PlaylistReplacement.Row {
        Row(String id, String occurrence) { this(id, occurrence, false); }
        @Override public Object patch_playlistPayload() {
            byte[] watch = NativePlaylistReplacement.appendBytes(text(1, id), 2, "PLtest".getBytes(StandardCharsets.UTF_8));
            watch = NativePlaylistReplacement.appendBytes(watch, 13, occurrence.getBytes(StandardCharsets.UTF_8));
            watch = NativePlaylistReplacement.appendBytes(watch, 136656028,
                    NativePlaylistReplacement.appendBytes(new byte[0], 136657325, new byte[]{16, 2}));
            byte[] command = NativePlaylistReplacement.appendBytes(new byte[0], 48687757, watch);
            byte[] data = NativePlaylistReplacement.appendBytes(text(10, id), 7, command);
            if (wrapped) data = NativePlaylistReplacement.appendBytes(new byte[0], 1,
                    NativePlaylistReplacement.appendBytes(new byte[0], 51779701, data));
            try { return app.morphe.extension.shared.innertube.Menu.MenuRenderer.parseFrom(data); }
            catch (Exception e) { throw new AssertionError(e); }
        }
    }
    static final class Queue implements EnableAudioVideoSwitchPatch.QueueAccess {
        final List<Object> rows = new ArrayList<>(List.of(new Row(A, "tap"), new Row(C, "next")));
        int index, enqueues, switches;
        boolean confirmPlayer = true;
        boolean advanceDuringEnqueue, deferRemoval;
        Object removalPending;
        String playing = C;
        public void patch_atvEnqueue(byte[] bytes) {
            enqueues++;
            rows.add(index + 1, new Row(QueueCommand.decode(bytes)[0], "insert" + enqueues));
            if (advanceDuringEnqueue) { index += 2; playing = patch_atvVideoId(rows.get(index));
                try { field(VideoInformation.class, "videoId").set(null, playing); }
                catch (Exception e) { throw new AssertionError(e); }
            }
        }
        void next() {
            switches++; index++;
            if (!confirmPlayer) return;
            playing = patch_atvVideoId(rows.get(index));
            try { field(VideoInformation.class, "videoId").set(null, playing); }
            catch (Exception e) { throw new AssertionError(e); }
        }
        public Executor patch_atvExecutor() { return Runnable::run; }
        public int patch_atvCurrentIndex() { return index; }
        public Object[] patch_atvItems() { return rows.toArray(); }
        public String patch_atvVideoId(Object row) { return ((Row)row).id(); }
        public void patch_atvRemove(Object row) {
            if (deferRemoval) { removalPending = row; return; }
            int at = ManualQueue.index(rows.toArray(), row); rows.remove(at); if (at < index) index--;
        }
        public void patch_atvMove(int from, int to) { rows.add(to, rows.remove(from)); }
        public Object patch_atvPrimaryLane() { return this; }
        public void patch_atvAddListener(Object lane, Object listener) {}
        public boolean patch_atvLocal() { return true; }
    }

    @Before public void setup() throws Exception {
        LyricsTestEnv.bootstrap();
        oldManual = Settings.MANUAL_MUSIC_REPLACEMENT.get(); oldAuto = Settings.AUTO_SONG_VERSION.get();
        Settings.MANUAL_MUSIC_REPLACEMENT.save(true); Settings.AUTO_SONG_VERSION.save(false);
        oldContext = Utils.getContext(); oldVideo = VideoInformation.getVideoId();
        var audio = new QueueTestAudioManager(queue::next);
        field(Utils.class, "context").set(null, new ContextWrapper(oldContext) {
            @Override public java.io.File getDatabasePath(String name) { return new java.io.File(oldContext.getFilesDir(), "empty-databases/" + name); }
            @Override public android.content.SharedPreferences getSharedPreferences(String name, int mode) { return oldContext.getSharedPreferences(name, mode); }
            @Override public Object getSystemService(String name) { return Context.AUDIO_SERVICE.equals(name) ? audio : null; }
        });
        field(VideoInformation.class, "videoId").set(null, C);
        EnableAudioVideoSwitchPatch.capture(queue);
        field(PlaylistReplacement.class, "session").set(null, null);
    }
    @After public void teardown() throws Exception {
        field(PlaylistReplacement.class, "session").set(null, null);
        ManualSongReplacement.settled();
        field(Utils.class, "context").set(null, oldContext);
        field(VideoInformation.class, "videoId").set(null, oldVideo);
        PlaylistReplacement.mappings.clear();
        Settings.MANUAL_MUSIC_REPLACEMENT.save(oldManual); Settings.AUTO_SONG_VERSION.save(oldAuto);
        ((Map<?,?>)field(AutoSongVersionPatch.class, "songVersions").get(null)).clear();
    }
    @SuppressWarnings("unchecked")
    private Object tapWithMapping() throws Exception {
        // Install a validated persisted choice without a network request in this queue test.
        PlaylistReplacement.mappings.isEmpty();
        var cache = (GlobalSongMappings)field(PlaylistMappings.class, "cache").get(PlaylistReplacement.mappings);
        cache.put(A, B);
        var choices = (Map<String, PlaylistMappings.Selection>)field(PlaylistMappings.class, "decoded").get(PlaylistReplacement.mappings);
        choices.put(A, new PlaylistMappings.Selection(B, new PlaylistDisplay.Track("B", "artist", "cover", 120), new byte[0]));
        PlaylistReplacement.begin("PLtest", "tap", A);
        return field(PlaylistReplacement.class, "session").get(null);
    }
    private static void scan(Object session) throws Exception {
        call(PlaylistReplacement.class, "scan", new Class<?>[]{session.getClass()}, session);
    }

    private record Command(byte[] watch) implements PlaylistTrackTapPatch.Command {
        public Object patch_getWatchEndpoint() { return watch; }
        public byte[] patch_serializeWatchEndpoint(Object endpoint) { return (byte[])endpoint; }
        public Object patch_createSingleTrackCommand(Object endpoint) { throw new AssertionError(); }
        public Object patch_createReplacementTrackCommand(byte[] endpoint) { throw new AssertionError(); }
        public Object patch_createQueueAddCommand(byte[] endpoint) { throw new AssertionError(); }
    }

    @Test public void resolverToNativeSwitchHandlesPlainAndWrappedRows() throws Exception {
        var oldAction = Settings.PLAYLIST_TRACK_TAP_ACTION.get();
        Settings.PLAYLIST_TRACK_TAP_ACTION.save(PlaylistTrackTapPatch.TapAction.DEFAULT);
        try {
            for (boolean wrapped : new boolean[]{false, true}) {
                for (String params : new String[]{"", "OAHyAQIIAQ%3D%3D"}) {
                    queue.rows.clear(); queue.rows.add(new Row(A, "tap", wrapped));
                    queue.rows.add(new Row(C, "next", wrapped)); queue.index = 0;
                    tapWithMapping(); field(PlaylistReplacement.class, "session").set(null, null);
                    var command = new Command(PlaylistShelfBatchTest.concat(text(1, A), text(2, "PLtest"),
                            text(5, params), text(13, "tap")));
                    assertSame(command, PlaylistTrackTapPatch.overrideCommand(command));
                    Object selected = field(PlaylistReplacement.class, "session").get(null);
                    assertNotNull(selected);
                    field(VideoInformation.class, "videoId").set(null, A);
                    int switches = queue.switches;
                    scan(selected);
                    assertEquals(B, queue.playing);
                    assertEquals(B, queue.patch_atvVideoId(queue.rows.get(0)));
                    assertEquals(switches + 1, queue.switches);
                }
            }
        } finally { Settings.PLAYLIST_TRACK_TAP_ACTION.save(oldAction); }
    }

    @Test public void queueTapUsesExactOccurrenceAndThenSwitchesActualPlayer() throws Exception {
        tapWithMapping();
        field(PlaylistReplacement.class, "session").set(null, null);
        assertFalse(PlaylistReplacement.beginQueueTap("PLother", "tap", A));
        assertFalse(PlaylistReplacement.beginQueueTap("PLtest", "missing", A));
        assertFalse(PlaylistReplacement.beginQueueTap("PLtest", "tap", B));
        assertNull(field(PlaylistReplacement.class, "session").get(null));
        queue.rows.add(new Row(A, "different")); // Duplicate video IDs are valid, occurrences differ.
        assertTrue(PlaylistReplacement.beginQueueTap("PLtest", "tap", A));
        Object session = field(PlaylistReplacement.class, "session").get(null);
        field(VideoInformation.class, "videoId").set(null, A);
        scan(session);
        assertEquals(B, queue.playing);
        assertEquals(B, queue.patch_atvVideoId(queue.rows.get(0)));
        assertEquals(A, queue.patch_atvVideoId(queue.rows.get(2)));
        assertEquals(1, queue.switches);
    }

    @Test public void ambiguousQueueOccurrenceDoesNotArmReplacement() throws Exception {
        tapWithMapping();
        field(PlaylistReplacement.class, "session").set(null, null);
        queue.rows.add(new Row(A, "tap"));
        assertFalse(PlaylistReplacement.beginQueueTap("PLtest", "tap", A));
        assertNull(field(PlaylistReplacement.class, "session").get(null));
    }

    @Test public void lateInsertionBlocksRetryUntilExactReceiptAndRemovesOnlyAddedIdentity() throws Exception {
        tapWithMapping();
        Object source = queue.rows.get(0);
        Object[] before = queue.patch_atvItems();
        assertTrue(ManualSongReplacement.sent(queue, before, source, B, 1));
        for (int i = 0; i < 5; i++) {
            assertFalse(ManualSongReplacement.reconcile(queue));
            assertFalse(ManualSongReplacement.sent(queue, before, source, B, 1));
        }
        assertEquals(0, queue.enqueues);
        Object late = new Row(B, "late");
        queue.rows.add(1, late);
        // User advanced past insertion before the worker got its native event.
        queue.index = 2;
        assertTrue(ManualSongReplacement.reconcile(queue));
        assertArrayEquals(before, queue.patch_atvItems());
        assertEquals(1, queue.index);
        assertTrue(ManualSongReplacement.sent(queue, before, source, B, 1));
    }

    @Test public void nativeRemovalReceiptMustArriveBeforeRetryIsUnblocked() throws Exception {
        tapWithMapping(); Object[] before = queue.patch_atvItems();
        assertTrue(ManualSongReplacement.sent(queue, before, before[0], B, 1));
        Object late = new Row(B, "late"); queue.rows.add(1, late);
        queue.deferRemoval = true;
        assertFalse(ManualSongReplacement.reconcile(queue));
        assertSame(late, queue.removalPending);
        assertFalse(ManualSongReplacement.reconcile(queue));
        assertFalse(ManualSongReplacement.sent(queue, before, before[0], B, 1));
        queue.deferRemoval = false; queue.patch_atvRemove(queue.removalPending);
        assertTrue(ManualSongReplacement.reconcile(queue));
        assertArrayEquals(before, queue.patch_atvItems());
        assertEquals(0, queue.enqueues);
    }

    @Test public void selectedLateBCompletesOneReplacementWithoutDeletingPlayingItem() throws Exception {
        tapWithMapping();
        Object source = queue.rows.get(0);
        assertTrue(ManualSongReplacement.sent(queue, queue.patch_atvItems(), source, B, 1));
        Object late = new Row(B, "late"); queue.rows.add(1, late); queue.index = 1;
        field(VideoInformation.class, "videoId").set(null, B);
        assertTrue(ManualSongReplacement.reconcile(queue));
        assertEquals(2, queue.rows.size()); assertSame(late, queue.rows.get(0));
        assertEquals(0, queue.index);
        assertEquals("tap", ManualSongReplacement.replacedEntry(queue, late).occurrence());
    }

    @Test public void lateInsertionAtDifferentNativePositionIsMatchedByFullIdentity() throws Exception {
        tapWithMapping();
        Object[] before = queue.patch_atvItems();
        assertTrue(ManualSongReplacement.sent(queue, before, before[0], B, 1));
        queue.rows.add(new Row(B, "late-after-next"));
        assertTrue(ManualSongReplacement.reconcile(queue));
        assertArrayEquals(before, queue.patch_atvItems());
    }

    @Test public void selectedDistantInsertionDefersRollbackUntilNativeSelectionLeavesIt() throws Exception {
        tapWithMapping();
        queue.rows.add(new Row(A, "far")); Object[] before = queue.patch_atvItems();
        assertTrue(ManualSongReplacement.sent(queue, before, before[2], B, 1));
        Object late = new Row(B, "late"); queue.rows.add(1, late); queue.index = 1;
        assertFalse(ManualSongReplacement.reconcile(queue));
        assertSame(late, queue.rows.get(queue.index));
        assertFalse(ManualSongReplacement.sent(queue, before, before[2], B, 1));
        queue.index = 2;
        assertTrue(ManualSongReplacement.reconcile(queue));
        assertArrayEquals(before, queue.patch_atvItems());
    }

    @Test public void rapidNextRollsBackOnlyInsertedItemAndRetriesCurrentOccurrence() throws Exception {
        Object session = tapWithMapping();
        queue.rows.clear(); queue.rows.add(new Row(C, "first")); queue.rows.add(new Row(A, "tap"));
        queue.advanceDuringEnqueue = true;
        scan(session);
        assertEquals(2, queue.rows.size());
        assertEquals(C, queue.patch_atvVideoId(queue.rows.get(0)));
        assertEquals(A, queue.patch_atvVideoId(queue.rows.get(1)));
        assertEquals(1, queue.index);
        assertTrue(((Map<?,?>)field(session.getClass(), "attempted").get(session)).isEmpty());
        queue.advanceDuringEnqueue = false;
        scan(session); // existing native event, no timer/retry loop
        assertEquals(B, queue.playing);
        assertEquals(2, queue.rows.size());
        assertEquals(C, queue.patch_atvVideoId(queue.rows.get(0)));
        assertEquals(B, queue.patch_atvVideoId(queue.rows.get(1)));
    }

    @SuppressWarnings("unchecked")
    @Test public void manualPairPreservesOccurrenceAcrossRepeatedNativeSwitches() throws Exception {
        tapWithMapping();
        var choices = (Map<String, PlaylistMappings.Selection>)field(PlaylistMappings.class, "decoded").get(PlaylistReplacement.mappings);
        byte[] renderer = NativePlaylistReplacement.appendBytes(text(10, B), 7,
                NativePlaylistReplacement.appendBytes(new byte[0], 48687757,
                        NativePlaylistReplacement.appendBytes(text(1, B), 136656028,
                                NativePlaylistReplacement.appendBytes(new byte[0], 136657325, new byte[]{16, 1}))));
        choices.put(A, new PlaylistMappings.Selection(B, new PlaylistDisplay.Track("B", "artist", "cover", 120), renderer));
        Object row = queue.rows.get(0);
        var pair = ManualSongReplacement.manualPair(queue, row);
        assertNotNull(pair); assertEquals(A, pair.video()); assertEquals(B, pair.audio());
        var entry = PlaylistTagsProto.entry(PlaylistTagsPatch.serialize(((PlaylistReplacement.Row)row).patch_playlistPayload()));
        for (int i = 0; i < 6; i++) {
            String from = queue.patch_atvVideoId(row), to = from.equals(A) ? B : A;
            field(VideoInformation.class, "videoId").set(null, from);
            assertTrue(EnableAudioVideoSwitchPatch.switchManualInQueue(Utils.getContext(), queue, from, to));
            Object next = queue.rows.get(0);
            ManualSongReplacement.transfer(queue, row, next, pair, to.equals(A));
            assertEquals(to, queue.playing);
            assertEquals(entry, ManualSongReplacement.replacedEntry(queue, next));
            assertEquals(pair, ManualSongReplacement.manualPair(queue, next));
            assertEquals(to.equals(A), ManualSongReplacement.explicitVideo(queue, next));
            assertEquals(B, PlaylistReplacement.mappings.get(A));
            assertEquals(2, queue.rows.size()); row = next;
        }
        choices.put(A, new PlaylistMappings.Selection(B, new PlaylistDisplay.Track("B", "artist", "cover", 120),
                NativePlaylistReplacement.appendBytes(text(10, B), 7,
                        NativePlaylistReplacement.appendBytes(new byte[0], 48687757,
                            NativePlaylistReplacement.appendBytes(text(1, B), 136656028,
                                NativePlaylistReplacement.appendBytes(new byte[0], 136657325, new byte[]{16, 2}))))));
        // An unrelated fresh row with video target type must never be treated as an A/V pair.
        assertNull(ManualSongReplacement.manualPair(queue, new Row(A, "other")));
    }

    @Test public void earlyQueueThenPlayerConfirmationPreservesTapAndSwitchesExactlyOnce() throws Exception {
        Object session = tapWithMapping();
        scan(session); // queue=A, player still=C, exactly the reported callback order
        assertEquals(0, queue.enqueues);
        assertTrue(field(session.getClass(), "switchTapped").getBoolean(session));
        assertTrue(((Map<?,?>)field(session.getClass(), "attempted").get(session)).isEmpty());
        queue.playing = A; field(VideoInformation.class, "videoId").set(null, A);
        var running = (java.util.concurrent.atomic.AtomicBoolean)field(PlaylistReplacement.class, "running").get(null);
        var changed = (java.util.concurrent.atomic.AtomicBoolean)field(PlaylistReplacement.class, "changed").get(null);
        running.set(true); changed.set(false);
        try {
            call(AutoSongVersionPatch.class, "autoSwitchToSongVersion", new Class<?>[]{String.class}, A);
            assertTrue("Existing player callback wakes manual replacement even with Auto off", changed.get());
        } finally { running.set(false); changed.set(false); }
        scan(session); // same scan scheduled by that existing callback
        assertEquals(B, queue.playing);
        assertEquals(B, queue.patch_atvVideoId(queue.rows.get(0)));
        assertEquals(0, queue.index); assertEquals(2, queue.rows.size());
        assertEquals(1, queue.switches);
        assertFalse(field(session.getClass(), "switchTapped").getBoolean(session));
        scan(session);
        assertEquals(1, queue.enqueues);
    }

    @Test public void nativeQueueSelectionAloneDoesNotConsumeTapBeforePlayerConfirmation() throws Exception {
        Object session = tapWithMapping();
        queue.playing = A; field(VideoInformation.class, "videoId").set(null, A);
        queue.confirmPlayer = false;
        scan(session); // native selection reaches B; player callback is still A
        assertEquals(B, queue.patch_atvVideoId(queue.rows.get(queue.index)));
        assertEquals(A, VideoInformation.getVideoId());
        assertTrue(field(session.getClass(), "switchTapped").getBoolean(session));
        scan(session);
        assertEquals(1, queue.enqueues); // do not enqueue B again while waiting for its callback
        queue.playing = B; field(VideoInformation.class, "videoId").set(null, B);
        scan(session);
        assertFalse(field(session.getClass(), "switchTapped").getBoolean(session));
        assertEquals(1, queue.switches);
    }

    @Test public void failedPreconditionCanRetryOnNextNativeEvent() throws Exception {
        Object session = tapWithMapping();
        queue.playing = A; field(VideoInformation.class, "videoId").set(null, A);
        Context context = Utils.getContext();
        try {
            field(Utils.class, "context").set(null, null);
            scan(session);
            assertEquals(0, queue.enqueues);
            assertTrue(field(session.getClass(), "switchTapped").getBoolean(session));
            assertTrue(((Map<?,?>)field(session.getClass(), "attempted").get(session)).isEmpty());
        } finally { field(Utils.class, "context").set(null, context); }
        scan(session);
        assertEquals(B, queue.playing); assertEquals(1, queue.switches);
    }

    @Test public void nativeReaderDoesNotBlockBehindWorkerWaitingForPlayer() throws Exception {
        var executor = Executors.newSingleThreadExecutor();
        try {
            synchronized (AutoSongVersionPatch.queueEditLock) {
                Future<Boolean> result = executor.submit(() -> PlaylistReplacement.mapped(queue, 0));
                assertFalse("An unrelated row must not block the native/player callback", result.get(1, TimeUnit.SECONDS));
            }
        } finally { executor.shutdownNow(); }
    }

    @SuppressWarnings("unchecked")
    @Test public void autoVersionWithoutMappingChangesBothPlayerAndNativeSelectedRow() throws Exception {
        ((Map<String,String>)field(AutoSongVersionPatch.class, "songVersions").get(null)).put(A, B);
        queue.playing = A; field(VideoInformation.class, "videoId").set(null, A);
        assertFalse(ManualSongReplacement.protectedAt(queue, 0));
        assertEquals(true, call(AutoSongVersionPatch.class, "switchCurrentToSong",
                new Class<?>[]{EnableAudioVideoSwitchPatch.QueueAccess.class, String.class}, queue, A));
        assertEquals(B, queue.playing);
        assertEquals(B, VideoInformation.getVideoId());
        assertEquals(B, queue.patch_atvVideoId(queue.rows.get(queue.index)));
        assertEquals(0, queue.index); assertEquals(2, queue.rows.size());
    }

    @Test public void metadataLookupMustNotDisableAutoVersionForUnmappedTracks() throws Exception {
        Class<?> request = Arrays.stream(ReplacementPreview.class.getDeclaredClasses())
                .filter(c -> c.getSimpleName().equals("Request")).findFirst().orElseThrow();
        var ctor = request.getDeclaredConstructors()[0]; ctor.setAccessible(true);
        var pending = field(ReplacementPreview.class, "pending");
        Object previous = pending.get(null);
        try {
            pending.set(null, ctor.newInstance(PlaylistReplacement.editRevision.get(), new java.lang.ref.WeakReference<>(null)));
            assertTrue(ReplacementPreview.verifying());
            assertFalse(PlaylistReplacement.mapped(queue, 0));
            autoVersionWithoutMappingChangesBothPlayerAndNativeSelectedRow();
            autoUpcomingNativeReplacementIsWhatNextActuallyPlays();
        } finally { pending.set(null, previous); }
    }

    @Test public void autoUpcomingNativeReplacementIsWhatNextActuallyPlays() throws Exception {
        queue.index = 0; queue.playing = C;
        field(VideoInformation.class, "videoId").set(null, C);
        queue.rows.set(0, new Row(C, "current")); queue.rows.set(1, new Row(A, "next"));
        Object current = queue.rows.get(0);
        assertEquals(true, call(AutoSongVersionPatch.class, "replaceTrack",
                new Class<?>[]{EnableAudioVideoSwitchPatch.QueueAccess.class, Executor.class,
                        String.class, int.class, int.class, String.class, String.class},
                queue, queue.patch_atvExecutor(), C, 0, 1, A, B));
        assertSame(current, queue.rows.get(0)); assertEquals(C, queue.playing);
        assertEquals(B, queue.patch_atvVideoId(queue.rows.get(1)));
        queue.next();
        assertEquals(B, queue.playing); assertEquals(B, VideoInformation.getVideoId());
    }
}
