/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.components;

import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import app.morphe.extension.music.patches.smartdownloads.sync.SmartSyncManager;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.components.BufferAsciiStrings;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.patches.components.Filter;
import app.morphe.extension.shared.patches.components.StringFilterGroup;

@SuppressWarnings("unused")
public final class LayoutComponentsFilter extends Filter {

    private static final String LIST_ITEM_EXTRA_DETAILS_PATH = "music_list_item_extra_details.e";
    private static final String TIMED_LYRICS_IDENTIFIER = "timed_lyrics";
    private static final String TOGGLE_BUTTON_PATH = "toggle_button.e";
    private static final String LIKED_MUSIC_BROWSE_ID = "VLLM";
    private static final String EPISODES_FOR_LATER_BROWSE_ID = "VLSE";
    /**
     * Browse id prefix of a channel. Artist pages are channels.
     */
    private static final String ARTIST_BROWSE_ID_PREFIX = "UC";

    /**
     * Resource id of the search box, resolved on first use.
     */
    private static int searchEditTextId;

    /**
     * Resource id of the button that collapses the player, resolved on first use.
     */
    private static int collapseButtonId;

    private final StringFilterGroup downloadButton;
    private final StringFilterGroup lyricsShareButton;
    private final StringFilterGroup lyricsTranslateButton;

    public LayoutComponentsFilter() {
        StringFilterGroup askForMusicShelf = new StringFilterGroup(
                Settings.HIDE_ASK_FOR_MUSIC_SHELF,
                "music_suggestion_card_carousel.e"
        );

        // Download button under the description of a podcast episode in episode lists.
        downloadButton = new StringFilterGroup(
                Settings.HIDE_DOWNLOAD_BUTTON_IN_PODCAST,
                "music_download_button.e"
        );

        StringFilterGroup exploreShelf = new StringFilterGroup(
                Settings.HIDE_EXPLORE_SHELF,
                "entry_point_button_shelf.e"
        );

        StringFilterGroup gridShelves = new StringFilterGroup(
                Settings.HIDE_GRID_SHELVES,
                "music_grid_item_carousel.e"
        );

        StringFilterGroup horizontalShelves = new StringFilterGroup(
                Settings.HIDE_HORIZONTAL_SHELVES,
                "music_horizontal_shelf.e"
        );

        StringFilterGroup listShelves = new StringFilterGroup(
                Settings.HIDE_LIST_SHELVES,
                "music_list_item_carousel.e"
        );

        // Lyrics engagement panel chips. Share is a plain `button.e`; Translate is a
        // `toggle_button.e`. The `identifier` check in isFiltered scopes both callbacks
        // to the timed-lyrics container so unrelated buttons elsewhere are unaffected.
        lyricsShareButton = new StringFilterGroup(
                Settings.HIDE_LYRICS_SHARE_BUTTON,
                "button.e"
        );

        lyricsTranslateButton = new StringFilterGroup(
                Settings.HIDE_LYRICS_TRANSLATE_BUTTON,
                TOGGLE_BUTTON_PATH
        );

        StringFilterGroup newFromShelf = new StringFilterGroup(
                Settings.HIDE_NEW_FROM_SHELF,
                "music_action_card_shelf.e"
        );

        StringFilterGroup playlistShelves = new StringFilterGroup(
                Settings.HIDE_PLAYLIST_SHELVES,
                "music_container_card_shelf.e"
        );

        StringFilterGroup speedDialShelf = new StringFilterGroup(
                Settings.HIDE_SPEED_DIAL_SHELF,
                "music_speed_dial_shelf.e"
        );

        StringFilterGroup yourDownloadsShelf = new StringFilterGroup(
                Settings.HIDE_YOUR_DOWNLOADS_SHELF,
                "music_downloads_shelf.e"
        );

        addPathCallbacks(
                askForMusicShelf,
                downloadButton,
                exploreShelf,
                gridShelves,
                horizontalShelves,
                listShelves,
                lyricsShareButton,
                lyricsTranslateButton,
                newFromShelf,
                playlistShelves,
                speedDialShelf,
                yourDownloadsShelf
        );
    }

    @Override
    public boolean isFiltered(ContextInterface contextInterface,
                              String identifier,
                              String accessibility,
                              CharSequence path,
                              byte[] buffer,
                              BufferAsciiStrings asciiStrings,
                              StringFilterGroup matchedGroup,
                              FilterContentType contentType,
                              int contentIndex) {
        if (matchedGroup == downloadButton) {
            return Utils.contains(path, LIST_ITEM_EXTRA_DETAILS_PATH);
        }

        if (matchedGroup == lyricsShareButton || matchedGroup == lyricsTranslateButton) {
            if (!identifier.contains(TIMED_LYRICS_IDENTIFIER)) {
                return false;
            }

            if (matchedGroup == lyricsShareButton) {
                // `button.e` also matches `toggle_button.e` - let the translation callback own that path.
                return !Utils.contains(path, TOGGLE_BUTTON_PATH);
            }

            return true;
        }

        return true;
    }

    /**
     * Injection point.
     */
    public static void hideAudioVideoToggle(View view) {
        Utils.hideViewBy0dpUnderCondition(Settings.HIDE_AUDIO_VIDEO_TOGGLE, view);
    }

    /**
     * Injection point.
     */
    public static void hideFilterBar(View view) {
        Utils.hideViewBy0dpUnderCondition(Settings.HIDE_FILTER_BAR, view);
    }

    /**
     * Injection point.
     */
    public static int getFilterBarHeight(int height) {
        return Settings.HIDE_FILTER_BAR.get() ? 0 : height;
    }

    /**
     * Injection point.
     * Called when the bottom connection status bar ("No connection", "Back online") is inflated.
     */
    public static void hideNoConnectionBar(View view) {
        Utils.hideViewUnderCondition(Settings.HIDE_NO_CONNECTION_BAR, view);
    }

    /**
     * Injection point.
     *
     * @return If the offline "No connection" prompt should not be shown.
     */
    public static boolean hideOfflineMealbar() {
        return Settings.HIDE_NO_CONNECTION_BAR.get();
    }

    /**
     * Injection point.
     */
    public static void hideNewButton(View view) {
        Utils.hideViewByRemovingFromParentUnderCondition(Settings.HIDE_NEW_BUTTON, view);
    }

    /**
     * @return If any of the options that hide Library items is on.
     */
    public static boolean isHideLibraryItemsEnabled() {
        return Settings.HIDE_LIBRARY_ARTISTS.get()
                || Settings.HIDE_LIBRARY_EPISODES_FOR_LATER.get()
                || Settings.HIDE_LIBRARY_LIKED_MUSIC.get()
                || SmartSyncManager.isHidingPlaylist();
    }

    /**
     * Called by the Library item filter of {@link app.morphe.extension.music.patches.PlaylistTagsPatch}.
     *
     * @param browseId The browse id of a Library list or grid item, or null if it has none.
     * @return If the item should be hidden.
     */
    public static boolean hideLibraryItem(@Nullable String browseId) {
        if (browseId == null) return false;

        final boolean hide = switch (browseId) {
            case EPISODES_FOR_LATER_BROWSE_ID -> Settings.HIDE_LIBRARY_EPISODES_FOR_LATER.get();
            case LIKED_MUSIC_BROWSE_ID -> Settings.HIDE_LIBRARY_LIKED_MUSIC.get();
            default -> browseId.startsWith(ARTIST_BROWSE_ID_PREFIX)
                    ? Settings.HIDE_LIBRARY_ARTISTS.get()
                    : SmartSyncManager.isHiddenPlaylist(browseId);
        };
        if (hide) {
            Logger.printDebug(() -> "Hiding Library item: " + browseId);
        }
        return hide;
    }

    /**
     * Injection point.
     */
    public static void hideFloatingPlayButton(View view) {
        Utils.hideViewByRemovingFromParentUnderCondition(Settings.HIDE_FLOATING_PLAY_BUTTON, view);
    }

    /**
     * Injection point.
     *
     * @param view The collapse button, or a view that contains it.
     */
    public static void hideCollapseArrow(View view) {
        if (!Settings.HIDE_PLAYER_ARROWS.get()) return;

        try {
            if (collapseButtonId == 0) {
                collapseButtonId = ResourceUtils.getIdIdentifier("player_collapse_button");
            }
            // Only the image is hidden, so the button still takes taps and keeps its place.
            if (view.findViewById(collapseButtonId) instanceof ImageView button) {
                button.setImageAlpha(0);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hideCollapseArrow failure", ex);
        }
    }

    /**
     * Injection point.
     *
     * @return If the arrow next to the song title should not be added.
     */
    public static boolean hideTitleArrow() {
        return Settings.HIDE_PLAYER_ARROWS.get();
    }

    /**
     * Injection point.
     */
    public static void hideRepeatButton(View view) {
        Utils.hideViewBy0dpUnderCondition(Settings.HIDE_REPEAT_BUTTON, view);
    }

    /**
     * Injection point.
     */
    public static void hideShuffleButton(View view) {
        Utils.hideViewBy0dpUnderCondition(Settings.HIDE_SHUFFLE_BUTTON, view);
    }

    /**
     * Injection point.
     * Called before the search suggestions response is shown.
     *
     * @param suggestionsList The search suggestions list.
     * @return If shelves that only hold suggested searches ('You may also like') should be removed.
     */
    public static boolean hideYouMayAlsoLikeSection(@Nullable View suggestionsList) {
        if (!Settings.HIDE_YOU_MAY_ALSO_LIKE_SECTION.get()) {
            return false;
        }

        try {
            // The section is only shown before a query is typed.
            // Suggestions for a typed query are never changed.
            if (suggestionsList != null) {
                if (searchEditTextId == 0) {
                    searchEditTextId = ResourceUtils.getIdentifier(ResourceType.ID, "search_edit_text");
                }

                View searchEditText = suggestionsList.getRootView().findViewById(searchEditTextId);
                if (searchEditText instanceof TextView textView) {
                    CharSequence query = textView.getText();
                    return Utils.isEmpty(textView.getText());
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hideYouMayAlsoLikeSection failure", ex);
        }

        return true;
    }
}
