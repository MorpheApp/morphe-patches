/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3852
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.music.patches.MusicBrowseResponseParser.BROWSE;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.BROWSE_ID;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.COMPONENT_MODEL;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.COMPONENT_TYPE;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.ELEMENT;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.ELEMENT_TYPE;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.IMAGE_CONTENT;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.INNERTUBE_COMMAND;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.ITEM_SECTION;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.ITEM_SECTION_CONTENTS;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.MENU;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.MENU_CONTENT;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.MENU_ENDPOINT;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.MUSIC_SHELF;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.MUSIC_SHELF_CONTENTS;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.NEW_ELEMENT;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.RADIO_PLAYLIST_PREFIX;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.RESULT_IMAGE;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.RESULT_MENU;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.RESULT_ROWS;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.RESULT_ROWS_ITEMS;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.RESULT_SUBTITLE;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.RESULT_TAP;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.RESULT_TITLE;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.SECTION_LIST_CONTENTS;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.SHELF_ITEM;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.SHELF_ITEM_IMAGE;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.SHELF_ITEM_MENU;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.SHELF_ITEM_SUBTITLE;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.SHELF_ITEM_TAP;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.SHELF_ITEM_TITLE;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.TEXT_CONTENT;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.THUMBNAIL;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.THUMBNAIL_CONTENTS;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.TOP_RESULT;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.TOP_RESULT_CONTENT;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.TOP_RESULT_MENU;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.TOP_RESULT_PRIMARY;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.TOP_RESULT_RELATED;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.TOP_RESULT_TAP;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.WATCH;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.artwork;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.episodeSubtitle;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.isPlayable;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.menuPlayCommand;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.menuSubtitle;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.playCommand;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.textRuns;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.watchPlaylistId;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import app.morphe.extension.shared.innertube.BrowseResponseOuterClass.PageContents;
import app.morphe.extension.shared.innertube.BrowseResponseOuterClass.TabRenderer;

/**
 * Reads phone search results for Android Auto and Gemini.
 * Both use the catalog. Typed searches in Android Auto also include the user's uploads.
 */
@SuppressWarnings("unused")
final class MusicSearchResponseParser {
    private static final String CATALOG_TAB_ID = "music_search_catalog";
    private static final String UPLOADS_TAB_ID = "music_search_upload";

    private static final int COMPACT_RESULT_CARD = 1_297;
    private static final int COMPACT_RESULT_CONTENT = 1;
    private static final int COMPACT_RESULT_HEADER = 1;
    private static final int COMPACT_RESULT_ROWS = 2;

    private static final int TOP_RESULT_COMPONENTS = 9;
    private static final int TOP_RESULT_CARD = 1;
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

    // "RD" alone also matches Shuffle play (RDAO). Artist radio needs Start mix (RDEM).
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
     * Android Auto can display a song under "Top result" instead of "Songs".
     * Keep the song's category so Gemini can distinguish it from an album with the same title.
     */
    record SearchResult(String title, String subtitle, String artworkUrl, byte[] playCommandBytes,
                        boolean preservePlaybackCommand, ResultCategory category, boolean topResult,
                        ProtoMessage artistMenu) {
        @Nullable
        String mediaId() {
            return MusicBrowserPatch.playbackMediaId(playCommandBytes, preservePlaybackCommand);
        }

        /** The artist's main play button can shuffle tracks. Start mix is in the menu. */
        @Nullable
        String artistRadioMediaId() {
            var radio = menuPlayCommand(artistMenu, command -> watchPlaylistId(command).startsWith(ARTIST_RADIO_PREFIX));
            return radio.isEmpty() ? null : MusicBrowserPatch.playbackMediaId(radio.serializedBytes(), true);
        }

        /**
         * A public playlist can have the same title as a personalized mix.
         * YouTube Music prefixes the generated mix's playlist ID with "RD".
         */
        boolean isMix() {
            return category == ResultCategory.PLAYLISTS
                    && watchPlaylistId(new ProtoMessage(playCommandBytes)).startsWith(RADIO_PLAYLIST_PREFIX);
        }

        ResultCategory section() {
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
                // Some responses only mark the selected tab and omit the tab IDs.
                if (resultsTab == null || (tab.getSelected() && !resultsTab.getSelected())) {
                    resultsTab = tab;
                }
            }
            // Accounts without uploads omit that tab from an otherwise valid search response.
            if (uploaded && hasCatalogTab && !hasUploadsTab) return Collections.emptyList();
            if (resultsTab == null) throw new IllegalArgumentException("Unrecognized search contents");
            contents = resultsTab.getContent();
        }
        // A search with no matches can return a message in place of the result sections.
        if (contents.hasMessageRenderer()) return Collections.emptyList();
        return readSections(new ProtoMessage(contents.getSectionListRenderer().toByteArray()));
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

    private static List<SearchResult> readSections(ProtoMessage sectionList) {
        List<SearchResult> results = new ArrayList<>();
        for (ProtoMessage sectionRenderer : sectionList.repeatedMessageField(SECTION_LIST_CONTENTS)) {
            for (ProtoMessage childRenderer : sectionRenderer.messageField(MUSIC_SHELF).repeatedMessageField(MUSIC_SHELF_CONTENTS))
                addShelfSearchResult(results, childRenderer.messageField(SHELF_ITEM));
            for (ProtoMessage childRenderer : sectionRenderer.messageField(ITEM_SECTION).repeatedMessageField(ITEM_SECTION_CONTENTS)) {
                ProtoMessage model = childRenderer.messagePath(ELEMENT, NEW_ELEMENT, ELEMENT_TYPE, COMPONENT_TYPE, COMPONENT_MODEL);
                for (ProtoMessage row : model.messageField(RESULT_ROWS)
                        .repeatedMessageField(RESULT_ROWS_ITEMS)) {
                    addRowSearchResult(results, row, false);
                }
                ProtoMessage topResult = model.messagePath(TOP_RESULT, TOP_RESULT_CONTENT);
                addTopSearchResult(results, topResult.messageField(TOP_RESULT_PRIMARY));
                for (ProtoMessage row : topResult.repeatedMessageField(TOP_RESULT_RELATED))
                    addRowSearchResult(results, row, false);
                // Some layouts put the top result and related rows in a separate list.
                for (ProtoMessage component : topResult.repeatedMessageField(TOP_RESULT_COMPONENTS)) {
                    addTopSearchResult(results, component.messageField(TOP_RESULT_CARD));
                    addRowSearchResult(results, component.messageField(TOP_RESULT_RELATED_ROW), false);
                }

                // YouTube Music reuses compact cards for named sections such as "Listen again".
                // Treating those rows as top results would give them priority in voice searches.
                ProtoMessage card = model.messagePath(COMPACT_RESULT_CARD, COMPACT_RESULT_CONTENT);
                boolean groupAsTopResult = card.messageField(COMPACT_RESULT_HEADER).stringField(TEXT_CONTENT).isEmpty();
                for (ProtoMessage row : card.repeatedMessageField(COMPACT_RESULT_ROWS))
                    addRowSearchResult(results, row, groupAsTopResult);
            }
        }
        return Collections.unmodifiableList(results);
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

    private static void addRowSearchResult(List<SearchResult> results, ProtoMessage renderer, boolean groupAsTopResult) {
        String title = renderer.stringField(RESULT_TITLE);
        ProtoMessage tapCommand = renderer.messagePath(RESULT_TAP, INNERTUBE_COMMAND);
        boolean tapStartsPlayback = isPlayable(tapCommand);
        if (title.isEmpty() || (!tapStartsPlayback && tapCommand.messageField(BROWSE).isEmpty())) return;
        String artworkUrl = artwork(renderer.messagePath(RESULT_IMAGE, IMAGE_CONTENT));
        String subtitle = renderer.stringField(RESULT_SUBTITLE);
        ResultCategory category = resultCategory(tapCommand);
        ProtoMessage menu = tapStartsPlayback ? ProtoMessage.EMPTY : renderer.messagePath(RESULT_MENU,
                INNERTUBE_COMMAND, MENU_ENDPOINT, MENU_CONTENT, MENU);
        ProtoMessage playCommand = playCommand(tapCommand, menu, renderer, false);
        if (!tapStartsPlayback) subtitle = podcastSubtitle(menu, category, subtitle);
        if (category == ResultCategory.EPISODES) subtitle = episodeSubtitle(renderer, subtitle);
        addSearchResult(results, title, subtitle, artworkUrl, tapCommand, playCommand, menu, category, groupAsTopResult);
    }

    private static void addTopSearchResult(List<SearchResult> results, ProtoMessage renderer) {
        String title = renderer.stringField(RESULT_TITLE);
        ProtoMessage tapCommand = renderer.messagePath(TOP_RESULT_TAP, INNERTUBE_COMMAND);
        boolean tapStartsPlayback = isPlayable(tapCommand);
        if (title.isEmpty() || (!tapStartsPlayback && tapCommand.messageField(BROWSE).isEmpty())) return;
        String artworkUrl = artwork(renderer.messagePath(RESULT_IMAGE, IMAGE_CONTENT));
        String subtitle = renderer.stringField(RESULT_SUBTITLE);
        ResultCategory category = resultCategory(tapCommand);
        ProtoMessage menu = tapStartsPlayback ? ProtoMessage.EMPTY : renderer.messagePath(TOP_RESULT_MENU,
                INNERTUBE_COMMAND, MENU_ENDPOINT, MENU_CONTENT, MENU);
        ProtoMessage playCommand = playCommand(tapCommand, menu, renderer, true);
        if (!tapStartsPlayback) subtitle = podcastSubtitle(menu, category, subtitle);
        if (category == ResultCategory.EPISODES) subtitle = episodeSubtitle(renderer, subtitle);
        addSearchResult(results, title, subtitle, artworkUrl, tapCommand, playCommand, menu, category, true);
    }

    private static void addSearchResult(List<SearchResult> results, String title, String subtitle, String artworkUrl,
                                      ProtoMessage tapCommand, ProtoMessage playCommand, ProtoMessage menu,
                                      ResultCategory category, boolean groupAsTopResult) {
        boolean podcast = category == ResultCategory.PODCASTS;
        if (!isPlayable(playCommand) && podcast) {
            String browseId = tapCommand.messageField(BROWSE).stringField(BROWSE_ID);
            playCommand = new ProtoMessage(MusicBrowserPatch.orderedPlaylistCommand(browseId.substring(4), false));
        }
        boolean uploadedCollection = category == ResultCategory.UPLOADED_ALBUMS
                || category == ResultCategory.UPLOADED_ARTISTS;
        if (uploadedCollection) {
            playCommand = new ProtoMessage(MusicBrowserPatch.orderedPlaylistCommand(watchPlaylistId(playCommand), true));
        }
        results.add(new SearchResult(title, subtitle, artworkUrl,
                playCommand.serializedBytes(), isPlayable(tapCommand) || podcast || uploadedCollection,
                category, groupAsTopResult, category == ResultCategory.ARTISTS ? menu : ProtoMessage.EMPTY));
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
            // Artist and profile pages share the "UC" prefix. Check the page type as well.
            long pageType = tapCommand.messagePath(BROWSE, BROWSE_SUPPORTED_CONFIG, BROWSE_MUSIC_CONFIG).varintField(MUSIC_PAGE_TYPE);
            return pageType == PAGE_TYPE_PROFILE ? ResultCategory.OTHER : ResultCategory.ARTISTS;
        }
        if (browseId.startsWith("VL")) return ResultCategory.PLAYLISTS;
        if (browseId.startsWith("MPED")) return ResultCategory.EPISODES;
        ProtoMessage watchCommand = tapCommand.messageField(WATCH);
        if (!watchCommand.isEmpty()) {
            // A Watch command can play a song or a video. Its video type tells us which.
            long videoType = watchCommand.messagePath(WATCH_SUPPORTED_CONFIG, WATCH_MUSIC_CONFIG).varintField(MUSIC_VIDEO_TYPE);
            if (videoType == VIDEO_TYPE_UPLOADED_TRACK) return ResultCategory.UPLOADED_SONGS;
            return videoType == VIDEO_TYPE_OFFICIAL_MUSIC_VIDEO || videoType == VIDEO_TYPE_USER_GENERATED
                    ? ResultCategory.VIDEOS : ResultCategory.SONGS;
        }
        return ResultCategory.OTHER;
    }

}
