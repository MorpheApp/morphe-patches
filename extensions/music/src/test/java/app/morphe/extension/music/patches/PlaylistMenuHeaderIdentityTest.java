package app.morphe.extension.music.patches;

import app.morphe.extension.music.patches.components.SongMenuFilter;
import app.morphe.extension.music.shared.VideoInformation;
import com.google.protobuf.CodedOutputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import org.junit.Test;
import static org.junit.Assert.*;

/** Reproduces entry=null when the native remove action has setVideoId but no videoId. */
public final class PlaylistMenuHeaderIdentityTest {
    private static final String SOURCE = "U2do6ndKTDs", OTHER = "bXJl5HbHfI0";

    private static byte[] field(int tag, byte[] bytes) {
        return NativePlaylistReplacement.appendBytes(new byte[0], tag, bytes);
    }
    private static byte[] text(int tag, String value) {
        return field(tag, value.getBytes(StandardCharsets.UTF_8));
    }
    private static byte[] concat(byte[]... bytes) throws Exception {
        var out = new ByteArrayOutputStream();
        for (byte[] b : bytes) out.write(b);
        return out.toByteArray();
    }
    private static byte[] number(int tag, int value) throws Exception {
        var out = new ByteArrayOutputStream();
        var fields = CodedOutputStream.newInstance(out);
        fields.writeInt32(tag, value);
        fields.flush();
        return out.toByteArray();
    }
    private static byte[] header(String id) throws Exception {
        return id == null ? new byte[0] : field(17,
                concat(text(1, "like_toggle_button."), text(2, id)));
    }
    private static byte[] remove(String playlist, String occurrence, String explicitVideo) throws Exception {
        byte[] action = concat(text(3, occurrence), number(6, 2), text(17, explicitVideo));
        return field(1, field(66_441_155, field(3, field(60_666_189,
                concat(text(1, playlist), field(2, action))))));
    }
    private static byte[] queue(String id, int type) throws Exception {
        byte[] watch = concat(text(1, id), field(136_656_028, field(136_657_325, number(2, type))));
        // No playlist ID in either the QueueTarget or its WatchEndpoint.
        byte[] target = concat(text(1, id), field(4, field(48_687_757, watch)));
        return field(1, field(66_441_108, field(3, field(163_162_354, field(1, target)))));
    }
    private static byte[] watchForRow(String id) throws Exception { return message(48_687_757, textField(1, id)); }
    private static byte[] message(int field, byte[] value) { return NativePlaylistReplacement.appendBytes(new byte[0], field, value); }
    private static byte[] textField(int field, String value) { return message(field, value.getBytes(StandardCharsets.UTF_8)); }
    private static byte[] menu(String id, int type, String playlist) throws Exception {
        return concat(header(id), queue(id, type), remove(playlist, "occ-source", ""));
    }

    @Test public void songMenuCannotBeTaggedAsItsParentPlaylist() throws Exception {
        byte[] browse = field(1, field(66_441_155, field(3, field(48_687_626, text(2, "VLPL1")))));
        assertEquals("PL1", PlaylistTagsProto.findMenuPlaylistId(browse, java.util.Set.of("PL1")));
        assertNull(PlaylistTagsProto.findMenuPlaylistId(concat(header(SOURCE), browse), java.util.Set.of("PL1")));
        assertNull(PlaylistTagsProto.findMenuPlaylistId(concat(browse, remove("PL1", "occ", SOURCE)), java.util.Set.of("PL1")));
        // Empty playlist menus still use the known-id fallback.
        assertEquals("PL1", PlaylistTagsProto.findMenuPlaylistId(text(8, "PL1"), java.util.Set.of("PL1")));
    }

    @Test public void aHeaderAndDeleteActionCannotInventAnOriginWithoutTheNativeRow() throws Exception {
        byte[] menu = menu(SOURCE, 2, "PL1");
        assertNull(PlaylistTagsProto.menuEntry(menu)); // The 8184 reader's failure.
        assertEquals(SOURCE, SongMenuFilter.findLikeButtonVideoId(menu));
        assertNull(PlaylistDisplay.menuEntry(menu));
        assertNull(PlaylistReplacement.menuItemForPayload(menu, "Replace song"));
    }

    @Test public void neitherLastMenuNorCurrentPlayerCanProvideTheId() throws Exception {
        var cache = SongMenuFilter.class.getDeclaredField("menuVideoId");
        var player = VideoInformation.class.getDeclaredField("videoId");
        cache.setAccessible(true);
        player.setAccessible(true);
        Object oldCache = cache.get(null), oldPlayer = player.get(null);
        try {
            cache.set(null, OTHER);
            player.set(null, OTHER);
            assertEquals(SOURCE, PlaylistDisplay.menuEntry(PlaylistDisplay.scopedMenu(menu(SOURCE, 2, "PL1"),
                    PlaylistTagsProto.playlistRowEntry(watchForRow(SOURCE), "VLPL1"), SOURCE)).video());
            assertEquals(OTHER, PlaylistDisplay.menuEntry(PlaylistDisplay.scopedMenu(menu(OTHER, 3, "PL2"),
                    PlaylistTagsProto.playlistRowEntry(watchForRow(OTHER), "VLPL2"), OTHER)).video());
            byte[] withoutHeader = concat(queue(SOURCE, 2), remove("PL1", "occ-source", ""));
            assertNull(PlaylistDisplay.menuEntry(withoutHeader));
        } finally {
            cache.set(null, oldCache);
            player.set(null, oldPlayer);
        }
    }

    @Test public void aHeaderNeedsPlaylistContextButNotClassificationOrOccurrence() throws Exception {
        assertNull(PlaylistDisplay.menuEntry(concat(header(SOURCE), queue(SOURCE, 2))));
        assertNull(PlaylistDisplay.menuEntry(menu(SOURCE, 2, "RDAMVMRadio")));
        for (int type = 0; type <= 9; type++) {
            var source = PlaylistTagsProto.playlistRowEntry(watchForRow(SOURCE), "VLPL1");
            assertEquals(SOURCE, PlaylistDisplay.menuEntry(PlaylistDisplay.scopedMenu(
                    menu(SOURCE, type, "PL1"), source, SOURCE)).video());
        }
        byte[] noOccurrence = concat(header(SOURCE), queue(SOURCE, 1), remove("PL1", "", ""));
        assertEquals(new PlaylistTagsProto.Entry("PL1", "", SOURCE), PlaylistDisplay.menuEntry(
                PlaylistDisplay.scopedMenu(noOccurrence,
                        PlaylistTagsProto.playlistRowEntry(watchForRow(SOURCE), "VLPL1"), SOURCE)));
        assertNull(PlaylistTagsProto.entry(noOccurrence));
    }

    @Test public void conflictingNativeIdsAndOccurrencesCannotBeOverriddenByTheHeader() throws Exception {
        assertNull(PlaylistDisplay.menuEntry(concat(menu(SOURCE, 2, "PL1"), remove("PL1", "occ-source", OTHER))));
        assertNull(PlaylistDisplay.menuEntry(concat(menu(SOURCE, 2, "PL1"), remove("PL1", "other-occ", ""))));
        assertNull(PlaylistDisplay.menuEntry(concat(menu(SOURCE, 2, "PL1"), remove("PL2", "occ-source", ""))));
        byte[] wrongTypeSource = concat(header(SOURCE), queue(OTHER, 2), remove("PL1", "occ-source", ""));
        assertNull(PlaylistDisplay.menuEntry(wrongTypeSource));
    }

    @Test public void sourceMarkerRemainsAuthoritativeWhenTheDisplayedTargetIsAudio() throws Exception {
        var original = new PlaylistTagsProto.Entry("PL1", "occ-source", SOURCE);
        byte[] audio = concat(header(OTHER), queue(OTHER, 1));
        byte[] marked = PlaylistDisplay.markMenu(audio, original, OTHER);
        assertEquals(original, PlaylistDisplay.menuEntry(marked));
        byte[] wrongHeader = concat(NativePlaylistReplacement.without(marked, 17), header(SOURCE));
        assertNull(PlaylistDisplay.menuEntry(wrongHeader));
    }
    @Test public void unscopedMenusDoNotExposeThePlaylistEditor() throws Exception {
        byte[][] payloads = {null, new byte[0], concat(header(SOURCE), queue(SOURCE, 1))};
        for (byte[] payload : payloads) {
            assertNull(PlaylistDisplay.menuEntry(payload));
            assertNull(PlaylistReplacement.menuItemForPayload(payload, "Replace song"));
        }
    }

}
