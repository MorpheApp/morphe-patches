package app.morphe.extension.music.patches;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.settings.Settings;
import com.google.protobuf.MessageLite;
import java.lang.reflect.Proxy;
import java.util.*;
import org.junit.*;
import static org.junit.Assert.*;
import static app.morphe.extension.music.patches.PlaylistShelfBatchTest.*;

public final class QueueOriginTest {
    static final String A="UTOZWO1rGzE", B="bXJl5HbHfI0", C="yfgu1ZJEDR4";
    boolean enabled;
    Object oldQueue;
    static byte[] track(String id, String playlist, String occurrence, int type) {
        byte[] watch=concat(t(1,id), f(136656028,f(136657325,new byte[]{16,(byte)type})));
        if (!playlist.isEmpty()) watch=concat(watch,t(2,playlist),t(13,occurrence));
        return concat(t(10,id),f(7,f(48687757,watch)),f(1,f(1,t(1,"Title "+id))),
                f(19,f(66439850,f(1,f(66441155,f(1,f(1,t(1,"Action"))))))));
    }
    static Object nativePayload(byte[] bytes) {
        Object[] cache={null};
        return Proxy.newProxyInstance(QueueOriginTest.class.getClassLoader(),
                new Class<?>[]{MessageLite.class,QueueOrigin.Payload.class},(p,m,a)-> switch(m.getName()) {
                    case "toByteArray" -> bytes;
                    case "patch_queueOriginState" -> {
                        if(a!=null && a.length==1) { cache[0]=a[0]; yield null; }
                        yield cache[0];
                    }
                    case "patch_parseQueuePayload" -> nativePayload((byte[])a[0]);
                    default -> throw new UnsupportedOperationException(m.getName());
                });
    }
    static byte[] bytes(Object payload) { return ((MessageLite)payload).toByteArray(); }
    static Object prepared(byte[] payload) { return QueueOrigin.prepare(nativePayload(payload)); }
    static byte[] wrap(byte[] row) { return f(1,f(51779701,row)); }
    @SuppressWarnings("unchecked") void mapping(String source, String target) throws Exception {
        var mappings=PlaylistReplacement.mappings; mappings.isEmpty();
        ((GlobalSongMappings)field(PlaylistMappings.class,"cache").get(mappings)).put(source,target);
        ((Map<String,PlaylistMappings.Selection>)field(PlaylistMappings.class,"decoded").get(mappings)).put(source,
                new PlaylistMappings.Selection(target,new PlaylistDisplay.Track("Title "+target,"Artist","https://cover",120),
                        track(target,"","",1)));
        mappings.version++;
    }
    @Before public void setup() throws Exception {
        LyricsTestEnv.bootstrap();
        oldQueue=field(EnableAudioVideoSwitchPatch.class,"queue").get(null);
        field(EnableAudioVideoSwitchPatch.class,"queue").set(null,new java.lang.ref.WeakReference<>(null));
        enabled=Settings.MANUAL_MUSIC_REPLACEMENT.get();
        Settings.MANUAL_MUSIC_REPLACEMENT.save(true);PlaylistReplacement.mappings.clear();ManualSongReplacement.settled();
        field(PlaylistReplacement.class,"session").set(null,null);
    }
    @After public void cleanup() throws Exception {
        field(EnableAudioVideoSwitchPatch.class,"queue").set(null,oldQueue);
        ManualSongReplacement.settled();PlaylistReplacement.mappings.clear();Settings.MANUAL_MUSIC_REPLACEMENT.save(enabled);
    }
    @Test public void disabledKnownUnmarkedPayloadDoesNotSerialize() {
        Settings.MANUAL_MUSIC_REPLACEMENT.save(false);
        Object payload = Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{MessageLite.class, QueueOrigin.Payload.class}, (p, m, a) -> {
                    if (m.getName().equals("patch_queueOriginState") && (a == null || a.length == 0))
                        return Boolean.FALSE;
                    throw new AssertionError("Disabled hook accessed " + m.getName());
                });
        assertSame(payload, QueueOrigin.prepare(payload));
    }
    @Test public void nativePayloadCommandIsBWhileSourceOccurrenceRemainsA() throws Exception {
        mapping(A,B);
        for(boolean wrapped:new boolean[]{false,true}) {
            byte[] original=track(A,"PLtest","exact-occurrence",2);
            if(wrapped) original=wrap(original);
            Object result=prepared(original);
            var row=QueueOrigin.renderer(bytes(result));
            assertEquals(B,row.stringField(10));
            var command=row.messagePath(7,48687757);
            assertEquals(B,command.stringField(1));assertTrue(command.stringField(2).isEmpty());
            assertTrue(command.stringField(13).isEmpty()); // never B + A playlist/occurrence
            var source=QueueOrigin.source(bytes(result));
            assertArrayEquals(original,source.original());
            assertEquals(new PlaylistTagsProto.Entry("PLtest","exact-occurrence",A),source.entry());
            assertSame(result,QueueOrigin.prepare(result)); // native cache hit: no parse/reinsert
        }
    }
    @Test public void processDeathRoundTripPreservesNativeEditedOrderAndAllOccurrences() throws Exception {
        mapping(A,B);mapping(C,B);
        byte[][] nativeOrder={track(A,"PLtest","second-A",2),track(C,"PLother","one-C",3),track(A,"PLtest","first-A",2)};
        // Models the native ordered persistence list after a user move/shuffle, not a sorted mapping list.
        List<byte[]> saved=new ArrayList<>();for(byte[] row:nativeOrder)saved.add(bytes(prepared(row)));
        ((List<?>)field(ManualSongReplacement.class,"originals").get(null)).clear();
        field(ManualSongReplacement.class,"lane").set(null,new java.lang.ref.WeakReference<>(null));
        for(int i=0;i<saved.size();i++) {
            Object decoded=nativePayload(saved.get(i));Object restored=QueueOrigin.prepare(decoded);
            assertSame(decoded,restored);assertEquals(B,QueueOrigin.renderer(bytes(restored)).stringField(10));
            assertArrayEquals(nativeOrder[i],QueueOrigin.source(bytes(restored)).original());
        }
        assertEquals("second-A",QueueOrigin.source(saved.get(0)).entry().occurrence());
        assertEquals(C,QueueOrigin.source(saved.get(1)).entry().video());
        assertEquals("first-A",QueueOrigin.source(saved.get(2)).entry().occurrence());
        var queue=new ReplacementPlaybackRegressionTest.Queue();
        for(int i=0;i<saved.size();i++) {
            final byte[] stored=saved.get(i);
            final Object nativeItemPayload=nativePayload(stored);
            PlaylistReplacement.Row restored=()->nativeItemPayload;
            assertEquals(QueueOrigin.source(stored).entry(),ManualSongReplacement.replacedEntry(queue,restored));
            assertSame(QueueOrigin.source(restored),QueueOrigin.source(restored));
            var pair=ManualSongReplacement.manualPair(queue,restored);
            assertNotNull(pair);assertEquals(QueueOrigin.source(stored).entry().video(),pair.video());
            assertEquals(B,pair.audio());
        }
    }
    @Test public void editsRestoreToggleAndIndependentMappingsUseImmutableOriginal() throws Exception {
        mapping(A,B);mapping(B,C);
        byte[] original=track(A,"PLtest","a",2);
        Object b=prepared(original);assertEquals(B,QueueOrigin.renderer(bytes(b)).stringField(10));
        mapping(A,C);
        Object c=QueueOrigin.prepare(b);assertEquals(C,QueueOrigin.renderer(bytes(c)).stringField(10));
        assertArrayEquals(original,QueueOrigin.source(bytes(c)).original());
        Settings.MANUAL_MUSIC_REPLACEMENT.save(false);
        assertArrayEquals(original,bytes(QueueOrigin.prepare(c)));
        Settings.MANUAL_MUSIC_REPLACEMENT.save(true);
        PlaylistReplacement.mappings.remove(new PlaylistTagsProto.Entry("PLtest","a",A));
        assertArrayEquals(original,bytes(QueueOrigin.prepare(c)));
    }
    @Test public void explicitVideoAndEnqueuedPairAreNotForcedBackOrChained() throws Exception {
        mapping(A,B);mapping(B,C);
        byte[] original=track(A,"PLtest","a",2);
        byte[] video=QueueOrigin.mark(original,original,B,true);
        Object nativeVideo=nativePayload(video);assertSame(nativeVideo,QueueOrigin.prepare(nativeVideo));
        assertTrue(QueueOrigin.source(video).video());
        mapping(A,C);
        var editedVideo=QueueOrigin.prepare(nativeVideo);
        assertEquals(A,QueueOrigin.renderer(bytes(editedVideo)).stringField(10));
        assertEquals(C,QueueOrigin.source(bytes(editedVideo)).target());
        assertTrue(QueueOrigin.source(bytes(editedVideo)).video());
        var queue=new ReplacementPlaybackRegressionTest.Queue();
        assertTrue(ManualSongReplacement.sent(queue,queue.patch_atvItems(),queue.rows.get(0),B,1));
        Object requested=nativePayload(track(B,"PLtest","independent-b",2));
        assertSame(requested,QueueOrigin.prepare(requested));
    }
    @Test public void remoteNativeQueuesKeepTheirOriginalPayload() throws Exception {
        mapping(A,B);
        var remote=(EnableAudioVideoSwitchPatch.QueueAccess)Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{EnableAudioVideoSwitchPatch.QueueAccess.class},(p,m,a)-> {
                    if(m.getName().equals("patch_atvLocal"))return false;
                    throw new UnsupportedOperationException(m.getName());
                });
        field(EnableAudioVideoSwitchPatch.class,"queue").set(null,new java.lang.ref.WeakReference<>(remote));
        Object original=nativePayload(track(A,"PLtest","remote",2));
        assertSame(original,QueueOrigin.prepare(original));
    }
    @Test public void unmarkedTargetCannotInventAnAmbiguousSourceAfterRestart() throws Exception {
        mapping(A,B);mapping(C,B);
        assertNull(QueueOrigin.source(track(B,"","",1)));
    }
}
