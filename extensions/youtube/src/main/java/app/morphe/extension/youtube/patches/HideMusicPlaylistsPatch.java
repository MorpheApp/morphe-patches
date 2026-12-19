/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6056
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.view.Menu;
import android.view.MenuItem;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.utils.PlaylistPageMenuItem;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Music playlists are the playlists the user marks as music playlists, in the settings or with the
 * menu of a playlist page, and the playlists whose name contains one of the words of a setting.
 * They are hidden from the Save to playlist menu by
 * {@link app.morphe.extension.youtube.patches.components.MusicPlaylistsFilter}.
 */
@SuppressWarnings("unused")
public final class HideMusicPlaylistsPatch {

    /**
     * Separator of the words and of the ids in their settings.
     */
    private static final String LINE_SEPARATOR = "\n";

    /**
     * Item of the action bar menu that marks the playlist that is open.
     */
    private static final PlaylistPageMenuItem MENU_ITEM = new PlaylistPageMenuItem((menuItem, playlistId) -> {
        menuItem.setVisible(playlistId != null);
        if (playlistId != null) {
            menuItem.setTitle(str(getMarkedIds().contains(playlistId)
                    ? "morphe_music_playlist_unmark"
                    : "morphe_music_playlist_mark"));
        }
    });

    /**
     * Value of {@link Settings#MUSIC_PLAYLIST_WORDS} that {@link #words} was made from.
     */
    @Nullable
    private static String wordsSetting;
    private static List<String> words = Collections.emptyList();

    /**
     * Value of {@link Settings#MUSIC_PLAYLIST_IDS} that {@link #markedIds} was made from.
     */
    @Nullable
    private static String idsSetting;
    private static Set<String> markedIds = Collections.emptySet();

    /**
     * @return If the name of the playlist contains one of the words of music playlists. Used on any thread.
     */
    public static synchronized boolean hasMusicPlaylistWord(String name) {
        String nameLowerCase = name.toLowerCase(Locale.ROOT);
        for (String word : getWords()) {
            if (nameLowerCase.contains(word)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return The ids of the marked playlists. Used on any thread.
     */
    public static synchronized Set<String> getMarkedIds() {
        String setting = Settings.MUSIC_PLAYLIST_IDS.get();
        if (!setting.equals(idsSetting)) {
            Set<String> ids = new LinkedHashSet<>();
            for (String id : setting.split(LINE_SEPARATOR)) {
                id = id.trim();
                if (!id.isEmpty()) {
                    ids.add(id);
                }
            }
            idsSetting = setting;
            markedIds = Collections.unmodifiableSet(ids);
        }
        return markedIds;
    }

    public static synchronized void setMarkedIds(Collection<String> ids) {
        Settings.MUSIC_PLAYLIST_IDS.save(String.join(LINE_SEPARATOR, ids));
    }

    private static List<String> getWords() {
        String setting = Settings.MUSIC_PLAYLIST_WORDS.get();
        if (!setting.equals(wordsSetting)) {
            List<String> list = new ArrayList<>();
            for (String word : setting.split(LINE_SEPARATOR)) {
                word = word.trim().toLowerCase(Locale.ROOT);
                if (!word.isEmpty()) {
                    list.add(word);
                }
            }
            wordsSetting = setting;
            words = list;
        }
        return words;
    }

    /**
     * Injection point.
     * Called on main thread.
     */
    public static void setBrowseId(@Nullable String browseId) {
        try {
            if (!Settings.HIDE_MUSIC_PLAYLISTS.get()) {
                return;
            }
            MENU_ITEM.setBrowseId(browseId);
        } catch (Exception ex) {
            Logger.printException(() -> "setBrowseId failure", ex);
        }
    }

    /**
     * Injection point.
     * The search feed is not a browse page, and returning to it from a playlist sets no browse id.
     */
    public static void clearBrowseId() {
        setBrowseId(null);
    }

    /**
     * Injection point.
     * Called after the menu of the action bar of a page is created. The item is shown only while a playlist is open.
     */
    public static void addMenuItem(Menu menu) {
        try {
            if (!Settings.HIDE_MUSIC_PLAYLISTS.get() || MENU_ITEM.isAdded(menu)) {
                return;
            }

            MenuItem menuItem = MENU_ITEM.add(menu, Menu.NONE, str("morphe_music_playlist_mark"),
                    HideMusicPlaylistsPatch::toggleCurrentPlaylist);
            menuItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        } catch (Exception ex) {
            Logger.printException(() -> "addMenuItem failure", ex);
        }
    }

    private static void toggleCurrentPlaylist() {
        String playlistId = MENU_ITEM.getPlaylistId();
        if (playlistId == null) {
            return;
        }
        Set<String> ids = new LinkedHashSet<>(getMarkedIds());
        final boolean marked = !ids.remove(playlistId);
        if (marked) {
            ids.add(playlistId);
        }
        setMarkedIds(ids);
        MENU_ITEM.update();
        Utils.showToastShort(str(marked ? "morphe_music_playlist_marked" : "morphe_music_playlist_unmarked"));
    }
}
