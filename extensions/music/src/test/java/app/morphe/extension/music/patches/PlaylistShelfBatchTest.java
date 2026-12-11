package app.morphe.extension.music.patches;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.settings.Settings;
import com.google.protobuf.MessageLite;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.*;
import static org.junit.Assert.*;

public class PlaylistShelfBatchTest {
    private static final String B = "bXJl5HbHfI0";
    private boolean enabled;
    private final Counts counts = new Counts();
    static class Counts { int serialized, parsed; }
    static byte[] f(int field, byte[] bytes) { return NativePlaylistReplacement.appendBytes(new byte[0], field, bytes); }
    static byte[] t(int field, String value) { return f(field, value.getBytes(StandardCharsets.UTF_8)); }
    static byte[] concat(byte[]... parts) {
        var out = new java.io.ByteArrayOutputStream();
        for (byte[] bytes : parts) out.write(bytes, 0, bytes.length);
        return out.toByteArray();
    }
    static byte[] menu(String id) { return f(17, concat(t(1, "like_toggle_button."), t(2, id))); }
    static byte[] row(String id, String occurrence, String playlist) {
        return concat(f(3, f(1, t(1, "Original " + id))),
                f(5, f(48687757, concat(t(1, id), t(2, playlist), t(13, occurrence)))),
                f(9, f(66439850, menu(id))));
    }
    static Object nativeRow(byte[] bytes, Counts counts) {
        Object[] state = {null};
        return Proxy.newProxyInstance(PlaylistShelfBatchTest.class.getClassLoader(),
                new Class<?>[]{PlaylistShelfBinding.Item.class, MessageLite.class}, (proxy, method, args) -> {
                    return switch (method.getName()) {
                        case "patch_shelfState" -> {
                            if (args != null && args.length == 1) { state[0] = args[0]; yield null; }
                            yield state[0];
                        }
                        case "patch_parseShelf" -> { counts.parsed++; yield nativeRow((byte[])args[0], counts); }
                        case "toByteArray" -> { counts.serialized++; yield bytes; }
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        case "toString" -> "native row";
                        default -> throw new UnsupportedOperationException(method.getName());
                    };
                });
    }
    record Wrapped(Object row) implements PlaylistShelfBinding.Wrapper {
        public Object patch_shelfRow() { return row; }
        public Object patch_wrapShelf(Object value) { return new Wrapped(value); }
    }
    static class Owner implements PlaylistShelfBinding.Owner {
        final String playlist;
        final List<Object> sources, rows;
        final List<Integer> changed = new ArrayList<>();
        Owner(String playlist, List<Object> rows) {
            this.playlist = playlist; this.sources = rows; this.rows = new ArrayList<>(rows);
        }
        public String patch_shelfPlaylist() { return playlist; }
        public List<Object> patch_shelfSources() { return sources; }
        public List<Object> patch_shelfItems() { return rows; }
        public void patch_updateShelf(int index, Object row) { changed.add(index); rows.set(index, row); }
    }
    static Field field(Class<?> type, String name) throws Exception {
        var f = type.getDeclaredField(name); f.setAccessible(true); return f;
    }
    @Before public void setup() throws Exception {
        LyricsTestEnv.bootstrap(); enabled = Settings.MANUAL_MUSIC_REPLACEMENT.get();
        Settings.MANUAL_MUSIC_REPLACEMENT.save(true);
        field(PlaylistReplacement.class, "session").set(null, null);
        PlaylistReplacement.mappings.clear();
    }
    @After public void cleanup() throws Exception {
        ((Map<?,?>)field(PlaylistShelfBinding.class, "owners").get(null)).clear();
        PlaylistReplacement.mappings.clear(); Settings.MANUAL_MUSIC_REPLACEMENT.save(enabled);
    }
    @SuppressWarnings("unchecked")
    void mapping(String source, String target) throws Exception {
        var mappings = PlaylistReplacement.mappings;
        mappings.isEmpty();
        ((GlobalSongMappings)field(PlaylistMappings.class, "cache").get(mappings)).put(source, target);
        ((Map<String,PlaylistMappings.Selection>)field(PlaylistMappings.class, "decoded").get(mappings)).put(source,
                new PlaylistMappings.Selection(target, new PlaylistDisplay.Track("Target " + target, "Artist", "https://cover", 123),
                        f(19, f(66439850, menu(target)))));
        mappings.version++;
    }
    List<Object> batch(int start, int size, boolean wrapped) throws Exception {
        var result = new ArrayList<Object>();
        for (int i = start; i < start + size; i++) {
            String source = String.format(java.util.Locale.ROOT, "%011d", i);
            mapping(source, B);
            Object row = nativeRow(row(source, "occ" + i, "PL1"), counts);
            result.add(wrapped ? new Wrapped(row) : row);
        }
        return result;
    }
    static byte[] bytes(Object row) {
        return ((MessageLite)(row instanceof Wrapped w ? w.row : row)).toByteArray();
    }
    @Test public void disabledFreshBatchDoesNotParseNativeRows() {
        Settings.MANUAL_MUSIC_REPLACEMENT.save(false);
        Object row = nativeRow(row("UTOZWO1rGzE", "disabled", "PLtest"), counts);
        var batch = new ArrayList<>(List.of(row));
        assertSame(batch, PlaylistShelfBinding.batch(batch, "PLtest"));
        assertSame(row, batch.get(0));
        assertEquals(0, counts.serialized);
        assertEquals(0, counts.parsed);
    }
    @Test public void allTenRowsAreReadyBeforeAnyHolderAndUnchangedCacheDoesNoWork() throws Exception {
        var rows = batch(1, 10, true);
        var originals = new ArrayList<>(rows);
        assertSame(rows, PlaylistShelfBinding.batch(rows, "PL1"));
        assertEquals(10, counts.parsed);
        for (int i = 0; i < 10; i++) {
            assertEquals("Target " + B, new ProtoMessage(bytes(rows.get(i))).messagePath(3, 1).stringField(1));
            assertArrayEquals(new ProtoMessage(bytes(originals.get(i))).messageField(5).serializedBytes(),
                    new ProtoMessage(bytes(rows.get(i))).messageField(5).serializedBytes());
        }
        int serialized = counts.serialized;
        var cached = new ArrayList<>(rows);
        PlaylistShelfBinding.batch(rows, "PL1");
        for (int i = 0; i < 10; i++) assertSame(cached.get(i), rows.get(i));
        assertEquals(serialized, counts.serialized); assertEquals(10, counts.parsed);
    }
    @Test public void continuationProcessesOnlyItsNewRows() throws Exception {
        var first = batch(1, 3, false);
        PlaylistShelfBinding.batch(first, "PL1");
        var saved = new ArrayList<>(first);
        var next = batch(4, 10, true);
        int before = counts.parsed;
        PlaylistShelfBinding.batch(next, "PL1");
        assertEquals(10, counts.parsed - before);
        for (int i = 0; i < 3; i++) assertSame(saved.get(i), first.get(i));
    }
    @Test public void cachedModelsRestoreExactOriginalsAndNotifyOnlyMatchingOccurrences() throws Exception {
        String a = "UTOZWO1rGzE", c = "yfgu1ZJEDR4";
        mapping(a, B);
        Object first = nativeRow(row(a, "one", "PL1"), counts);
        Object second = nativeRow(row(a, "two", "PL1"), counts);
        Object other = nativeRow(row(c, "other", "PL1"), counts);
        var owner = new Owner("PL1", new ArrayList<>(List.of(first, other, second)));
        PlaylistShelfBinding.register(owner); // Cache path: there was no new batch callback.
        assertEquals(List.of(0, 2), owner.changed); assertSame(other, owner.rows.get(1));
        owner.changed.clear();
        var entry = new PlaylistTagsProto.Entry("PL1", "one", a);
        PlaylistReplacement.mappings.remove(entry);
        PlaylistShelfBinding.refresh(entry, null);
        assertEquals(List.of(0, 2), owner.changed);
        assertSame(first, owner.rows.get(0)); assertSame(second, owner.rows.get(2));
        assertSame(first, owner.sources.get(0)); assertSame(second, owner.sources.get(2));
    }
    @Test public void independentMappingsNeverChainOnCachedNativeRows() throws Exception {
        String a = "UTOZWO1rGzE", c = "yfgu1ZJEDR4";
        mapping(a, B); mapping(B, c);
        var rows = new ArrayList<>(List.of(nativeRow(row(a, "a", "PL1"), counts),
                nativeRow(row(B, "b", "PL1"), counts)));
        PlaylistShelfBinding.batch(rows, "PL1");
        assertEquals("Target " + B, new ProtoMessage(bytes(rows.get(0))).messagePath(3, 1).stringField(1));
        assertEquals("Target " + c, new ProtoMessage(bytes(rows.get(1))).messagePath(3, 1).stringField(1));
        PlaylistReplacement.mappings.version++;
        PlaylistShelfBinding.batch(rows, "PL1");
        assertEquals("Target " + B, new ProtoMessage(bytes(rows.get(0))).messagePath(3, 1).stringField(1));
    }

    @Test public void globalMappingUpdatesOtherPlaylistAndToggleRestoresWithoutNetwork() throws Exception {
        String a = "UTOZWO1rGzE";
        Object first = nativeRow(row(a, "one", "PL1"), counts);
        Object second = nativeRow(row(a, "two", "PL2"), counts);
        var one = new Owner("PL1", new ArrayList<>(List.of(first)));
        var two = new Owner("PL2", new ArrayList<>(List.of(new Wrapped(second))));
        PlaylistShelfBinding.register(one); PlaylistShelfBinding.register(two);
        mapping(a, B);
        PlaylistShelfBinding.refresh(new PlaylistTagsProto.Entry("PL1", "one", a), null);
        assertEquals(List.of(0), one.changed); assertEquals(List.of(0), two.changed);
        Settings.MANUAL_MUSIC_REPLACEMENT.save(false);
        PlaylistShelfBinding.refresh(null, null);
        assertSame(first, one.rows.get(0)); assertSame(second, ((Wrapped)two.rows.get(0)).row);
        Settings.MANUAL_MUSIC_REPLACEMENT.save(true);
        PlaylistShelfBinding.refresh(null, null);
        assertEquals("Target " + B, new ProtoMessage(bytes(one.rows.get(0))).messagePath(3, 1).stringField(1));
    }
}
