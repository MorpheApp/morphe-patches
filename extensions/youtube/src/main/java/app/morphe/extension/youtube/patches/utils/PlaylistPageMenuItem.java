/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils;

import android.view.Menu;
import android.view.MenuItem;
import android.view.View;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.function.BiConsumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.BooleanSetting;

/**
 * Item of the action bar menu of the pages that follows the page the user is on, such as an item
 * that is shown only while a playlist is open. Used only on the main thread.
 */
public final class PlaylistPageMenuItem {
    /**
     * Playlist pages use the playlist id with this prefix as their browse id.
     */
    private static final String PLAYLIST_BROWSE_ID_PREFIX = "VL";

    private final int itemId = View.generateViewId();
    private final BooleanSetting setting;
    private final BiConsumer<MenuItem, String> update;

    /**
     * Browse id of the page the user is on.
     */
    private String currentBrowseId = "";

    /**
     * Item of the action bar menu that was created last.
     */
    private WeakReference<MenuItem> itemRef = new WeakReference<>(null);

    /**
     * @param setting Setting that turns the item on.
     * @param update Updates the item for the playlist that is open, which is null if no playlist is open.
     */
    public PlaylistPageMenuItem(BooleanSetting setting, BiConsumer<MenuItem, String> update) {
        this.setting = setting;
        this.update = update;
    }

    /**
     * @param browseId The browse id of the page the user is on, or null if the page has none,
     *                 such as the search feed.
     */
    public void setBrowseId(@Nullable String browseId) {
        try {
            if (setting.get()) {
                currentBrowseId = browseId == null ? "" : browseId;
                update();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setBrowseId failure: " + setting.key, ex);
        }
    }

    /**
     * @return The id of the playlist that is open, or null if the page is not a playlist.
     */
    @Nullable
    public String getPlaylistId() {
        String browseId = currentBrowseId;
        if (browseId.length() > PLAYLIST_BROWSE_ID_PREFIX.length() && browseId.startsWith(PLAYLIST_BROWSE_ID_PREFIX)) {
            return browseId.substring(PLAYLIST_BROWSE_ID_PREFIX.length());
        }
        return null;
    }

    /**
     * @return If the menu already has the item, as the menu of a page can be created again.
     */
    public boolean isAdded(Menu menu) {
        return menu.findItem(itemId) != null;
    }

    public MenuItem add(Menu menu, int order, CharSequence title, Runnable onClick) {
        MenuItem item = menu.add(Menu.NONE, itemId, order, title);
        item.setOnMenuItemClickListener(menuItem -> {
            onClick.run();
            return true;
        });
        itemRef = new WeakReference<>(item);
        update();
        return item;
    }

    public void update() {
        MenuItem item = itemRef.get();
        if (item != null) {
            update.accept(item, getPlaylistId());
        }
    }
}
