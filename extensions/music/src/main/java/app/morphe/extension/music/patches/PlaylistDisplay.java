package app.morphe.extension.music.patches;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.CodedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.function.UnaryOperator;

import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.*;

public final class PlaylistDisplay {
    record Track(String title, String artist, String artwork, long seconds) {
        String subtitle() {
            long remainder = seconds % 60;
            return artist + " • " + seconds / 60 + ":" + (remainder < 10 ? "0" : "") + remainder;
        }
    }

    // Local unknown proto field travels with this exact native menu, including model copies.
    private static final int MENU_OCCURRENCE = 500_000_012;
    private static final int[] MENU_COMMAND_RENDERERS = {66_441_108, 66_441_155, 77_258_115, 77_262_503};
    private record MenuSource(PlaylistTagsProto.Entry entry, String displayed) {}

    private static MenuSource source(byte[] payload) {
        var marker = new ProtoMessage(payload).messageField(MENU_OCCURRENCE);
        if (marker.isEmpty()) return null;
        var entry = new PlaylistTagsProto.Entry(marker.stringField(1), marker.stringField(2), marker.stringField(3));
        String displayed = marker.stringField(4);
        if (!PlaylistTagsProto.isPlaylistId(entry.playlist()) || !GlobalSongMappings.validId(entry.video())
                || !GlobalSongMappings.validId(displayed)) return null;
        return new MenuSource(entry, displayed);
    }

    static PlaylistTagsProto.Entry menuEntry(byte[] payload) {
        if (payload == null || payload.length > 512 * 1024) return null;
        try {
            var source = source(payload);
            String headerId = app.morphe.extension.music.patches.components.SongMenuFilter.findLikeButtonVideoId(payload);
            if (source == null) {
                var entry = PlaylistTagsProto.menuEntry(payload);
                return entry != null && (headerId == null || headerId.equals(entry.video()))
                        && PlaylistTagsProto.menuAgreesWith(payload, entry) ? entry : null;
            }
            if (headerId != null && !source.displayed().equals(headerId)) return null;
            return PlaylistTagsProto.menuAgreesWith(payload, source.entry(), source.displayed()) ? source.entry() : null;
        } catch (IllegalArgumentException malformed) { return null; }
    }

    private static final int ORIGINAL_TITLE = 500_000_015;

    static String originalTitle(byte[] menu) { return new ProtoMessage(menu).stringField(ORIGINAL_TITLE); }

    static byte[] withOriginalTitle(byte[] menu, String title) {
        return NativePlaylistReplacement.appendBytes(NativePlaylistReplacement.without(menu, ORIGINAL_TITLE),
                ORIGINAL_TITLE, utf8(title));
    }

    /** Read A's title from the same immutable native row used to identify A. */
    static String playlistRowTitle(byte[] original, PlaylistTagsProto.Entry entry) {
        String[] title = {""};
        UnaryOperator<byte[]> read = row -> {
            var message = new ProtoMessage(row);
            var source = PlaylistTagsProto.rowEntry(message.messageField(RESULT_TAP).serializedBytes(), entry.playlist());
            if (source != null && PlaylistTagsProto.sameMenuEntry(source, entry)) title[0] = message.stringField(RESULT_TITLE);
            return row;
        };
        path(original, read, ELEMENT_TYPE, COMPONENT_TYPE, COMPONENT_MODEL, RESULT_ROWS, RESULT_ROWS_ITEMS);
        path(original, read, ELEMENT_TYPE, COMPONENT_TYPE, COMPONENT_MODEL, ROW_SHELF, ROW_SHELF_ITEMS);
        return title[0];
    }

    private static final int PLAYLIST_ROW_SCOPE = 500_000_014;

    static byte[] scopeShelfMenu(byte[] rowBytes, byte[] menu, String browseId) {
        if (rowBytes == null || menu == null || browseId == null || !browseId.startsWith("VL")) return null;
        var row = new ProtoMessage(rowBytes);
        if (!Arrays.equals(row.messagePath(SHELF_ITEM_MENU, MENU).serializedBytes(), menu)) return null;
        var entry = shelfEntry(row, menu, browseId);
        if (entry == null) return null;
        var marker = source(menu);
        String displayed = marker == null ? entry.video() : marker.displayed();
        String title = originalTitle(menu);
        if (title.isEmpty()) title = textRuns(row.messageField(SHELF_ITEM_TITLE));
        byte[] scoped = scopedMenu(menu, entry, displayed);
        return entry.equals(playlistMenuEntry(scoped)) ? withOriginalTitle(scoped, title) : null;
    }

    static PlaylistTagsProto.Entry shelfEntry(ProtoMessage row, byte[] menu, String browseId) {
        var tap = PlaylistTagsProto.playlistRowEntry(row.messageField(SHELF_ITEM_TAP).serializedBytes(), browseId);
        if (tap == null) return null;
        var marker = source(menu);
        String displayed = marker == null ? tap.video() : marker.displayed();
        String header = app.morphe.extension.music.patches.components.SongMenuFilter.findLikeButtonVideoId(menu);
        if (!displayed.equals(header)) return null;
        if (marker == null) return PlaylistTagsProto.withMenuOccurrence(tap, menu);
        var original = marker.entry();
        if (!original.playlist().equals(tap.playlist())
                || !(displayed.equals(tap.video()) || original.video().equals(tap.video()))
                || !original.occurrence().isEmpty() && !tap.occurrence().isEmpty()
                    && !original.occurrence().equals(tap.occurrence())) return null;
        return original;
    }

    static byte[] scopedMenu(byte[] menu, PlaylistTagsProto.Entry entry, String displayed) {
        byte[] marked = markMenu(menu, entry, displayed);
        var actual = source(marked);
        if (actual == null || !actual.entry().equals(entry) || !actual.displayed().equals(displayed))
            return unscopedMenu(menu);
        return NativePlaylistReplacement.appendBytes(
                NativePlaylistReplacement.without(marked, PLAYLIST_ROW_SCOPE), PLAYLIST_ROW_SCOPE, new byte[]{1});
    }

    static byte[] unscopedMenu(byte[] menu) { return NativePlaylistReplacement.without(menu, PLAYLIST_ROW_SCOPE); }

    static PlaylistTagsProto.Entry playlistMenuEntry(byte[] payload) {
        if (payload == null || payload.length > 512 * 1024) return null;
        try {
            if (source(payload) == null || !Arrays.equals(new ProtoMessage(payload)
                    .messageField(PLAYLIST_ROW_SCOPE).serializedBytes(), new byte[]{1})) return null;
            return menuEntry(payload);
        } catch (IllegalArgumentException malformed) { return null; }
    }

    static String menuDiagnostic(byte[] payload) {
        if (payload == null || payload.length > 512 * 1024) return "token=unavailable";
        try { return "token=" + (source(payload) == null ? "absent" : "local-source")
                + " headerId=" + app.morphe.extension.music.patches.components.SongMenuFilter.findLikeButtonVideoId(payload)
                + " items=" + new ProtoMessage(payload).repeatedMessageField(1).size(); }
        catch (IllegalArgumentException malformed) { return "token=malformed"; }
    }

    static byte[] markMenu(byte[] menu, PlaylistTagsProto.Entry entry) {
        return markMenu(menu, entry, entry.video());
    }

    static byte[] markMenu(byte[] menu, PlaylistTagsProto.Entry entry, String displayed) {
        if (!PlaylistTagsProto.menuAgreesWith(menu, entry, displayed)) return menu;
        var wanted = new MenuSource(entry, displayed);
        try { if (wanted.equals(source(menu))) return menu; }
        catch (IllegalArgumentException oldToken) { /* Replace a legacy ephemeral token. */ }
        byte[] marker = NativePlaylistReplacement.appendBytes(new byte[0], 1, utf8(entry.playlist()));
        marker = NativePlaylistReplacement.appendBytes(marker, 2, utf8(entry.occurrence()));
        marker = NativePlaylistReplacement.appendBytes(marker, 3, utf8(entry.video()));
        marker = NativePlaylistReplacement.appendBytes(marker, 4, utf8(displayed));
        return NativePlaylistReplacement.appendBytes(NativePlaylistReplacement.without(menu, MENU_OCCURRENCE),
                MENU_OCCURRENCE, marker);
    }

    /** Runs before native binding. No view reference survives row recycling. */
    public static byte[] element(byte[] bytes) {
        if (bytes == null || bytes.length > 512 * 1024 || !PlaylistReplacement.enabled()) return bytes;
        try {
            byte[] result = path(bytes, PlaylistDisplay::elementRow,
                    ELEMENT_TYPE, COMPONENT_TYPE, COMPONENT_MODEL, RESULT_ROWS, RESULT_ROWS_ITEMS);
            return path(result, PlaylistDisplay::elementRow,
                    ELEMENT_TYPE, COMPONENT_TYPE, COMPONENT_MODEL, ROW_SHELF, ROW_SHELF_ITEMS);
        } catch (IllegalArgumentException malformed) { return bytes; }
    }

    static byte[] elementForPlaylist(byte[] bytes, PlaylistTagsProto.Entry entry) {
        byte[] result = path(bytes, row -> elementRow(row, entry),
                ELEMENT_TYPE, COMPONENT_TYPE, COMPONENT_MODEL, RESULT_ROWS, RESULT_ROWS_ITEMS);
        return path(result, row -> elementRow(row, entry),
                ELEMENT_TYPE, COMPONENT_TYPE, COMPONENT_MODEL, ROW_SHELF, ROW_SHELF_ITEMS);
    }

    private static byte[] elementRow(byte[] row) { return elementRow(row, null); }

    private static byte[] elementRow(byte[] row, PlaylistTagsProto.Entry pageEntry) {

        var tap = new ProtoMessage(row).messageField(RESULT_TAP);
        var nativeMenu = new ProtoMessage(row).messagePath(RESULT_MENU, INNERTUBE_COMMAND,
                MENU_ENDPOINT, MENU_CONTENT, MENU);
        var prior = source(nativeMenu.serializedBytes());
        var navigation = pageEntry == null
                ? PlaylistTagsProto.menuEntry(tap.serializedBytes(), nativeMenu.serializedBytes())
                : PlaylistTagsProto.rowEntry(tap.serializedBytes(), pageEntry.playlist());
        if (navigation == null || pageEntry != null && !PlaylistTagsProto.sameMenuEntry(navigation, pageEntry)) return row;
        if (prior != null && !prior.entry().video().equals(navigation.video())) return row;
        final var entry = pageEntry == null ? navigation : pageEntry;
        byte[] identified = path(row, menu -> markMenu(menu, entry),
                RESULT_MENU, INNERTUBE_COMMAND, MENU_ENDPOINT, MENU_CONTENT, MENU);
        var selection = PlaylistReplacement.mappings.selection(entry);
        if (selection == null) return identified;
        byte[] result = renderPlaylistRow(identified, entry, selection);
        return PlaylistReplacement.enabled() && selection.equals(PlaylistReplacement.mappings.selection(entry))
                ? result : identified;
    }

    static byte[] renderPlaylistRow(byte[] row, PlaylistTagsProto.Entry entry, PlaylistMappings.Selection selection) {
        var originalMenu = new ProtoMessage(row).messagePath(RESULT_MENU, INNERTUBE_COMMAND,
                MENU_ENDPOINT, MENU_CONTENT, MENU);
        var previous = source(originalMenu.serializedBytes());
        if (previous != null && !PlaylistTagsProto.sameMenuEntry(previous.entry(), entry)) return row;
        var origin = PlaylistTagsProto.withMenuOccurrence(entry, originalMenu.serializedBytes());
        byte[] result = render(row, selection.track());
        return path(result, menu -> replacementMenu(menu, origin, selection),
                RESULT_MENU, INNERTUBE_COMMAND, MENU_ENDPOINT, MENU_CONTENT, MENU);
    }

    static byte[] render(byte[] row, Track t) {
        // Keep the native row intact unless all replacement metadata is available.
        if (!ReplacementMetadata.valid(t)) return row;
        byte[] result = path(row, old -> utf8(t.title), RESULT_TITLE);
        result = path(result, old -> utf8(t.subtitle()), RESULT_SUBTITLE);
        return path(result, old -> utf8(t.artwork), RESULT_IMAGE, IMAGE_CONTENT, 1, 1);
    }

    static byte[] replacementMenu(byte[] original, PlaylistTagsProto.Entry entry,
                                  PlaylistMappings.Selection selection) {
        return replacementMenu(original, entry, selection.target(), selection.renderer());
    }

    static byte[] replacementMenu(byte[] original, PlaylistTagsProto.Entry entry,
                                  String target, byte[] renderer) {
        byte[] nativeMenu = new ProtoMessage(renderer).messagePath(19, 66_439_850).serializedBytes();
        // All media actions come intact from B, including opaque Share/Like/Download params.
        // Never fall back to A's media menu with only its queue commands rewritten.
        byte[] result = withoutPlaylistRemoval(nativeMenu);
        for (var item : new ProtoMessage(original).repeatedMessageField(1)) {
            if (!entry.occurrence().isEmpty() && PlaylistTagsProto.isRemoveAction(item, entry))
                result = NativePlaylistReplacement.appendBytes(result, 1, item.serializedBytes());
        }
        return markMenu(result, entry, target);
    }

    private static byte[] withoutPlaylistRemoval(byte[] menu) {
        var input = CodedInputStream.newInstance(menu);
        ByteArrayOutputStream output = null;
        int copied = 0;
        try {
            while (!input.isAtEnd()) {
                int start = input.getTotalBytesRead();
                int tag = input.readTag();
                if (tag == 10 && isPlaylistRemoval(new ProtoMessage(input.readByteArray()))) {
                    if (output == null) output = new ByteArrayOutputStream(menu.length);
                    output.write(menu, copied, start - copied);
                    copied = input.getTotalBytesRead();
                } else if (tag != 10 && !input.skipField(tag)) throw new IllegalArgumentException("Invalid menu");
            }
            if (output == null) return menu;
            output.write(menu, copied, menu.length - copied);
            return output.toByteArray();
        } catch (IOException malformed) { throw new IllegalArgumentException(malformed); }
    }

    private static boolean isPlaylistRemoval(ProtoMessage item) {
        for (int renderer : MENU_COMMAND_RENDERERS) {
            for (var action : item.messagePath(renderer, 3, 60_666_189).repeatedMessageField(2)) {
                if (action.varintField(6) == 2) return true;
            }
        }
        return false;
    }

    static boolean isAddToQueue(ProtoMessage row) {
        for (int renderer : MENU_COMMAND_RENDERERS) {
            if (row.messagePath(renderer, 3, 163_162_354).varintField(2) == 2) return true;
        }
        return false;
    }

    private static byte[] utf8(String value) { return value.getBytes(StandardCharsets.UTF_8); }

    /** Preserve every unknown field and only allocate an output buffer for a changed branch. */
    static byte[] path(byte[] message, UnaryOperator<byte[]> transform, int... fields) {
        return rewrite(message, transform, fields, 0);
    }
    private static byte[] rewrite(byte[] bytes, UnaryOperator<byte[]> transform, int[] fields, int depth) {
        var in = CodedInputStream.newInstance(bytes);
        ByteArrayOutputStream out = null;
        int copied = 0;
        try {
            while (!in.isAtEnd()) {
                int start = in.getTotalBytesRead();
                int tag = in.readTag();
                if (tag != (fields[depth] << 3 | 2)) {
                    if (!in.skipField(tag)) throw new IllegalArgumentException();
                    continue;
                }
                byte[] original = in.readByteArray();
                byte[] value = depth + 1 == fields.length ? transform.apply(original)
                        : rewrite(original, transform, fields, depth + 1);
                if (value == original || Arrays.equals(original, value)) continue;
                if (out == null) out = new ByteArrayOutputStream();
                out.write(bytes, copied, start - copied);
                var coded = CodedOutputStream.newInstance(out);
                coded.writeByteArray(fields[depth], value);
                coded.flush();
                copied = in.getTotalBytesRead();
            }
            if (out == null) return bytes;
            out.write(bytes, copied, bytes.length - copied);
            return out.toByteArray();
        } catch (IOException ex) { throw new IllegalArgumentException(ex); }
    }
}
