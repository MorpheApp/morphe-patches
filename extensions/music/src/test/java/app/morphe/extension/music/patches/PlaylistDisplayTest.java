package app.morphe.extension.music.patches;

import java.io.ByteArrayOutputStream;
import com.google.protobuf.CodedOutputStream;
import org.junit.Test;
import static org.junit.Assert.*;

public class PlaylistDisplayTest {
    static byte[] field(int tag, byte[] value) throws Exception {
        var bytes = new ByteArrayOutputStream();
        var out = CodedOutputStream.newInstance(bytes);
        out.writeByteArray(tag, value);
        out.flush();
        return bytes.toByteArray();
    }
    @Test public void lookupChecksTargetAndReadsDisplayDataFromItsQueueRenderer() throws Exception {
        String id = "bXJl5HbHfI0";
        String cover = "https://i.ytimg.com/vi/" + id + "/default.jpg";
        var bytes = new ByteArrayOutputStream();
        bytes.write(field(10, id.getBytes()));
        bytes.write(field(7, field(48_687_757, field(1, id.getBytes()))));
        bytes.write(field(1, field(1, field(1, "Title".getBytes()))));
        bytes.write(field(2, field(1, field(1, "Artist • 1:02:03".getBytes()))));
        bytes.write(field(3, field(1, field(1, cover.getBytes()))));
        bytes.write(field(4, field(4, "1:02:03".getBytes())));
        assertNull(ReplacementMetadata.fromRenderer(id, bytes.toByteArray())); // Missing menu.
        bytes.write(field(19, field(66_439_850, field(1, field(66_441_108, new byte[0])))));
        byte[] renderer = bytes.toByteArray();
        assertEquals(new PlaylistDisplay.Track("Title", "Artist", cover, 3723),
                ReplacementMetadata.fromRenderer(id, renderer));
        assertNull(ReplacementMetadata.fromRenderer("UTOZWO1rGzE", renderer));
        assertNull(ReplacementMetadata.fromRenderer(id, NativePlaylistReplacement.without(renderer, 2)));
        assertNull(ReplacementMetadata.fromRenderer(id, NativePlaylistReplacement.without(renderer, 3)));
        bytes.write(field(9, field(4, "Unavailable".getBytes())));
        assertNull(ReplacementMetadata.fromRenderer(id, bytes.toByteArray()));
    }

    @Test public void collaboratorMenusKeepSeparateOccurrenceIDs() {
        byte[] menu = new byte[0];
        var first = new PlaylistTagsProto.Entry("PL1", "itemA", "UTOZWO1rGzE");
        var second = new PlaylistTagsProto.Entry("PL1", "itemB", "UTOZWO1rGzE");
        byte[] markedFirst = PlaylistDisplay.markMenu(menu, first);
        byte[] markedSecond = PlaylistDisplay.markMenu(menu, second);
        assertEquals(first, PlaylistDisplay.menuEntry(markedFirst));
        assertEquals(second, PlaylistDisplay.menuEntry(markedSecond));
        assertNull(PlaylistDisplay.menuEntry(menu));
    }

    @Test public void repeatedRenderPreservesOtherFieldsAndOriginal() throws Exception {
        var bytes = new ByteArrayOutputStream();
        bytes.write(field(2, "original".getBytes()));
        bytes.write(field(3, "artist".getBytes()));
        bytes.write(field(4, new byte[]{8,1}));
        bytes.write(field(1, field(1, field(1, field(1, "old".getBytes())))));
        byte[] row = bytes.toByteArray();
        var replacement = new PlaylistDisplay.Track("song", "singer", "https://example.org/cover", 125);
        var result = new ProtoMessage(PlaylistDisplay.render(row, replacement));
        assertEquals("song", result.stringField(2));
        assertEquals("singer • 2:05", result.stringField(3));
        assertEquals(replacement.artwork(), result.messagePath(1,1,1).stringField(1));
        assertArrayEquals(new byte[]{8,1}, result.messageField(4).serializedBytes());
        assertEquals("original", new ProtoMessage(row).stringField(2));
    }
    @Test public void bodyInsertionPreservesHeaderCardsActionsSectionsAndWireOrdering() throws Exception {
        var entry = new PlaylistTagsProto.Entry("PL1", "", "UTOZWO1rGzE");
        byte[] queue = field(1, field(77258115, field(3,
                app.morphe.extension.music.patches.jam.QueueCommand.encode(entry.video(), false))));
        byte[] header = field(5, field(1, "Native header".getBytes()));
        byte[] card = field(1, field(153515154, "Native card".getBytes()));
        byte[] action = field(1, field(253602307, field(4, "Native action".getBytes())));
        byte[] section = field(6, "Native section".getBytes());
        var raw = new ByteArrayOutputStream();
        for (byte[] part : new byte[][]{header, card, queue, section, action}) raw.write(part);
        byte[] scoped = PlaylistDisplay.scopedMenu(raw.toByteArray(), entry, entry.video());
        byte[] result = PlaylistReplacement.injectMenu(scoped, "Replace song");
        int anchor = header.length + card.length + queue.length;
        assertArrayEquals(java.util.Arrays.copyOf(scoped, anchor), java.util.Arrays.copyOf(result, anchor));
        var input = com.google.protobuf.CodedInputStream.newInstance(result);
        input.skipRawBytes(anchor);
        assertEquals(10, input.readTag());
        var item = app.morphe.extension.shared.innertube.Menu.MenuItem.parseFrom(input.readByteArray());
        assertEquals("Replace song", item.getMenuNavigationItemRenderer().getText().getRuns(0).getText());
        assertEquals(391, item.getMenuNavigationItemRenderer().getIcon().getIconType());
        assertArrayEquals(java.util.Arrays.copyOfRange(scoped, anchor, scoped.length),
                java.util.Arrays.copyOfRange(result, input.getTotalBytesRead(), result.length));
        assertSame(result, PlaylistReplacement.injectMenu(result, "Edit"));
        byte[] noQueue = PlaylistDisplay.scopedMenu(header, entry, entry.video());
        assertSame(noQueue, PlaylistReplacement.injectMenu(noQueue, "Replace"));
    }
}
