package app.morphe.extension.music.patches;

import android.view.View;
import android.support.v7.widget.RecyclerView;
import com.google.protobuf.MessageLite;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.WeakHashMap;
import app.morphe.extension.music.patches.components.SongMenuFilter;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/** Uses the native command's row and its live page owner; no last-menu, page-ID or player-ID cache. */
public final class PlaylistMenuContext {
    public interface Page {
        View patch_playlistPageRoot();
        String patch_playlistBrowseId();
    }
    public interface ListHost { void patch_refreshPlaylistRows(); }
    public interface Row {
        byte[] patch_playlistOriginalBytes();
        byte[] patch_playlistRenderedBytes();
        void patch_setPlaylistBytes(byte[] bytes);
    }
    private record Binding(WeakReference<Row> row, WeakReference<Page> page, WeakReference<RecyclerView> list) {}
    private static final WeakHashMap<View, WeakReference<Page>> pages = new WeakHashMap<>();
    // Native rows compare by proto value; bindings must instead follow exact object identity.
    private static final ArrayList<Binding> rows = new ArrayList<>();
    private static final String SENDER = "com.google.android.libraries.youtube.rendering.elements.sender_view";
    private static final String ITEM = "com.google.android.libraries.youtube.innertube.endpoint.tag";
    private static final int MENU_ENDPOINT = 98_150_882, MENU = 66_439_850;

    public static void attachPage(Page page) {
        View root = page.patch_playlistPageRoot();
        if (root != null) {
            synchronized (pages) { pages.put(root, new WeakReference<>(page)); }
        }
    }
    public static void detachPage(Page page) {
        synchronized (pages) { pages.entrySet().removeIf(e -> e.getValue().get() == page); }
        synchronized (rows) { rows.removeIf(b -> b.page().get() == null || b.page().get() == page); }
    }
    static Page pageOf(View sender) {
        synchronized (pages) {
            for (View view = sender; view != null; view = view.getParent() instanceof View p ? p : null) {
                var ref = pages.get(view);
                var page = ref == null ? null : ref.get();
                if (page != null && page.patch_playlistPageRoot() == view) return page;
            }
        }
        return null;
    }
    private static RecyclerView listOf(View sender) {
        for (View view = sender; view != null; view = view.getParent() instanceof View p ? p : null)
            if (view instanceof RecyclerView list) return list;
        return null;
    }

    public static String detailBrowseId(String playlistId) {
        return playlistId != null && PlaylistTagsProto.isPlaylistId(playlistId) ? "VL" + playlistId : null;
    }

    public static byte[] nativeShelfMenu(Object menu, View sender, Object row) {
        if (!PlaylistReplacement.enabled() || sender == null) return null;
        Page page = pageOf(sender);
        String browseId = page == null ? null : page.patch_playlistBrowseId();
        try {
            byte[] scoped = browseId == null ? null : PlaylistDisplay.scopeShelfMenu(
                    PlaylistTagsPatch.serialize(row), PlaylistTagsPatch.serialize(menu), browseId);
            Logger.printDebug(() -> "Manual replacement native-open: row=" + kind(row)
                    + " page=" + browseId + " scoped=" + (scoped != null));
            return scoped == null ? null : PlaylistReplacement.injectMenu(scoped);
        } catch (IllegalArgumentException malformed) { return null; }
    }

    public static void nativeMenuParseFailed() {
        Logger.printDebug(() -> "Manual replacement native-open: result=parse-failed");
    }

    private static String kind(Object value) { return value == null ? "absent" : value.getClass().getName(); }

    private static final int[][] MENU_PATHS = {{MENU_ENDPOINT, 1, MENU}, {169_495_254, MENU_ENDPOINT, 1, MENU}};

    private static String commandFields(byte[] bytes) {
        var input = com.google.protobuf.CodedInputStream.newInstance(bytes);
        StringBuilder fields = new StringBuilder();
        try {
            for (int count = 0; count < 12; count++) {
                int tag = input.readTag();
                if (tag == 0) break;
                if (fields.length() > 0) fields.append(',');
                fields.append(tag >>> 3);
                if (!input.skipField(tag)) break;
            }
        } catch (java.io.IOException invalid) { fields.append("/malformed"); }
        return fields.toString();
    }

    /** Called before the native resolver opens a menu or plays a tapped playlist row. */
    public static byte[] prepare(MessageLite command, Map<?, ?> context) {
        if (!PlaylistReplacement.enabled() || command == null) return null;
        byte[] fallback = null;
        try {
            byte[] bytes = command.toByteArray();
            if (bytes.length > 512 * 1024) {
                if (context != null && context.get(SENDER) instanceof View && context.get(ITEM) != null)
                    Logger.printDebug(() -> "Manual replacement row: result=oversized-command bytes=" + command.getSerializedSize());
                return null;
            }
            byte[] clean = bytes;
            for (int[] path : MENU_PATHS)
                clean = PlaylistDisplay.path(clean, PlaylistDisplay::unscopedMenu, path);
            fallback = clean == bytes ? null : clean;
            bytes = clean;
            var payload = new ProtoMessage(bytes);
            boolean menuCommand = !payload.messageField(MENU_ENDPOINT).isEmpty()
                    || !payload.messagePath(169_495_254, MENU_ENDPOINT).isEmpty();
            if (!menuCommand && payload.messageField(48_687_757).isEmpty()) {
                if (context != null && context.get(SENDER) instanceof View && context.get(ITEM) != null)
                    Logger.printDebug(() -> "Manual replacement row: result=unsupported-command fields=" + commandFields(command.toByteArray()));
                return fallback;
            }
            Object senderValue = context == null ? null : context.get(SENDER);
            if (!(senderValue instanceof View sender)) {
                if (menuCommand) Logger.printDebug(() -> "Manual replacement row: result=missing-sender context="
                        + kind(context) + " sender=" + kind(senderValue));
                return fallback;
            }
            Object nativeRow = context.get(ITEM);
            if (menuCommand) Logger.printDebug(() -> "Manual replacement resolver-open: sender="
                    + kind(sender) + " row=" + kind(nativeRow) + " bytes=" + command.getSerializedSize());
            Page page = pageOf(sender);
            if (!(nativeRow instanceof Row row) || page == null) {
                if (menuCommand) Logger.printDebug(() -> "Manual replacement row: result=excluded-origin row="
                        + (nativeRow == null ? "none" : nativeRow.getClass().getName()) + " page=" + (page != null));
                return fallback;
            }
            String browseId = page.patch_playlistBrowseId();
            byte[] original = row.patch_playlistOriginalBytes();
            var entry = PlaylistTagsProto.playlistRowEntry(original, browseId);
            if (entry == null) {
                if (menuCommand) Logger.printDebug(() -> "Manual replacement row: result=unresolved-row page=" + browseId
                        + " rowBytes=" + (original == null ? -1 : original.length));
                return fallback;
            }
            var choice = PlaylistReplacement.mappings.selection(entry);
            var painted = PlaylistTagsProto.playlistRowEntry(row.patch_playlistRenderedBytes(), browseId);
            for (int[] path : MENU_PATHS) {
                byte[] menu = new ProtoMessage(bytes).messagePath(path).serializedBytes();
                if (menu.length == 0) continue;
                String id = SongMenuFilter.findLikeButtonVideoId(menu);
                if (!PlaylistTagsProto.menuMatchesRow(entry, id, painted == null ? null : painted.video())) {
                    Logger.printDebug(() -> "Manual replacement row: result=header-mismatch entry=" + entry
                            + " headerId=" + id + " painted=" + painted);
                    return fallback;
                }
                bind(row, page, listOf(sender));
                String displayed = choice == null ? id : choice.target();
                var originalEntry = PlaylistTagsProto.withMenuOccurrence(entry, menu);
                byte[] result = choice == null ? PlaylistDisplay.markMenu(menu, originalEntry, displayed)
                        : PlaylistDisplay.replacementMenu(menu, originalEntry, choice);
                result = PlaylistDisplay.scopedMenu(result, originalEntry, displayed);
                final byte[] scoped = PlaylistReplacement.injectMenu(PlaylistDisplay.withOriginalTitle(result, PlaylistDisplay.playlistRowTitle(original, entry)));
                Logger.printDebug(() -> "Manual replacement row: entry=" + entry + " headerId=" + id + " page=matched");
                if (choice != null || painted != null && !entry.video().equals(painted.video()))
                    Utils.runOnMainThread(() -> refresh(entry));
                return PlaylistDisplay.path(bytes, ignored -> scoped, path);
            }
            if (menuCommand) Logger.printDebug(() -> "Manual replacement row: result=missing-menu-payload");
        } catch (RuntimeException malformed) {
            Logger.printDebug(() -> "Manual replacement row: result=invalid-context error="
                    + malformed.getClass().getSimpleName() + " message=" + malformed.getMessage());
        }
        return fallback;
    }

    private static void bind(Row row, Page page, RecyclerView list) {
        synchronized (rows) {
            rows.removeIf(b -> b.row().get() == null || b.row().get() == row);
            rows.add(new Binding(new WeakReference<>(row), new WeakReference<>(page), new WeakReference<>(list)));
        }
    }

    /** Re-render original native rows and notify their existing adapters after save/restore/toggle. */
    static void refresh(PlaylistTagsProto.Entry filter) {
        var adapters = new LinkedHashSet<RecyclerView>();
        ArrayList<Binding> snapshot;
        synchronized (rows) {
            rows.removeIf(b -> b.row().get() == null || b.page().get() == null || b.list().get() == null);
            snapshot = new ArrayList<>(rows);
        }
        for (var item : snapshot) {
            Row row = item.row().get();
            Page page = item.page().get();
            RecyclerView list = item.list().get();
            if (row == null || page == null || list == null || pageOf(list) != page) continue;
            try {
                byte[] original = row.patch_playlistOriginalBytes();
                var entry = PlaylistTagsProto.playlistRowEntry(original, page.patch_playlistBrowseId());
                if (entry == null || filter != null && !filter.video().equals(entry.video())) continue;
                byte[] rendered = PlaylistReplacement.enabled() ? PlaylistDisplay.elementForPlaylist(original, entry) : original;
                if (java.util.Arrays.equals(row.patch_playlistRenderedBytes(), rendered)) continue;
                row.patch_setPlaylistBytes(rendered);
                adapters.add(list);
                Logger.printDebug(() -> "Manual replacement UI: source=" + entry.video()
                        + " changed=" + !java.util.Arrays.equals(original, rendered));
            } catch (RuntimeException stale) { /* A recycled native row must not change another row. */ }
        }
        for (var list : adapters) list.post(() -> {
            if (list instanceof ListHost host) host.patch_refreshPlaylistRows();
        });
    }
}
