/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3852
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.BROWSE;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.BROWSE_ID;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.COMPONENT_MODEL;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.COMPONENT_TYPE;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.ELEMENT;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.ELEMENT_TYPE;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.IMAGE_CONTENT;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.INNERTUBE_COMMAND;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.ITEM_SECTION;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.ITEM_SECTION_CONTENTS;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.MENU;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.MENU_CONTENT;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.MENU_ENDPOINT;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.MUSIC_SHELF;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.MUSIC_SHELF_CONTENTS;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.NEW_ELEMENT;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.PLAYLIST_BROWSE_ID_PREFIX;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.RADIO_PLAYLIST_PREFIX;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.RESULT_IMAGE;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.RESULT_MENU;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.RESULT_ROWS;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.RESULT_ROWS_ITEMS;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.RESULT_SUBTITLE;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.RESULT_TAP;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.RESULT_TITLE;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.SECTION_LIST_CONTENTS;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.SHELF_ITEM;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.SHELF_ITEM_IMAGE;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.SHELF_ITEM_MENU;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.SHELF_ITEM_SUBTITLE;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.SHELF_ITEM_TAP;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.SHELF_ITEM_TITLE;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.TEXT_CONTENT;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.THUMBNAIL;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.THUMBNAIL_CONTENTS;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.TOP_RESULT;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.TOP_RESULT_CONTENT;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.TOP_RESULT_MENU;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.TOP_RESULT_PRIMARY;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.TOP_RESULT_RELATED;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.TOP_RESULT_TAP;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.WATCH;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.artwork;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.episodeSubtitle;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.isPlayable;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.menuPlayCommand;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.menuSubtitle;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.playCommand;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.textRuns;
import static app.morphe.extension.music.patches.AndroidAutoBrowseResponseParser.watchPlaylistId;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.shared.innertube.BrowseResponseOuterClass.PageContents;
import app.morphe.extension.shared.innertube.BrowseResponseOuterClass.TabRenderer;

/**
 * Reads YouTube Music's search results for the car's search box and for playback by voice.
 */
@SuppressWarnings("unused")
final class AndroidAutoSearchResponseParser {
    private static final String CATALOG_TAB_ID = "music_search_catalog";
    private static final String UPLOADS_TAB_ID = "music_search_upload";

    private static final int COMPACT_RESULT_GROUP = 1_297;
    private static final int COMPACT_RESULT_CONTENT = 1;
    private static final int COMPACT_RESULT_HEADER = 1;
    private static final int COMPACT_RESULT_ROWS = 2;

    private static final int TOP_RESULT_ITEMS = 9;
    private static final int TOP_RESULT_MAIN_ITEM = 1;
    private static final int TOP_RESULT_RELATED_ROW = 2;

    private static final int BROWSE_SUPPORTED_CONFIG = 6;
    private static final int BROWSE_MUSIC_CONFIG = 172_183_029;
    private static final int MUSIC_PAGE_TYPE = 1;
    private static final int PAGE_TYPE_PROFILE = 5;

    private static final int WATCH_SUPPORTED_CONFIG = 136_656_028;
    private static final int WATCH_MUSIC_CONFIG = 136_657_325;
    private static final int MUSIC_VIDEO_TYPE = 2;
    private static final int VIDEO_TYPE_OFFICIAL_MUSIC_VIDEO = 2;
    private static final int VIDEO_TYPE_USER_GENERATED = 3;
    private static final int VIDEO_TYPE_UPLOADED_TRACK = 6;

    /**
     * Artist menu playlist IDs start with RDEM for "Start mix" and RDAO for "Shuffle play".
     */
    private static final String ARTIST_RADIO_PREFIX = "RDEM";

    enum ResultCategory {
        TOP_RESULT("search_shelf_top_result_title"),
        SONGS("library_songs_shelf_title"),
        ALBUMS("library_albums_shelf_title"),
        ARTISTS("library_artists_shelf_title"),
        PLAYLISTS("library_playlists_shelf_title"),
        VIDEOS("morphe_videos"),
        PODCASTS("offline_podcasts_shelf_title"),
        EPISODES("library_episodes_shelf_title"),
        UPLOADED_SONGS("morphe_music_android_auto_uploaded_songs"),
        UPLOADED_ALBUMS("morphe_music_android_auto_uploaded_albums"),
        UPLOADED_ARTISTS("morphe_music_android_auto_uploaded_artists"),
        OTHER("morphe_music_android_auto_other_results");

        final String titleResource;
        ResultCategory(String titleResource) { this.titleResource = titleResource; }
    }

    /**
     * "Top result" is a heading. Keep the media type for requests like "play the album".
     */
    record SearchResult(String title, String subtitle, String artworkUrl, byte[] playCommandBytes,
                        boolean preservePlaybackCommand, ResultCategory category, boolean topResult,
                        ProtoMessage artistMenu) {
        /**
         * @return If {@link #mediaId()} has an ID to play this result with.
         */
        boolean isPlayable() {
            return AndroidAutoBrowseResponseParser.isPlayable(playCommandBytes);
        }

        @Nullable
        String mediaId() {
            return AndroidAutoPatch.playbackMediaId(playCommandBytes, preservePlaybackCommand);
        }

        @Nullable
        String artistRadioMediaId() {
            var radioCommand = menuPlayCommand(artistMenu,
                    command -> watchPlaylistId(command).startsWith(ARTIST_RADIO_PREFIX));
            if (radioCommand.isEmpty()) return null;
            return AndroidAutoPatch.playbackMediaId(radioCommand.serializedBytes(), true);
        }

        /**
         * A personal mix and public playlists can share the same title.
         */
        boolean isMix() {
            return category == ResultCategory.PLAYLISTS
                    && watchPlaylistId(new ProtoMessage(playCommandBytes)).startsWith(RADIO_PLAYLIST_PREFIX);
        }

        ResultCategory displayHeading() {
            return topResult ? ResultCategory.TOP_RESULT : category;
        }
    }

    static List<SearchResult> parseSearchResults(PageContents contents, boolean uploaded) {
        if (hasNoContents(contents)) {
            String requestedTabId = uploaded ? UPLOADS_TAB_ID : CATALOG_TAB_ID;
            boolean hasCatalogTab = false;
            boolean hasUploadsTab = false;
            TabRenderer resultsTab = null;
            for (var wrapper : contents.getTabbedSearchResultsRenderer().getTabsList()) {
                var tab = wrapper.getTabRenderer();
                String id = tab.getTabIdentifier();
                hasCatalogTab |= CATALOG_TAB_ID.equals(id);
                hasUploadsTab |= UPLOADS_TAB_ID.equals(id);
                if (!id.isEmpty() && !requestedTabId.equals(id)) continue;
                if (hasNoContents(tab.getContent())) continue;
                // Without tab IDs, prefer the selected tab.
                if (resultsTab == null || (tab.getSelected() && !resultsTab.getSelected())) {
                    resultsTab = tab;
                }
            }
            // Accounts without uploads omit that tab from an otherwise valid search response.
            if (uploaded && hasCatalogTab && !hasUploadsTab) return Collections.emptyList();
            if (resultsTab == null) throw new IllegalArgumentException("Unrecognized search contents");
            contents = resultsTab.getContent();
        }
        // YouTube Music sends a message when there are no matches.
        if (contents.hasMessageRenderer()) return Collections.emptyList();
        return readResultGroups(new ProtoMessage(contents.getSectionListRenderer().toByteArray()));
    }

    private static boolean hasNoContents(PageContents contents) {
        return !contents.hasSectionListRenderer() && !contents.hasMessageRenderer();
    }

    static String uploadedSearchParams(PageContents contents) {
        for (var wrapper : contents.getTabbedSearchResultsRenderer().getTabsList()) {
            var tab = wrapper.getTabRenderer();
            if (UPLOADS_TAB_ID.equals(tab.getTabIdentifier())) return tab.getEndpoint().getSearchEndpoint().getParams();
        }
        return "";
    }

    private static List<SearchResult> readResultGroups(ProtoMessage sectionList) {
        List<SearchResult> results = new ArrayList<>();
        for (ProtoMessage group : sectionList.repeatedMessageField(SECTION_LIST_CONTENTS)) {
            for (ProtoMessage entry : group.messageField(MUSIC_SHELF).repeatedMessageField(MUSIC_SHELF_CONTENTS)) {
                addShelfSearchResult(results, entry.messageField(SHELF_ITEM));
            }
            for (ProtoMessage entry : group.messageField(ITEM_SECTION).repeatedMessageField(ITEM_SECTION_CONTENTS)) {
                ProtoMessage model = entry.messagePath(ELEMENT, NEW_ELEMENT, ELEMENT_TYPE, COMPONENT_TYPE, COMPONENT_MODEL);
                addResultRows(results, model);
            }
        }
        return Collections.unmodifiableList(results);
    }

    /**
     * Related rows beside the main result have normal priority.
     * In a separate compact list without a heading, every row is a top result.
     */
    private enum ResultLayout {
        ROW, TOP_RESULT, TOP_RESULT_ROW
    }

    private static void addResultRows(List<SearchResult> results, ProtoMessage model) {
        for (ProtoMessage row : model.messageField(RESULT_ROWS).repeatedMessageField(RESULT_ROWS_ITEMS)) {
            addRowSearchResult(results, row, ResultLayout.ROW);
        }

        ProtoMessage topResult = model.messagePath(TOP_RESULT, TOP_RESULT_CONTENT);
        addRowSearchResult(results, topResult.messageField(TOP_RESULT_PRIMARY), ResultLayout.TOP_RESULT);
        for (ProtoMessage row : topResult.repeatedMessageField(TOP_RESULT_RELATED)) {
            addRowSearchResult(results, row, ResultLayout.ROW);
        }

        // Some responses combine the main match and related rows in one list.
        for (ProtoMessage item : topResult.repeatedMessageField(TOP_RESULT_ITEMS)) {
            addRowSearchResult(results, item.messageField(TOP_RESULT_MAIN_ITEM), ResultLayout.TOP_RESULT);
            addRowSearchResult(results, item.messageField(TOP_RESULT_RELATED_ROW), ResultLayout.ROW);
        }

        // A heading such as "Listen again" puts these rows outside "Top result".
        ProtoMessage group = model.messagePath(COMPACT_RESULT_GROUP, COMPACT_RESULT_CONTENT);
        String heading = group.messageField(COMPACT_RESULT_HEADER).stringField(TEXT_CONTENT);
        ResultLayout layout = heading.isEmpty() ? ResultLayout.TOP_RESULT_ROW : ResultLayout.ROW;
        for (ProtoMessage row : group.repeatedMessageField(COMPACT_RESULT_ROWS)) {
            addRowSearchResult(results, row, layout);
        }
    }

    private static void addShelfSearchResult(List<SearchResult> results, ProtoMessage renderer) {
        String title = textRuns(renderer.messageField(SHELF_ITEM_TITLE));
        ProtoMessage tapCommand = renderer.messageField(SHELF_ITEM_TAP);
        boolean tapStartsPlayback = isPlayable(tapCommand);
        if (title.isEmpty() || (!tapStartsPlayback && tapCommand.messageField(BROWSE).isEmpty())) return;
        String artworkUrl = artwork(renderer.messagePath(SHELF_ITEM_IMAGE, THUMBNAIL, THUMBNAIL_CONTENTS));
        String subtitle = textRuns(renderer.messageField(SHELF_ITEM_SUBTITLE));
        ResultCategory category = resultCategory(tapCommand);
        ProtoMessage menu = renderer.messagePath(SHELF_ITEM_MENU, MENU);
        ProtoMessage playCommand = playCommand(tapCommand, menu, renderer, false);
        subtitle = podcastSubtitle(menu, category, subtitle);
        addSearchResult(results, title, subtitle, artworkUrl, tapCommand, playCommand, menu, category, false);
    }

    private static void addRowSearchResult(List<SearchResult> results, ProtoMessage renderer, ResultLayout layout) {
        boolean hasPlayButton = layout == ResultLayout.TOP_RESULT;
        int tapField = hasPlayButton ? TOP_RESULT_TAP : RESULT_TAP;
        int menuField = hasPlayButton ? TOP_RESULT_MENU : RESULT_MENU;

        String title = renderer.stringField(RESULT_TITLE);
        ProtoMessage tapCommand = renderer.messagePath(tapField, INNERTUBE_COMMAND);
        boolean tapStartsPlayback = isPlayable(tapCommand);
        if (title.isEmpty() || (!tapStartsPlayback && tapCommand.messageField(BROWSE).isEmpty())) return;

        String artworkUrl = artwork(renderer.messagePath(RESULT_IMAGE, IMAGE_CONTENT));
        String subtitle = renderer.stringField(RESULT_SUBTITLE);
        ResultCategory category = resultCategory(tapCommand);
        ProtoMessage menu = tapStartsPlayback ? ProtoMessage.EMPTY : renderer.messagePath(menuField,
                INNERTUBE_COMMAND, MENU_ENDPOINT, MENU_CONTENT, MENU);
        ProtoMessage playCommand = playCommand(tapCommand, menu, renderer, hasPlayButton);
        if (!tapStartsPlayback) subtitle = podcastSubtitle(menu, category, subtitle);
        if (category == ResultCategory.EPISODES) subtitle = episodeSubtitle(renderer, subtitle);
        addSearchResult(results, title, subtitle, artworkUrl, tapCommand, playCommand, menu, category,
                layout != ResultLayout.ROW);
    }

    private static void addSearchResult(List<SearchResult> results, String title, String subtitle, String artworkUrl,
                                      ProtoMessage tapCommand, ProtoMessage playCommand, ProtoMessage menu,
                                      ResultCategory category, boolean topResult) {
        boolean podcast = category == ResultCategory.PODCASTS;
        if (!isPlayable(playCommand) && podcast) {
            String browseId = tapCommand.messageField(BROWSE).stringField(BROWSE_ID);
            playCommand = new ProtoMessage(AndroidAutoPatch.orderedPlaylistCommand(browseId.substring(4), false));
        }
        boolean uploadedCollection = category == ResultCategory.UPLOADED_ALBUMS
                || category == ResultCategory.UPLOADED_ARTISTS;
        if (uploadedCollection) {
            playCommand = new ProtoMessage(AndroidAutoPatch.orderedPlaylistCommand(watchPlaylistId(playCommand), true));
        }
        results.add(new SearchResult(title, subtitle, artworkUrl,
                playCommand.serializedBytes(), isPlayable(tapCommand) || podcast || uploadedCollection,
                category, topResult, category == ResultCategory.ARTISTS ? menu : ProtoMessage.EMPTY));
    }

    private static String podcastSubtitle(ProtoMessage menu, ResultCategory category, String subtitle) {
        if (category != ResultCategory.PODCASTS && category != ResultCategory.EPISODES) return subtitle;
        String creator = menuSubtitle(menu);
        if (creator.isEmpty()) return subtitle;
        return category == ResultCategory.PODCASTS || subtitle.isEmpty() ? creator : subtitle + " • " + creator;
    }

    private static ResultCategory resultCategory(ProtoMessage tapCommand) {
        String browseId = tapCommand.messageField(BROWSE).stringField(BROWSE_ID);
        if (browseId.startsWith("FEmusic_library_privately_owned_release_detail")) return ResultCategory.UPLOADED_ALBUMS;
        if (browseId.startsWith("FEmusic_library_privately_owned_artist")) return ResultCategory.UPLOADED_ARTISTS;
        if (browseId.startsWith("MPRE")) return ResultCategory.ALBUMS;
        if (browseId.startsWith("MPSP")) return ResultCategory.PODCASTS;
        if (browseId.startsWith("UC")) {
            // An artist and a user profile can both have a page ID starting with UC.
            long pageType = tapCommand.messagePath(BROWSE, BROWSE_SUPPORTED_CONFIG, BROWSE_MUSIC_CONFIG).varintField(MUSIC_PAGE_TYPE);
            return pageType == PAGE_TYPE_PROFILE ? ResultCategory.OTHER : ResultCategory.ARTISTS;
        }
        if (browseId.startsWith(PLAYLIST_BROWSE_ID_PREFIX)) return ResultCategory.PLAYLISTS;
        if (browseId.startsWith("MPED")) return ResultCategory.EPISODES;
        ProtoMessage watchCommand = tapCommand.messageField(WATCH);
        if (!watchCommand.isEmpty()) {
            // Songs and videos share the same playback command. MusicVideoType tells them apart.
            long videoType = watchCommand.messagePath(WATCH_SUPPORTED_CONFIG, WATCH_MUSIC_CONFIG).varintField(MUSIC_VIDEO_TYPE);
            if (videoType == VIDEO_TYPE_UPLOADED_TRACK) return ResultCategory.UPLOADED_SONGS;
            return videoType == VIDEO_TYPE_OFFICIAL_MUSIC_VIDEO || videoType == VIDEO_TYPE_USER_GENERATED
                    ? ResultCategory.VIDEOS : ResultCategory.SONGS;
        }
        return ResultCategory.OTHER;
    }

}
