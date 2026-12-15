/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5200
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.graphics.drawable.Drawable;
import android.view.Menu;
import android.view.MenuItem;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.youtube.patches.utils.PlaylistPageMenuItem;
import app.morphe.extension.youtube.patches.utils.SearchDialog;
import app.morphe.extension.youtube.patches.utils.SearchResultsSheet;
import app.morphe.extension.youtube.patches.utils.requests.PlaylistSearchRequest;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Adds a search button to the action bar of a playlist page, which searches only that playlist.
 * The results are shown in the same list as {@link ChannelSearchPatch}.
 */
@SuppressWarnings("unused")
public final class PlaylistSearchPatch {

    private static final int MENU_SEARCH_ID = ResourceUtils.getIdIdentifier("menu_search");

    /**
     * Playlist search item of the action bar menu.
     */
    private static final PlaylistPageMenuItem MENU_ITEM = new PlaylistPageMenuItem(
            (menuItem, playlistId) -> menuItem.setVisible(playlistId != null));

    /**
     * Injection point.
     * Called on main thread.
     */
    public static void setBrowseId(@Nullable String browseId) {
        try {
            if (!Settings.PLAYLIST_SEARCH.get()) {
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
     * Called after the menu of the action bar of a page is created. Only pages with a search item get
     * the playlist search item, and it is shown only while a playlist is open.
     */
    public static void addSearchMenuItem(Menu menu) {
        try {
            if (!Settings.PLAYLIST_SEARCH.get()) {
                return;
            }

            MenuItem searchItem = menu.findItem(MENU_SEARCH_ID);
            if (searchItem == null || MENU_ITEM.isAdded(menu)) {
                return;
            }

            Drawable icon = ResourceUtils.getDrawable("morphe_playlist_search_button");
            if (icon == null) {
                Logger.printException(() -> "addSearchMenuItem drawable not found");
                return;
            }
            icon.mutate().setTint(ThemeUtils.getAppForegroundColor());

            // Placed before the search item of YouTube.
            MenuItem menuItem = MENU_ITEM.add(menu, searchItem.getOrder() - 1,
                    str("morphe_playlist_search_hint"), PlaylistSearchPatch::showSearchDialog);
            menuItem.setIcon(icon);
            menuItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        } catch (Exception ex) {
            Logger.printException(() -> "addSearchMenuItem failure", ex);
        }
    }

    private static void showSearchDialog() {
        String playlistId = MENU_ITEM.getPlaylistId();
        Activity activity = Utils.getActivity();
        if (playlistId == null || activity == null) {
            return;
        }

        SearchDialog.show(activity, str("morphe_playlist_search_hint"),
                query -> search(activity, playlistId, query));
    }

    private static void search(Activity activity, String playlistId, String query) {
        Logger.printDebug(() -> "Searching playlist: " + playlistId + " for: " + query);

        SearchController controller = new SearchController(activity, playlistId, query);
        PlaylistSearchRequest.fetch(playlistId, query, AuthUtils.getRequestHeader(),
                controller::isCancelled, controller);
    }

    private static final class SearchController implements PlaylistSearchRequest.Callback {
        private final String playlistId;
        private final SearchResultsSheet sheet;
        private volatile boolean isCancelled;

        private SearchController(Activity activity, String playlistId, String query) {
            this.playlistId = playlistId;
            sheet = new SearchResultsSheet(activity, query, str("morphe_playlist_search_results"),
                    null, this::cancel);
        }

        private boolean isCancelled() {
            return isCancelled || !sheet.isShowing();
        }

        private void cancel() {
            isCancelled = true;
        }

        @Override
        public void onResults(@Nullable PlaylistSearchRequest.Results results, boolean isComplete) {
            Utils.runOnMainThreadNowOrLater(() -> {
                if (isCancelled()) {
                    return;
                }
                if (results == null) {
                    sheet.showState(str("morphe_playlist_search_failed"));
                    return;
                }
                sheet.setScopeName(results.playlistTitle);
                if (results.matches.isEmpty()) {
                    if (isComplete) {
                        sheet.showState(str("morphe_playlist_search_no_results"));
                    }
                    return;
                }
                // The rest of the playlist can still be searched.
                sheet.showVideos(results.matches, playlistId, !isComplete);
            });
        }
    }
}
