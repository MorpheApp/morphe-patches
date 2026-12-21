/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6279
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.*;
import static app.morphe.extension.music.patches.PlaylistDisplay.append;
import static app.morphe.extension.music.patches.PlaylistDisplay.without;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.music.patches.PlaylistTagsProto.Entry;
import app.morphe.extension.music.patches.ReplacementMappings.Selection;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.innertube.Menu.MenuText;
import app.morphe.extension.shared.innertube.Menu.MenuTextRun;

/**
 * Shows replaced tracks in the playlist shelf of a playlist page (rows that are not elements).
 */
public final class PlaylistShelfBinding {
    /**
     * Row renderer of the shelf.
     */
    public interface Item {
        @Nullable
        Object patch_shelfState();

        void patch_shelfState(@Nullable Object state);

        Object patch_parseShelf(byte[] bytes);
    }

    /**
     * Adapter item that wraps a row renderer.
     */
    public interface Wrapper {
        Object patch_shelfRow();

        Object patch_wrapShelf(Object row);
    }

    /**
     * Shelf controller that converts loaded rows to adapter items.
     */
    public interface Owner {
        @Nullable
        String patch_shelfPlaylist();

        List<Object> patch_shelfSources();

        List<Object> patch_shelfItems();

        void patch_updateShelf(int position, Object row);
    }

    private static final int MENU = 66_439_850;
    private static final int RENDERER_THUMBNAILS = 3;

    /**
     * Rendered copy of a row, kept by the original and its copy.
     */
    private static final class State {
        final Item original;
        final Entry entry;
        long version = -1;
        Object rendered;

        State(Item original, Entry entry) {
            this.original = original;
            this.entry = entry;
        }
    }

    private static final Map<Owner, Boolean> owners = new WeakHashMap<>();

    private PlaylistShelfBinding() {
    }

    @Nullable
    private static Item item(Object row) {
        Object nativeRow = row instanceof Wrapper wrapper ? wrapper.patch_shelfRow() : row;
        return nativeRow instanceof Item item ? item : null;
    }

    /**
     * @return The proto of a row as the server sent it, or null if it is not a row.
     */
    @Nullable
    static byte[] originalBytes(Object row) {
        Item item = item(row);
        if (item == null) return null;
        return PlaylistTagsPatch.serialize(item.patch_shelfState() instanceof State state ? state.original : item);
    }

    @Nullable
    static Entry entry(byte[] row, String browseId) {
        var proto = new ProtoMessage(row);
        Entry tap = PlaylistTagsProto.pageRowEntry(proto.messageField(SHELF_ITEM_TAP).serializedBytes(), browseId);
        return tap == null ? null : PlaylistTagsProto.withMenuOccurrence(tap,
                proto.messagePath(SHELF_ITEM_MENU, MENU).serializedBytes());
    }

    static String title(byte[] row) {
        return textRuns(new ProtoMessage(row).messageField(SHELF_ITEM_TITLE));
    }

    @Nullable
    private static State state(Item item, String playlist) {
        if (item.patch_shelfState() instanceof State state && state.entry.playlist().equals(playlist)) return state;
        byte[] bytes = PlaylistTagsPatch.serialize(item);
        Entry entry = bytes == null ? null : entry(bytes, "VL" + playlist);
        if (entry == null) return null;
        State state = new State(item, entry);
        item.patch_shelfState(state);
        return state;
    }

    private static Object prepare(Object row, @Nullable String playlist) {
        Item item = item(row);
        if (item == null || playlist == null) return row;
        // A row that was never rendered needs nothing while the patch is off.
        if (!ManualSongReplacementPatch.enabled() && item.patch_shelfState() == null) return row;
        try {
            State state = state(item, playlist);
            if (state == null) return row;

            long version = ManualSongReplacementPatch.enabled() ? ReplacementMappings.version : -2;
            if (state.version != version) {
                Selection selection = ManualSongReplacementPatch.enabled()
                        ? ReplacementMappings.selection(state.entry.video())
                        : null;
                Object rendered = state.original;
                if (selection != null) {
                    byte[] original = PlaylistTagsPatch.serialize(state.original);
                    rendered = state.original.patch_parseShelf(render(original, state.entry, selection));
                    ((Item) rendered).patch_shelfState(state);
                }
                state.rendered = rendered;
                state.version = version;
            }
            if (state.rendered == item) return row;
            return row instanceof Wrapper wrapper ? wrapper.patch_wrapShelf(state.rendered) : state.rendered;
        } catch (Exception ex) {
            Logger.printException(() -> "Could not render playlist shelf row", ex);
            return row;
        }
    }

    /**
     * Injection point.
     * Called with each batch of loaded rows, before they are added to the adapter.
     */
    public static List<Object> batch(List<Object> rows, @Nullable String playlist) {
        for (int i = 0, size = rows.size(); i < size; i++) {
            Object original = rows.get(i);
            Object rendered = prepare(original, playlist);
            if (rendered != original) rows.set(i, rendered);
        }
        return rows;
    }

    /**
     * Injection point.
     * Called when a shelf is created. Rows restored from the app cache skip the batch conversion.
     */
    public static void register(Owner owner) {
        synchronized (owners) {
            owners.put(owner, Boolean.TRUE);
        }
        ManualSongReplacementPatch.listenForToggle();
        // Called from the shelf constructor, so a failure must not crash it.
        try {
            refresh(owner, null);
        } catch (Exception ex) {
            Logger.printException(() -> "Could not refresh playlist shelf", ex);
        }
    }

    private static void refresh(Owner owner, @Nullable String source) {
        String playlist = owner.patch_shelfPlaylist();
        List<Object> sources = owner.patch_shelfSources();
        List<Object> items = owner.patch_shelfItems();
        for (int i = 0; i < items.size(); i++) {
            Object old = items.get(i);
            Item item = item(old);
            if (item == null || playlist == null) continue;
            State state = state(item, playlist);
            if (state == null || source != null && !source.equals(state.entry.video())) continue;
            Object rendered = prepare(old, playlist);
            if (rendered == old) continue;
            // Compare by identity, as duplicate tracks are equal.
            for (int j = 0; j < sources.size(); j++) {
                if (sources.get(j) == old) sources.set(j, rendered);
            }
            owner.patch_updateShelf(i, rendered);
        }
    }

    /**
     * Shows the rows of a source track again, or of all tracks if the source is null.
     */
    static void refresh(@Nullable String source) {
        PlaylistMenuContext.refresh(source);
        List<Owner> snapshot;
        synchronized (owners) {
            snapshot = new ArrayList<>(owners.keySet());
        }
        for (Owner owner : snapshot) {
            try {
                refresh(owner, source);
            } catch (Exception ex) {
                Logger.printException(() -> "Could not refresh playlist shelf", ex);
            }
        }
    }

    private static byte[] render(byte[] row, Entry source, Selection selection) {
        var original = new ProtoMessage(row);
        byte[] result = PlaylistDisplay.path(row,
                menu -> PlaylistDisplay.replacementMenu(menu, source, selection), SHELF_ITEM_MENU, MENU);

        var track = selection.track();
        result = append(without(result, SHELF_ITEM_TITLE), SHELF_ITEM_TITLE, text(track.title()));
        result = append(without(result, SHELF_ITEM_SUBTITLE), SHELF_ITEM_SUBTITLE, text(track.subtitle()));

        byte[] thumbnails = new ProtoMessage(selection.renderer()).messageField(RENDERER_THUMBNAILS).serializedBytes();
        byte[] image = original.messagePath(SHELF_ITEM_IMAGE, THUMBNAIL).serializedBytes();
        image = append(without(image, THUMBNAIL_CONTENTS), THUMBNAIL_CONTENTS, thumbnails);
        return append(without(result, SHELF_ITEM_IMAGE), SHELF_ITEM_IMAGE, append(new byte[0], THUMBNAIL, image));
    }

    private static byte[] text(String value) {
        return MenuText.newBuilder().addRuns(MenuTextRun.newBuilder().setText(value)).build().toByteArray();
    }
}
