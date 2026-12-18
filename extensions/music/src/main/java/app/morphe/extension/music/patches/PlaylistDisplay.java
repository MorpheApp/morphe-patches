/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6279
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.*;
import static app.morphe.extension.shared.StringRef.str;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.CodedOutputStream;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.function.UnaryOperator;

import app.morphe.extension.music.patches.PlaylistTagsProto.Entry;
import app.morphe.extension.music.patches.ReplacementMappings.Selection;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.innertube.Menu.MenuIcon;
import app.morphe.extension.shared.innertube.Menu.MenuItem;
import app.morphe.extension.shared.innertube.Menu.MenuNavigationItemRenderer;
import app.morphe.extension.shared.innertube.Menu.MenuText;
import app.morphe.extension.shared.innertube.Menu.MenuTextRun;

/**
 * Shows replaced tracks of playlist pages, and adds the replace item to their menus.
 * Edits serialized protos and keeps all other fields as they are.
 */
public final class PlaylistDisplay {
    private static final int MAX_ROW_BYTES = 512 * 1024;

    // Path of the menu of an element row.
    private static final int INNERTUBE_COMMAND = 1;
    private static final int MENU_ENDPOINT = 98_150_882;
    private static final int MENU_CONTENT = 1;
    private static final int MENU = 66_439_850;
    private static final int IMAGE_CONTENT = 1;

    // Menu fields.
    private static final int MENU_ITEMS = 1;
    private static final int[] MENU_ITEM_RENDERERS = {66_441_108, 66_441_155, 77_258_115, 77_262_503};
    private static final int MENU_ITEM_COMMAND = 3;
    private static final int QUEUE_ADD_ENDPOINT = 163_162_354;
    private static final int QUEUE_ADD_POSITION = 2;
    private static final int QUEUE_POSITION_END = 2;

    private static final int RENDERER_MENU = 19;

    /**
     * Icon TRANSFER_SYNC, an arrow flip icon.
     */
    private static final int ICON_TYPE_TRANSFER_SYNC = 391;

    private PlaylistDisplay() {
    }

    /**
     * Injection point.
     * Called with the proto of every element before the app parses it.
     */
    public static byte[] element(byte[] bytes) {
        if (!ManualSongReplacementPatch.enabled() || bytes.length > MAX_ROW_BYTES
                || ReplacementMappings.isEmpty()) return bytes;
        try {
            return elementRows(bytes, row -> {
                var tap = new ProtoMessage(row).messageField(RESULT_TAP).serializedBytes();
                Entry entry = PlaylistTagsProto.menuEntry(tap, rowMenu(row));
                return entry == null ? row : renderRow(row, entry);
            });
        } catch (IllegalArgumentException ex) {
            Logger.printException(() -> "element failure", ex);
            return bytes;
        }
    }

    /**
     * @return The element with every row of the track rendered as its replacement, if it has one.
     */
    static byte[] renderElement(byte[] bytes, Entry entry) {
        return elementRows(bytes, row -> {
            var tap = new ProtoMessage(row).messageField(RESULT_TAP).serializedBytes();
            Entry rowEntry = PlaylistTagsProto.rowEntry(tap, entry.playlist());
            return rowEntry == null || !rowEntry.sameTrack(entry) ? row : renderRow(row, entry);
        });
    }

    private static byte[] elementRows(byte[] bytes, UnaryOperator<byte[]> transform) {
        byte[] result = path(bytes, transform,
                ELEMENT_TYPE, COMPONENT_TYPE, COMPONENT_MODEL, RESULT_ROWS, RESULT_ROWS_ITEMS);
        return path(result, transform,
                ELEMENT_TYPE, COMPONENT_TYPE, COMPONENT_MODEL, ROW_SHELF, ROW_SHELF_ITEMS);
    }

    private static byte[] rowMenu(byte[] row) {
        return new ProtoMessage(row).messagePath(RESULT_MENU, INNERTUBE_COMMAND, MENU_ENDPOINT, MENU_CONTENT, MENU)
                .serializedBytes();
    }

    private static byte[] renderRow(byte[] row, Entry entry) {
        Selection selection = ReplacementMappings.selection(entry.video());
        if (selection == null) return row;
        var track = selection.track();
        byte[] result = path(row, old -> utf8(track.title()), RESULT_TITLE);
        result = path(result, old -> utf8(track.subtitle()), RESULT_SUBTITLE);
        result = path(result, old -> utf8(track.artwork()), RESULT_IMAGE, IMAGE_CONTENT, 1, 1);
        Entry source = PlaylistTagsProto.withMenuOccurrence(entry, rowMenu(row));
        return path(result, menu -> replacementMenu(menu, source, selection),
                RESULT_MENU, INNERTUBE_COMMAND, MENU_ENDPOINT, MENU_CONTENT, MENU);
    }

    /**
     * @return The title of the row of a track in an element.
     */
    static String rowTitle(byte[] element, Entry entry) {
        String[] title = {""};
        elementRows(element, row -> {
            var message = new ProtoMessage(row);
            Entry rowEntry = PlaylistTagsProto.rowEntry(message.messageField(RESULT_TAP).serializedBytes(),
                    entry.playlist());
            if (rowEntry != null && rowEntry.sameTrack(entry)) title[0] = message.stringField(RESULT_TITLE);
            return row;
        });
        return title[0];
    }

    /**
     * The menu of a replaced track has all items of the replacement, such as Share and Like,
     * and the item that removes the source track from the playlist.
     */
    static byte[] replacementMenu(byte[] original, Entry source, Selection selection) {
        byte[] menu = new ProtoMessage(selection.renderer()).messagePath(RENDERER_MENU, MENU).serializedBytes();
        byte[] result = removeItems(menu);
        if (!source.occurrence().isEmpty()) {
            for (var item : new ProtoMessage(original).repeatedMessageField(MENU_ITEMS)) {
                if (PlaylistTagsProto.isRemoveAction(item, source)) {
                    result = append(result, MENU_ITEMS, item.serializedBytes());
                }
            }
        }
        return result;
    }

    /**
     * @param title Title of the source track, shown in the replace dialog.
     * @return The menu of a playlist track, with the replace item added below Add to queue.
     */
    static byte[] trackMenu(byte[] menu, Entry source, String title) {
        Selection selection = ReplacementMappings.selection(source.video());
        String displayed = selection == null ? source.video() : selection.target();
        if (!PlaylistTagsProto.menuAgreesWith(menu, source, displayed)) return menu;
        if (selection != null) {
            menu = replacementMenu(menu, PlaylistTagsProto.withMenuOccurrence(source, menu), selection);
        }

        try {
            var input = CodedInputStream.newInstance(menu);
            int anchor = -1;
            while (!input.isAtEnd()) {
                int tag = input.readTag();
                if (tag >>> 3 != MENU_ITEMS) {
                    if (!input.skipField(tag)) return menu;
                    continue;
                }
                var item = new ProtoMessage(input.readByteArray());
                if (anchor < 0 && isAddToQueue(item)) anchor = input.getTotalBytesRead();
            }
            if (anchor < 0) return menu;

            byte[] item = MenuItem.newBuilder().setMenuNavigationItemRenderer(MenuNavigationItemRenderer.newBuilder()
                    .setText(MenuText.newBuilder().addRuns(MenuTextRun.newBuilder().setText(str(selection == null
                            ? "morphe_music_replace_song" : "morphe_music_replace_song_edit"))))
                    .setIcon(MenuIcon.newBuilder().setIconType(ICON_TYPE_TRANSFER_SYNC))
                    .setMorpheReplaceSongVideoId(source.video())
                    .setMorpheReplaceSongTitle(title)
            ).build().toByteArray();
            byte[] result = append(Arrays.copyOf(menu, anchor), MENU_ITEMS, item);
            var output = new ByteArrayOutputStream(result.length + menu.length - anchor);
            output.write(result, 0, result.length);
            output.write(menu, anchor, menu.length - anchor);
            return output.toByteArray();
        } catch (IOException ex) {
            Logger.printException(() -> "trackMenu failure", ex);
            return menu;
        }
    }

    private static boolean isAddToQueue(ProtoMessage item) {
        for (int renderer : MENU_ITEM_RENDERERS) {
            if (item.messagePath(renderer, MENU_ITEM_COMMAND, QUEUE_ADD_ENDPOINT).varintField(QUEUE_ADD_POSITION)
                    == QUEUE_POSITION_END) return true;
        }
        return false;
    }

    /**
     * @return The menu without items that remove a track from a playlist.
     */
    private static byte[] removeItems(byte[] menu) {
        try {
            var input = CodedInputStream.newInstance(menu);
            var output = new ByteArrayOutputStream(menu.length);
            while (!input.isAtEnd()) {
                int start = input.getTotalBytesRead();
                int tag = input.readTag();
                boolean remove = tag >>> 3 == MENU_ITEMS
                        && PlaylistTagsProto.isRemoveAction(new ProtoMessage(input.readByteArray()));
                if (tag >>> 3 != MENU_ITEMS && !input.skipField(tag)) throw new IOException("Invalid menu");
                if (!remove) output.write(menu, start, input.getTotalBytesRead() - start);
            }
            return output.toByteArray();
        } catch (IOException ex) {
            throw new IllegalArgumentException(ex);
        }
    }

    static byte[] utf8(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * @return The message with all fields of the numbers removed.
     */
    static byte[] without(byte[] message, int... fieldNumbers) {
        try {
            var input = CodedInputStream.newInstance(message);
            var output = new ByteArrayOutputStream(message.length);
            while (!input.isAtEnd()) {
                int start = input.getTotalBytesRead();
                int fieldNumber = input.readTag() >>> 3;
                if (!input.skipField(input.getLastTag())) throw new IOException("Invalid field");
                boolean excluded = false;
                for (int number : fieldNumbers) excluded |= number == fieldNumber;
                if (!excluded) output.write(message, start, input.getTotalBytesRead() - start);
            }
            return output.toByteArray();
        } catch (IOException ex) {
            throw new IllegalArgumentException(ex);
        }
    }

    /**
     * @return The message with a length delimited field added at the end.
     */
    static byte[] append(byte[] message, int fieldNumber, byte[] value) {
        try {
            var output = new ByteArrayOutputStream(message.length + value.length + 10);
            output.write(message);
            var coded = CodedOutputStream.newInstance(output);
            coded.writeByteArray(fieldNumber, value);
            coded.flush();
            return output.toByteArray();
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /**
     * @return The message with the field at the path transformed, or the same array if nothing changed.
     */
    static byte[] path(byte[] message, UnaryOperator<byte[]> transform, int... fieldNumbers) {
        return rewrite(message, transform, fieldNumbers, 0);
    }

    private static byte[] rewrite(byte[] bytes, UnaryOperator<byte[]> transform, int[] fieldNumbers, int depth) {
        try {
            var input = CodedInputStream.newInstance(bytes);
            ByteArrayOutputStream output = null;
            int copied = 0;
            while (!input.isAtEnd()) {
                int start = input.getTotalBytesRead();
                int tag = input.readTag();
                if (tag != (fieldNumbers[depth] << 3 | 2)) {
                    if (!input.skipField(tag)) throw new IOException("Invalid field");
                    continue;
                }
                byte[] original = input.readByteArray();
                byte[] value = depth + 1 == fieldNumbers.length
                        ? transform.apply(original)
                        : rewrite(original, transform, fieldNumbers, depth + 1);
                if (value == original || Arrays.equals(original, value)) continue;

                if (output == null) output = new ByteArrayOutputStream(bytes.length);
                output.write(bytes, copied, start - copied);
                var coded = CodedOutputStream.newInstance(output);
                coded.writeByteArray(fieldNumbers[depth], value);
                coded.flush();
                copied = input.getTotalBytesRead();
            }
            if (output == null) return bytes;
            output.write(bytes, copied, bytes.length - copied);
            return output.toByteArray();
        } catch (IOException ex) {
            throw new IllegalArgumentException(ex);
        }
    }
}
