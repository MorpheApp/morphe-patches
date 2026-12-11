package app.morphe.extension.music.patches;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.settings.Settings;
import com.google.protobuf.MessageLite;
import java.lang.reflect.Proxy;
import java.util.*;
import org.junit.*;
import static org.junit.Assert.*;
import static app.morphe.extension.music.patches.PlaylistShelfBatchTest.*;

public final class ReplacementQueueDisplayTest {
    static final String A = "UTOZWO1rGzE", B = "bXJl5HbHfI0", C = "yfgu1ZJEDR4";
    boolean enabled;
    int serialized, parsed;
    Object proto(byte[] bytes) {
        return Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{MessageLite.class}, (p, m, a) -> {
            if (m.getName().equals("toByteArray")) { serialized++; return bytes; }
            throw new UnsupportedOperationException(m.getName());
        });
    }
    final class Item implements ReplacementQueueDisplay.Item {
        final Object source;
        Object state;
        Item(String id, String occurrence) {
            source = proto(concat(metadata("Source"), t(10, id),
                    f(7, f(48687757, concat(t(1, id), t(2, "PLtest"), t(5, "queue"), t(13, occurrence))))));
            ReplacementQueueDisplay.prepare(this); // Native constructor prepares the whole incoming batch.
        }
        public Object patch_queueRenderer() { return source; }
        public Object patch_queueDisplayState() { return state; }
        public void patch_queueDisplayState(Object state) { this.state = state; }
        public Object patch_parseQueueRenderer(byte[] bytes) { parsed++; return proto(bytes); }
        Object display() { return ReplacementQueueDisplay.display(this, source); }
    }
    static byte[] metadata(String title) {
        return concat(f(1, f(1, t(1, title))), f(2, f(1, t(1, "Short " + title))),
                f(3, f(1, t(1, "https://cover/" + title))), f(4, f(1, t(1, "3:21"))),
                f(12, f(1, t(1, "Artist " + title))));
    }
    @SuppressWarnings("unchecked") void mapping(String source, String target) throws Exception {
        var mappings = PlaylistReplacement.mappings;
        mappings.isEmpty();
        ((GlobalSongMappings)field(PlaylistMappings.class, "cache").get(mappings)).put(source, target);
        ((Map<String,PlaylistMappings.Selection>)field(PlaylistMappings.class, "decoded").get(mappings)).put(source,
                new PlaylistMappings.Selection(target, new PlaylistDisplay.Track(target, "Artist", "https://cover", 201),
                        concat(metadata(target), t(10, target))));
        mappings.version++;
    }
    @Before public void setup() throws Exception {
        LyricsTestEnv.bootstrap(); enabled = Settings.MANUAL_MUSIC_REPLACEMENT.get();
        Settings.MANUAL_MUSIC_REPLACEMENT.save(true);
        field(PlaylistReplacement.class, "session").set(null, null);
        PlaylistReplacement.mappings.clear();
    }
    @After public void cleanup() {
        PlaylistReplacement.mappings.clear(); Settings.MANUAL_MUSIC_REPLACEMENT.save(enabled);
    }
    @Test public void disabledUntouchedItemsHaveNoDisplayStateOrSerialization() {
        Settings.MANUAL_MUSIC_REPLACEMENT.save(false);
        var item = new Item(A, "disabled");
        assertSame(item.source, item.display());
        assertNull(item.state);
        assertEquals(0, serialized);
        assertEquals(0, parsed);
    }
    @Test public void everyIncomingItemIsPreparedBeforeBindingAndScrollUsesCache() throws Exception {
        mapping(A, B);
        var first = new ArrayList<Item>();
        for (int i = 0; i < 25; i++) first.add(new Item(A, "occ" + i));
        assertEquals(25, parsed); // Includes far more than current + four upcoming rows.
        int before = serialized;
        var displays = first.stream().map(Item::display).toList();
        assertEquals(before, serialized); assertEquals(25, parsed);
        for (int i = 0; i < 25; i++) {
            var bytes = ((MessageLite) displays.get(i)).toByteArray();
            assertEquals(B, new ProtoMessage(bytes).messagePath(1, 1).stringField(1));
            for (int field : new int[]{1, 2, 3, 4, 12}) assertArrayEquals(
                    new ProtoMessage(metadata(B)).messageField(field).serializedBytes(),
                    new ProtoMessage(bytes).messageField(field).serializedBytes());
            assertEquals(A, new ProtoMessage(bytes).stringField(10));
            assertEquals("occ" + i, PlaylistTagsProto.entry(new ProtoMessage(bytes).messageField(7).serializedBytes()).occurrence());
        }
        int old = parsed;
        for (int i = 25; i < 35; i++) new Item(A, "occ" + i);
        assertEquals(10, parsed - old); // Continuation touches only its newly materialized items.
        for (int i = 0; i < 25; i++) assertSame(displays.get(i), first.get(i).display());
    }
    @Test public void originalsSurviveEditsRestoreToggleAndIndependentMappings() throws Exception {
        mapping(A, B); mapping(B, C);
        Item a = new Item(A, "a"), b = new Item(B, "b");
        assertEquals(B, new ProtoMessage(((MessageLite)a.display()).toByteArray()).messagePath(1, 1).stringField(1));
        assertEquals(C, new ProtoMessage(((MessageLite)b.display()).toByteArray()).messagePath(1, 1).stringField(1));
        mapping(A, C);
        assertEquals(C, new ProtoMessage(((MessageLite)a.display()).toByteArray()).messagePath(1, 1).stringField(1));
        PlaylistReplacement.mappings.remove(new PlaylistTagsProto.Entry("PLtest", "a", A));
        assertSame(a.source, a.display());
        Settings.MANUAL_MUSIC_REPLACEMENT.save(false);
        assertSame(b.source, b.display());
        Settings.MANUAL_MUSIC_REPLACEMENT.save(true);
        assertNotSame(b.source, b.display());
    }
}
