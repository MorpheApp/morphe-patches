package app.morphe.extension.music.patches;

import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;
import app.morphe.extension.shared.innertube.Menu.MenuText;
import app.morphe.extension.shared.innertube.Menu.MenuTextRun;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.*;
import static app.morphe.extension.music.patches.PlaylistDisplay.path;
import static app.morphe.extension.music.patches.NativePlaylistReplacement.appendBytes;
import static app.morphe.extension.music.patches.NativePlaylistReplacement.without;

/** Transform native batches before adapter insertion. Native row lifetime owns the render cache. */
public final class PlaylistShelfBinding {
    public interface Item {
        Object patch_shelfState();
        void patch_shelfState(Object state);
        Object patch_parseShelf(byte[] bytes);
    }
    public interface Wrapper {
        Object patch_shelfRow();
        Object patch_wrapShelf(Object row);
    }
    public interface Owner {
        String patch_shelfPlaylist();
        List<Object> patch_shelfSources();
        List<Object> patch_shelfItems();
        void patch_updateShelf(int position, Object row);
    }
    private static final WeakHashMap<Owner, Boolean> owners = new WeakHashMap<>();
    private static final class State {
        final Item original;
        final PlaylistTagsProto.Entry entry;
        long revision = -1;
        boolean enabled;
        Object rendered;
        State(Item original, PlaylistTagsProto.Entry entry) { this.original = original; this.entry = entry; }
    }
    private static Item item(Object row) {
        Object nativeRow = row instanceof Wrapper wrapped ? wrapped.patch_shelfRow() : row;
        return nativeRow instanceof Item item ? item : null;
    }
    private static State state(Item item, String playlist) {
        if (playlist == null || !PlaylistTagsProto.isPlaylistId(playlist)) return null;
        if (item.patch_shelfState() instanceof State state && state.entry.playlist().equals(playlist)) return state;
        byte[] bytes = PlaylistTagsPatch.serialize(item);
        if (bytes == null) return null;
        var proto = new ProtoMessage(bytes);
        var entry = PlaylistDisplay.shelfEntry(proto, proto.messagePath(SHELF_ITEM_MENU, MENU).serializedBytes(), "VL" + playlist);
        if (entry == null) return null;
        State state = new State(item, entry);
        item.patch_shelfState(state);
        return state;
    }
    static Object prepare(Object row, String playlist) {
        Item nativeRow = item(row);
        if (nativeRow == null || playlist == null || !PlaylistTagsProto.isPlaylistId(playlist)) return row;
        if (!PlaylistReplacement.enabled() && nativeRow.patch_shelfState() == null) return row;
        try {
            State state = state(nativeRow, playlist);
            if (state == null) return row;
            boolean enabled = PlaylistReplacement.enabled();
            long revision = PlaylistReplacement.mappings.version;
            if (state.rendered == null || state.revision != revision || state.enabled != enabled) {
                var choice = enabled ? PlaylistReplacement.mappings.selection(state.entry) : null;
                Object rendered = state.original;
                if (choice != null) {
                    byte[] original = PlaylistTagsPatch.serialize(state.original);
                    rendered = state.original.patch_parseShelf(render(original, state.entry, choice));
                    if (!(rendered instanceof Item changed)) return row;
                    changed.patch_shelfState(state);
                }
                state.rendered = rendered;
                state.revision = revision;
                state.enabled = enabled;
            }
            if (state.rendered == nativeRow) return row;
            return row instanceof Wrapper wrapped ? wrapped.patch_wrapShelf(state.rendered) : state.rendered;
        } catch (Exception malformed) {
            app.morphe.extension.shared.Logger.printException(() -> "Could not prepare playlist replacement row", malformed);
            return row;
        }
    }
    /** The supplied list contains only this freshly loaded native batch, not previous pages. */
    public static List<Object> batch(List<Object> rows, String playlist) {
        for (int i = 0; i < rows.size(); i++) {
            Object original = rows.get(i), rendered = prepare(original, playlist);
            if (rendered != original) rows.set(i, rendered);
        }
        return rows;
    }
    public static void register(Owner owner) {
        owners.put(owner, Boolean.TRUE);
        PlaylistReplacement.listenForToggle();
        refreshOwner(owner, null); // Native cached models bypass the fresh-batch converter.
    }
    private static void refreshOwner(Owner owner, PlaylistTagsProto.Entry filter) {
        String playlist = owner.patch_shelfPlaylist();
        List<Object> sources = owner.patch_shelfSources(), rows = owner.patch_shelfItems();
        for (int i = 0; i < rows.size(); i++) {
            Object old = rows.get(i);
            Item item = item(old);
            if (item == null) continue;
            State state = state(item, playlist);
            if (state == null || filter != null && !filter.video().equals(state.entry.video())) continue;
            Object rendered = prepare(old, playlist);
            if (rendered == old) continue;
            // Match object identity: duplicate video IDs remain separate native occurrences.
            for (int j = 0; j < sources.size(); j++) if (sources.get(j) == old) sources.set(j, rendered);
            owner.patch_updateShelf(i, rendered); // Native item-change notification, no holder rebinding.
        }
    }
    static void refresh(PlaylistTagsProto.Entry entry, String target) {
        if (target != null && (entry == null || !target.equals(PlaylistReplacement.mappings.get(entry)))) return;
        PlaylistMenuContext.refresh(entry);
        for (Owner owner : new ArrayList<>(owners.keySet())) refreshOwner(owner, entry);
    }

    static byte[] render(byte[] bytes, PlaylistTagsProto.Entry entry, PlaylistMappings.Selection selection) {
        var row = new ProtoMessage(bytes);
        String title = textRuns(row.messageField(SHELF_ITEM_TITLE));
        byte[] result = bytes;
        result = path(result, m -> PlaylistDisplay.withOriginalTitle(PlaylistDisplay.replacementMenu(m, entry, selection), title),
                SHELF_ITEM_MENU, MENU);
        var track = selection.track();
        result = appendBytes(without(result, SHELF_ITEM_TITLE), SHELF_ITEM_TITLE, text(track.title()));
        byte[] subtitle = text(track.subtitle());
        result = appendBytes(without(result, SHELF_ITEM_SUBTITLE),
                SHELF_ITEM_SUBTITLE, subtitle);
        byte[] thumbnails = new ProtoMessage(selection.renderer()).messageField(3).serializedBytes();
        if (thumbnails.length == 0) {
            // Older saved choices can carry the target cover only in their persisted metadata.
            byte[] url = track.artwork().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            thumbnails = appendBytes(new byte[0], 1, appendBytes(new byte[0], 1, url));
        }
        byte[] imageRenderer = row.messagePath(SHELF_ITEM_IMAGE, THUMBNAIL).serializedBytes();
        imageRenderer = appendBytes(without(imageRenderer, THUMBNAIL_CONTENTS), THUMBNAIL_CONTENTS, thumbnails);
        return appendBytes(without(result, SHELF_ITEM_IMAGE), SHELF_ITEM_IMAGE,
                appendBytes(new byte[0], THUMBNAIL, imageRenderer));
    }

    private static byte[] text(String value) {
        return MenuText.newBuilder().addRuns(MenuTextRun.newBuilder().setText(value)).build().toByteArray();
    }

}
