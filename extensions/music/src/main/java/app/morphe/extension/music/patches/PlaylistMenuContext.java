/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6279
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.support.v7.widget.RecyclerView;
import android.view.View;

import androidx.annotation.Nullable;

import com.google.protobuf.MessageLite;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.music.patches.PlaylistTagsProto.Entry;
import app.morphe.extension.music.patches.components.SongMenuFilter;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.ViewParents;

/**
 * Finds the playlist track of a menu from the row it was opened on and the playlist page of the row.
 */
public final class PlaylistMenuContext {
    /**
     * Playlist page fragment.
     */
    public interface Page {
        @Nullable
        View patch_playlistPageRoot();

        @Nullable
        String patch_playlistBrowseId();
    }

    /**
     * RecyclerView of a playlist page.
     */
    public interface ListHost {
        void patch_refreshPlaylistRows();
    }

    /**
     * Element row of a playlist page.
     */
    public interface Row {
        /**
         * @return The proto of the row as the server sent it.
         */
        byte[] patch_playlistOriginalBytes();

        /**
         * @return The proto the row shows.
         */
        byte[] patch_playlistRenderedBytes();

        void patch_setPlaylistBytes(byte[] bytes);
    }

    private record Binding(WeakReference<Row> row, WeakReference<Page> page, WeakReference<RecyclerView> list) {
    }

    // Context keys of a resolved command.
    private static final String SENDER_VIEW = "com.google.android.libraries.youtube.rendering.elements.sender_view";
    private static final String ENDPOINT_TAG = "com.google.android.libraries.youtube.innertube.endpoint.tag";

    private static final int MAX_COMMAND_BYTES = 512 * 1024;
    private static final int MENU_ENDPOINT = 98_150_882;
    private static final int MENU = 66_439_850;
    private static final int[][] MENU_PATHS = {{MENU_ENDPOINT, 1, MENU}, {169_495_254, MENU_ENDPOINT, 1, MENU}};

    private static final Map<View, WeakReference<Page>> pages = new WeakHashMap<>();
    /**
     * Rows of open menus, to show a saved replacement. Rows are compared by identity.
     */
    private static final List<Binding> rows = new ArrayList<>();

    private PlaylistMenuContext() {
    }

    /**
     * Injection point.
     */
    public static void attachPage(Page page) {
        View root = page.patch_playlistPageRoot();
        if (root == null) return;
        synchronized (pages) {
            pages.put(root, new WeakReference<>(page));
        }
    }

    /**
     * Injection point.
     */
    public static void detachPage(Page page) {
        synchronized (pages) {
            pages.values().removeIf(reference -> reference.get() == page);
        }
        synchronized (rows) {
            rows.removeIf(binding -> binding.page().get() == null || binding.page().get() == page);
        }
    }

    /**
     * Injection point.
     *
     * @return The browse ID of a playlist page.
     */
    @Nullable
    public static String detailBrowseId(@Nullable String playlistId) {
        return playlistId != null && PlaylistTagsProto.isPlaylistId(playlistId) ? "VL" + playlistId : null;
    }

    @Nullable
    private static Page pageOf(View view) {
        synchronized (pages) {
            for (View parent = view; parent != null; parent = ViewParents.parentOf(parent)) {
                var reference = pages.get(parent);
                Page page = reference == null ? null : reference.get();
                if (page != null && page.patch_playlistPageRoot() == parent) return page;
            }
        }
        return null;
    }

    @Nullable
    private static RecyclerView listOf(View view) {
        for (View parent = view; parent != null; parent = ViewParents.parentOf(parent)) {
            if (parent instanceof RecyclerView list) return list;
        }
        return null;
    }

    /**
     * @return If the menu is of the track or of its replacement.
     */
    private static boolean isMenuOf(byte[] menu, Entry entry) {
        String header = SongMenuFilter.findLikeButtonVideoId(menu);
        return header != null && (header.equals(entry.video()) || header.equals(ReplacementMappings.target(entry.video())));
    }

    /**
     * Injection point.
     * Called before the overflow button of a playlist shelf row opens its menu (9.44+).
     *
     * @return The menu to open instead, or null to open the original.
     */
    @Nullable
    public static byte[] nativeShelfMenu(Object menu, @Nullable View sender, Object row) {
        if (!ManualSongReplacementPatch.enabled() || sender == null) return null;
        try {
            Page page = pageOf(sender);
            String browseId = page == null ? null : page.patch_playlistBrowseId();
            if (browseId == null) return null;

            byte[] original = PlaylistShelfBinding.originalBytes(row);
            Entry entry = original == null ? null : PlaylistShelfBinding.entry(original, browseId);
            byte[] menuBytes = PlaylistTagsPatch.serialize(menu);
            if (entry == null || menuBytes == null || !isMenuOf(menuBytes, entry)) return null;

            byte[] result = PlaylistDisplay.trackMenu(menuBytes, entry, PlaylistShelfBinding.title(original));
            return result == menuBytes ? null : result;
        } catch (Exception ex) {
            Logger.printException(() -> "nativeShelfMenu failure", ex);
            return null;
        }
    }

    /**
     * Injection point.
     * Called before a command is resolved, such as the command that opens the menu of a row.
     *
     * @return The command to resolve instead, or null to resolve the original.
     */
    @Nullable
    public static byte[] prepare(@Nullable MessageLite command, @Nullable Map<?, ?> context) {
        if (!ManualSongReplacementPatch.enabled() || command == null || context == null) return null;
        try {
            if (!(context.get(SENDER_VIEW) instanceof View sender) || !(context.get(ENDPOINT_TAG) instanceof Row row)) {
                return null;
            }
            Page page = pageOf(sender);
            if (page == null) return null;

            byte[] bytes = command.toByteArray();
            if (bytes.length > MAX_COMMAND_BYTES) return null;
            byte[] original = row.patch_playlistOriginalBytes();
            Entry entry = PlaylistTagsProto.pageRowEntry(original, page.patch_playlistBrowseId());
            if (entry == null) return null;

            for (int[] path : MENU_PATHS) {
                byte[] menu = new ProtoMessage(bytes).messagePath(path).serializedBytes();
                if (menu.length == 0) continue;
                if (!isMenuOf(menu, entry)) return null;

                bind(row, page, listOf(sender));
                // A row parsed before its replacement was saved still shows the source track.
                if (ReplacementMappings.target(entry.video()) != null) {
                    Utils.runOnMainThread(() -> refresh(entry.video()));
                }
                byte[] result = PlaylistDisplay.trackMenu(menu, entry, PlaylistDisplay.rowTitle(original, entry));
                return result == menu ? null : PlaylistDisplay.path(bytes, ignored -> result, path);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "prepare failure", ex);
        }
        return null;
    }

    private static void bind(Row row, Page page, @Nullable RecyclerView list) {
        if (list == null) return;
        synchronized (rows) {
            rows.removeIf(binding -> binding.row().get() == null || binding.row().get() == row);
            rows.add(new Binding(new WeakReference<>(row), new WeakReference<>(page), new WeakReference<>(list)));
        }
    }

    /**
     * Renders the bound rows of a source track again, or of all tracks if the source is null.
     */
    static void refresh(@Nullable String source) {
        List<Binding> snapshot;
        synchronized (rows) {
            rows.removeIf(binding -> binding.row().get() == null || binding.page().get() == null
                    || binding.list().get() == null);
            snapshot = new ArrayList<>(rows);
        }

        Set<RecyclerView> changed = new LinkedHashSet<>();
        for (Binding binding : snapshot) {
            Row row = binding.row().get();
            Page page = binding.page().get();
            RecyclerView list = binding.list().get();
            if (row == null || page == null || list == null || pageOf(list) != page) continue;

            try {
                byte[] original = row.patch_playlistOriginalBytes();
                Entry entry = PlaylistTagsProto.pageRowEntry(original, page.patch_playlistBrowseId());
                if (entry == null || source != null && !source.equals(entry.video())) continue;

                byte[] rendered = ManualSongReplacementPatch.enabled()
                        ? PlaylistDisplay.renderElement(original, entry)
                        : original;
                if (Arrays.equals(row.patch_playlistRenderedBytes(), rendered)) continue;
                row.patch_setPlaylistBytes(rendered);
                changed.add(list);
            } catch (Exception ex) {
                Logger.printException(() -> "Could not render playlist row", ex);
            }
        }

        for (RecyclerView list : changed) {
            list.post(() -> ((ListHost) list).patch_refreshPlaylistRows());
        }
    }
}
