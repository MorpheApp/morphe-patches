package app.morphe.extension.music.patches;

import app.morphe.extension.shared.innertube.Menu;
import com.google.protobuf.CodedOutputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import org.junit.Test;
import static org.junit.Assert.*;

/** Native row/page joins; menus deliberately have no playlist-edit/delete endpoint. */
public final class PlaylistMenuContextTest {
    private static final String A = "U2do6ndKTDs", B = "bXJl5HbHfI0", C = "UTOZWO1rGzE";
    private static byte[] field(int id, byte[] bytes) { return NativePlaylistReplacement.appendBytes(new byte[0], id, bytes); }
    private static byte[] text(int id, String value) { return field(id, value.getBytes(StandardCharsets.UTF_8)); }
    private static byte[] concat(byte[]... parts) throws Exception {
        var out = new ByteArrayOutputStream(); for (byte[] b : parts) out.write(b); return out.toByteArray();
    }
    private static byte[] number(int field, int value) throws Exception {
        var bytes = new ByteArrayOutputStream(); var out = CodedOutputStream.newInstance(bytes);
        out.writeInt32(field, value); out.flush(); return bytes.toByteArray();
    }
    private static byte[] watch(String video, String playlist) throws Exception {
        return field(48_687_757, concat(text(1, video), text(2, playlist)));
    }
    private static byte[] menu(String video) throws Exception {
        byte[] header = field(17, concat(text(1, "like_toggle_button."), text(2, video)));
        byte[] queue = field(1, field(66_441_108, field(3,
                app.morphe.extension.music.patches.jam.QueueCommand.encode(video, false))));
        return concat(header, queue);
    }
    private static byte[] row(String id, String playlist, String menuId) throws Exception {
        return concat(field(4, watch(id, playlist)), text(2, "Original title"), text(3, "Original artist"),
                field(1, field(1, field(1, text(1, "https://i.ytimg.com/vi/" + id + "/default.jpg")))),
                field(5, field(169_495_254, field(98_150_882, field(1, field(66_439_850, menu(menuId)))))),
                number(100, 7));
    }
    private static byte[] element(byte[] row) {
        return field(1, field(168_777_401, field(5, field(405_953_475, field(6, row)))));
    }
    private static byte[] target(String id) throws Exception {
        return concat(text(10, id), field(7, watch(id, "")), field(19, field(66_439_850, menu(id))));
    }

    @Test public void readonlyRowUsesItsLivePageWithoutADeleteActionOrOccurrence() throws Exception {
        byte[] raw = element(row(A, "", A));
        assertNull(PlaylistDisplay.menuEntry(menu(A))); // The reported failing menu shape.
        var source = PlaylistTagsProto.playlistRowEntry(raw, "VLPLreadonly");
        assertEquals(new PlaylistTagsProto.Entry("PLreadonly", "", A), source);
        assertNull(PlaylistTagsProto.entry(raw)); // Strict queue mutations still require occurrence.
        assertTrue(PlaylistTagsProto.menuMatchesRow(source, A, null));
        byte[] scoped = PlaylistDisplay.scopedMenu(menu(A), source, A);
        assertEquals(source, PlaylistDisplay.playlistMenuEntry(scoped));
        assertNotNull(PlaylistReplacement.menuItemForPayload(scoped, "Replace song"));
        assertNull(PlaylistReplacement.menuItemForPayload(menu(A), "Replace song"));
    }

    @Test public void homeSearchLibraryPlayerAndWholePlaylistAreExcluded() throws Exception {
        byte[] raw = element(row(A, "PLreadonly", A));
        for (String page : new String[]{"FEmusic_home", "FEmusic_search", "FEmusic_library_landing", "", "VLOLAK5uyAlbum"})
            assertNull(PlaylistTagsProto.playlistRowEntry(raw, page));
        assertNull(PlaylistTagsProto.playlistRowEntry(raw, null));
        byte[] playlistHeader = field(52_666_186, text(1, "PLreadonly"));
        assertNull(PlaylistTagsProto.playlistRowEntry(playlistHeader, "VLPLreadonly"));
        var source = new PlaylistTagsProto.Entry("PLreadonly", "", A);
        assertFalse(PlaylistTagsProto.menuMatchesRow(source, null, null));
        assertFalse(PlaylistTagsProto.menuMatchesRow(source, C, B));
    }

    @Test public void sourceComesFromOriginalRowNavigationNotItsMenuOrAnotherPlaylist() throws Exception {
        assertEquals(A, PlaylistTagsProto.playlistRowEntry(element(row(A, "", B)), "VLPL1").video());
        assertNull(PlaylistTagsProto.playlistRowEntry(element(row(A, "PL2", A)), "VLPL1"));
        byte[] ambiguous = concat(watch(A, "PL1"), watch(C, "PL1"));
        assertNull(PlaylistTagsProto.playlistRowEntry(ambiguous, "VLPL1"));
    }

    @Test public void renderUpdatesEveryDisplayFieldAndNativePlaybackWithoutChangingPosition() throws Exception {
        var entry = new PlaylistTagsProto.Entry("PLreadonly", "", A);
        byte[] original = row(A, "", A);
        var track = new PlaylistDisplay.Track("New title", "New artist", "https://i.ytimg.com/vi/" + B + "/default.jpg", 75);
        var selection = new PlaylistMappings.Selection(B, track, target(B));
        byte[] rendered = PlaylistDisplay.renderPlaylistRow(original, entry, selection);
        var result = new ProtoMessage(rendered);
        assertEquals("New title", result.stringField(2));
        assertEquals("New artist • 1:15", result.stringField(3));
        assertEquals(track.artwork(), result.messagePath(1, 1, 1).stringField(1));
        assertEquals(A, result.messagePath(4, 48_687_757).stringField(1));
        assertEquals("", result.messagePath(4, 48_687_757).stringField(2));
        assertEquals(7, result.varintField(100));
        assertEquals("Original title", new ProtoMessage(original).stringField(2));
        byte[] nativeMenu = result.messagePath(5, 169_495_254, 98_150_882, 1, 66_439_850).serializedBytes();
        assertEquals(entry, PlaylistDisplay.menuEntry(nativeMenu));
        assertTrue(PlaylistTagsProto.menuMatchesRow(entry, B, B));
        // B's own map may be C; it cannot change this already replaced A row into C.
        var another = new PlaylistTagsProto.Entry("PLreadonly", "", B);
        assertSame(rendered, PlaylistDisplay.renderPlaylistRow(rendered, another,
                new PlaylistMappings.Selection(C, track, target(C))));
    }
    @Test public void anOrdinarySourceMarkerCannotExposeAnOutOfPageMenu() throws Exception {
        var entry = new PlaylistTagsProto.Entry("PLreadonly", "", A);
        byte[] ordinary = PlaylistDisplay.markMenu(menu(A), entry);
        assertEquals(entry, PlaylistDisplay.menuEntry(ordinary));
        assertNull(PlaylistReplacement.menuItemForPayload(ordinary, "Replace song"));
        byte[] scoped = PlaylistDisplay.scopedMenu(ordinary, entry, A);
        assertNotNull(PlaylistReplacement.menuItemForPayload(scoped, "Replace song"));
        assertNull(PlaylistReplacement.menuItemForPayload(PlaylistDisplay.unscopedMenu(scoped), "Replace song"));
    }

    @Test public void globalIdentityCanOmitAmbiguousOccurrencesWhileQueueIdentityCannot() throws Exception {
        byte[] first = field(48_687_757, concat(text(1, A), text(2, "PL1"), text(13, "first")));
        byte[] second = field(48_687_757, concat(text(1, A), text(2, "PL1"), text(13, "second")));
        byte[] sameSource = concat(first, second);
        assertEquals(new PlaylistTagsProto.Entry("PL1", "", A), PlaylistTagsProto.playlistRowEntry(sameSource, "VLPL1"));
        assertNull(PlaylistTagsProto.entry(sameSource));
    }


    @Test public void editorTitleComesFromOriginalRowEvenWhenDisplayingAReplacement() throws Exception {
        var entry = new PlaylistTagsProto.Entry("PLreadonly", "", A);
        byte[] original = element(row(A, "", B));
        assertEquals("Original title", PlaylistDisplay.playlistRowTitle(original, entry));
        var other = new PlaylistTagsProto.Entry("PLreadonly", "", C);
        assertEquals("", PlaylistDisplay.playlistRowTitle(original, other));
        byte[] scoped = PlaylistDisplay.scopedMenu(menu(B), entry, B);
        byte[] identified = PlaylistDisplay.withOriginalTitle(scoped, PlaylistDisplay.playlistRowTitle(original, entry));
        assertEquals("Original title", PlaylistDisplay.originalTitle(identified));
        assertEquals(entry, PlaylistDisplay.playlistMenuEntry(identified));
        assertNull(PlaylistDisplay.playlistMenuEntry(PlaylistDisplay.unscopedMenu(identified)));
    }
    @Test public void playlistActionSurvivesNativeMenuParseAndLegacyRendererRebuild() throws Exception {
        byte[] header = field(5, field(1, concat(text(1, "like_toggle_button."), text(2, A))));
        byte[] clicked = concat(header, field(1, new ProtoMessage(menu(A)).messageField(1).serializedBytes()),
                field(1, field(66_441_155, field(1, field(1, text(1, "Share"))))));
        byte[] row = concat(field(5, watch(A, "")), field(9, field(66_439_850, clicked)));
        byte[] scoped = PlaylistDisplay.scopeShelfMenu(row, clicked, "VLPLreadonly");
        // The native bridge parses the scoped bytes as a new protobuf message.
        Menu.MenuRenderer parsed = Menu.MenuRenderer.parseFrom(scoped);
        // izz.j builds a fresh menu from the filtered items and optional header only.
        var builder = Menu.MenuRenderer.newBuilder()
                .mergeFrom(field(5, new ProtoMessage(parsed.toByteArray()).messageField(5).serializedBytes()))
                .addAllItems(parsed.getItemsList());
        assertEquals(A, app.morphe.extension.music.patches.components.SongMenuFilter
                .findLikeButtonVideoId(builder.build().toByteArray()));
        assertNull(PlaylistReplacement.menuItemForPayload(builder.build().toByteArray(), "Replace"));
        byte[] injected = PlaylistReplacement.injectMenu(scoped, "Replace");
        var rendered = Menu.MenuRenderer.parseFrom(injected);
        assertEquals(3, rendered.getItemsCount());
        assertEquals(parsed.getItems(1), rendered.getItems(2));
        assertEquals(parsed.getItems(0), rendered.getItems(0));
        assertFalse(rendered.getItems(1).getMenuNavigationItemRenderer().getMorpheReplacementToken().isEmpty());
        assertArrayEquals(new ProtoMessage(scoped).messageField(5).serializedBytes(),
                new ProtoMessage(injected).messageField(5).serializedBytes());
        assertSame(injected, PlaylistReplacement.injectMenu(injected, "Replace"));
        // A parse failure returns the original input in the DEX bridge.
        byte[] truncated = java.util.Arrays.copyOf(scoped, scoped.length - 1);
        assertThrows(com.google.protobuf.InvalidProtocolBufferException.class,
                () -> Menu.MenuRenderer.parseFrom(truncated));
        assertNull(PlaylistReplacement.menuItemForPayload(clicked, "Replace"));
        assertNull(PlaylistReplacement.menuItemForPayload(menu(B), "Replace"));
    }

    @Test public void nativeShelfRebindUsesOriginalOnEveryPlaylistAndKeepsEditSource() throws Exception {
        byte[] original = concat(field(3, field(1, text(1, "Original"))), field(5, watch(A, "")),
                field(10, watch(A, "")), field(9, field(66_439_850, menu(A))));
        byte[] thumbnails = field(1, text(1, "https://i.ytimg.com/vi/" + B + "/default.jpg"));
        byte[] nativeB = concat(target(B), field(3, thumbnails));
        var track = new PlaylistDisplay.Track("Target", "Artist", "https://i.ytimg.com/vi/" + B + "/default.jpg", 216);
        for (String playlist : new String[]{"PLfirst", "PLsecond"}) {
            String page = "VL" + playlist;
            var key = PlaylistDisplay.shelfEntry(new ProtoMessage(original), menu(A), page);
            assertEquals(new PlaylistTagsProto.Entry(playlist, "", A), key);
            // Reload both components from the persisted mapping format as on process restart.
            var saved = new PlaylistMappings.Selection(B, ReplacementMetadata.decode(B, ReplacementMetadata.encode(B, track)),
                    NativePlaylistReplacement.decode(B, NativePlaylistReplacement.encode(B, nativeB)));
            var painted = new ProtoMessage(PlaylistShelfBinding.render(original, key, saved));
            assertEquals("Target", painted.messagePath(3, 1).stringField(1));
            assertEquals("Artist • 3:36", painted.messagePath(4, 1).stringField(1));
            assertArrayEquals(thumbnails, painted.messagePath(1, 164_480_666, 1).serializedBytes());
            for (int action : new int[]{5, 10}) {
                assertEquals(A, painted.messagePath(action, 48_687_757).stringField(1));
                assertEquals("", painted.messagePath(action, 48_687_757).stringField(2));
            }
            byte[] paintedMenu = painted.messagePath(9, 66_439_850).serializedBytes();
            byte[] opened = PlaylistDisplay.scopeShelfMenu(painted.serializedBytes(), paintedMenu, page);
            assertEquals(key, PlaylistDisplay.playlistMenuEntry(opened));
            assertEquals("Original", PlaylistDisplay.originalTitle(opened));
            assertEquals(A, new ProtoMessage(original).messagePath(5, 48_687_757).stringField(1));
        }
    }

    @Test public void nativeOverflowRequiresLivePlaylistAndSameRowMenu() throws Exception {
        byte[] clicked = menu(A);
        byte[] row = concat(field(5, watch(A, "")), field(9, field(66_439_850, clicked)));
        assertEquals(A, PlaylistDisplay.playlistMenuEntry(PlaylistDisplay.scopeShelfMenu(row, clicked, "VLPLreadonly")).video());
        assertNull(PlaylistDisplay.scopeShelfMenu(row, clicked, null));
        assertNull(PlaylistDisplay.scopeShelfMenu(row, clicked, "FEhome"));
        assertNull(PlaylistDisplay.scopeShelfMenu(row, menu(B), "VLPLreadonly"));
        byte[] wrongPage = concat(field(5, watch(A, "PLother")), field(9, field(66_439_850, clicked)));
        assertNull(PlaylistDisplay.scopeShelfMenu(wrongPage, clicked, "VLPLreadonly"));
    }
}
