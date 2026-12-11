package app.morphe.extension.music.patches;

import java.io.ByteArrayOutputStream;
import com.google.protobuf.CodedOutputStream;
import org.junit.Test;
import static org.junit.Assert.*;

public final class PlaylistOccurrenceTest {
    private static byte[] endpoint(String playlist, String occurrence) throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        var fields = CodedOutputStream.newInstance(body);
        fields.writeString(1, "UTOZWO1rGzE");
        fields.writeString(2, playlist);
        fields.writeString(13, occurrence);
        fields.flush();
        ByteArrayOutputStream menu = new ByteArrayOutputStream();
        var command = CodedOutputStream.newInstance(menu);
        command.writeByteArray(48687757, body.toByteArray());
        command.flush();
        return menu.toByteArray();
    }

    private static byte[] message(int field, byte[] value) throws Exception {
        var bytes = new ByteArrayOutputStream();
        var output = CodedOutputStream.newInstance(bytes);
        output.writeByteArray(field, value);
        output.flush();
        return bytes.toByteArray();
    }

    private static byte[] edit(String occurrence, String video, int action) throws Exception {
        var actionBytes = new ByteArrayOutputStream();
        var actionFields = CodedOutputStream.newInstance(actionBytes);
        actionFields.writeString(3, occurrence);
        actionFields.writeInt32(6, action);
        actionFields.writeString(17, video);
        actionFields.flush();

        var editBytes = new ByteArrayOutputStream();
        var editFields = CodedOutputStream.newInstance(editBytes);
        editFields.writeString(1, "PL1");
        editFields.writeByteArray(2, actionBytes.toByteArray());
        editFields.flush();
        return message(66_441_155, message(3, message(60_666_189, editBytes.toByteArray())));
    }

    @Test public void flyoutUsesVerifiedOccurrenceFromRemoveAction() throws Exception {
        var menu = new ByteArrayOutputStream();
        menu.write(message(1, endpoint("PL1", "")));
        menu.write(message(1, edit("row1", "UTOZWO1rGzE", 2)));
        assertNull(PlaylistTagsProto.entry(menu.toByteArray()));
        assertEquals(PlaylistTagsProto.entry(endpoint("PL1", "row1")),
                PlaylistTagsProto.menuEntry(menu.toByteArray()));
        assertEquals(PlaylistTagsProto.entry(endpoint("PL1", "row1")),
                PlaylistTagsProto.menuEntry(endpoint("PL1", ""), menu.toByteArray()));
        assertEquals(new PlaylistTagsProto.Entry("PL1", "", "UTOZWO1rGzE"),
                PlaylistTagsProto.menuEntry(edit("", "UTOZWO1rGzE", 2)));
        assertNull(PlaylistTagsProto.menuEntry(edit("row1", "", 2)));
        assertNull(PlaylistTagsProto.menuEntry(edit("row1", "UTOZWO1rGzE", 18)));
        menu.write(message(1, edit("row2", "UTOZWO1rGzE", 2)));
        assertNull(PlaylistTagsProto.menuEntry(menu.toByteArray()));
        assertNull(PlaylistTagsProto.menuEntry(endpoint("PL1", ""), menu.toByteArray()));
        assertNull(PlaylistTagsProto.menuEntry(endpoint("PL2", ""), menu.toByteArray()));
    }

    @Test public void replacementMenuUsesTargetActionsAndRetainsTheSourceRemoval() throws Exception {
        String source = "UTOZWO1rGzE";
        String target = "bXJl5HbHfI0";
        var entry = new PlaylistTagsProto.Entry("PL1", "row1", source);
        byte[] original = message(1, edit("row1", source, 2));
        byte[] enqueue = app.morphe.extension.music.patches.jam.QueueCommand.encode(target, false);
        byte[] nativeMenu = message(1, message(66_441_108, message(3, enqueue)));
        var selection = new PlaylistMappings.Selection(target,
                new PlaylistDisplay.Track("title", "artist", "artwork", 60),
                message(19, message(66_439_850, nativeMenu)));
        byte[] replaced = PlaylistDisplay.replacementMenu(original, entry, selection);
        var items = new ProtoMessage(replaced).repeatedMessageField(1);
        assertEquals(2, items.size());
        assertTrue(PlaylistDisplay.isAddToQueue(items.get(0)));
        assertArrayEquals(enqueue, items.get(0).messagePath(66_441_108, 3).serializedBytes());
        assertTrue(PlaylistTagsProto.isRemoveAction(items.get(1), entry));
        assertEquals(entry, PlaylistDisplay.menuEntry(replaced));
    }

    @Test public void duplicatesAndPlaylistBoundaries() throws Exception {
        var a = PlaylistTagsProto.entry(endpoint("PL1", "row1"));
        assertNotNull(a);
        assertNotEquals(a, PlaylistTagsProto.entry(endpoint("PL1", "row2")));
        assertNotEquals(a, PlaylistTagsProto.entry(endpoint("PL2", "row1")));
        assertNull(PlaylistTagsProto.entry(endpoint("PL1", "")));
        assertNull(PlaylistTagsProto.entry(endpoint("OLAK5uyAlbum", "row1")));
        assertNull(PlaylistTagsProto.entry(endpoint("RDAMVMRadio", "row1")));
        ByteArrayOutputStream ambiguous = new ByteArrayOutputStream();
        ambiguous.write(endpoint("PL1", "row1"));
        ambiguous.write(endpoint("PL2", "row1"));
        assertNull(PlaylistTagsProto.entry(ambiguous.toByteArray()));
    }

    @Test public void menuDoesNotRequireOccurrenceButQueueStillDoes() throws Exception {
        byte[] tap = endpoint("PL1", "");
        var source = new PlaylistTagsProto.Entry("PL1", "", "UTOZWO1rGzE");
        assertEquals(source, PlaylistTagsProto.menuEntry(tap));
        assertNull(PlaylistTagsProto.entry(tap));
        byte[] marked = PlaylistDisplay.markMenu(new byte[0], source);
        assertEquals(source, PlaylistDisplay.menuEntry(marked));
        assertNull(PlaylistTagsProto.menuEntry(endpoint("OLAK5uyAlbum", "")));
        assertNull(PlaylistTagsProto.menuEntry(endpoint("RDAMVMRadio", "")));
    }
}
