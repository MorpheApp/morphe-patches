/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3341
 * https://github.com/MorpheApp/morphe-patches/pull/3852
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.music.patches.MusicBrowseResponseParser.RADIO_PLAYLIST_PREFIX;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.isPlayable;
import static app.morphe.extension.music.patches.MusicBrowseResponseParser.watchPlaylistId;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.protobuf.MessageLite;

import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Predicate;

import app.morphe.extension.music.patches.MusicSearchResponseParser.SearchResult;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.BrowseResponseOuterClass.SearchResponse;
import app.morphe.extension.shared.innertube.queue.PlaylistQueueRenderer.MusicPlaylistConfig;
import app.morphe.extension.shared.innertube.queue.PlaylistQueueRenderer.NavigationEndpoint;
import app.morphe.extension.shared.innertube.queue.PlaylistQueueRenderer.PlaylistCollectionOptions;
import app.morphe.extension.shared.innertube.queue.PlaylistQueueRenderer.PlaylistPlaybackOptions;
import app.morphe.extension.shared.innertube.queue.PlaylistQueueRenderer.PlaylistSupportedConfig;
import app.morphe.extension.shared.innertube.queue.PlaylistQueueRenderer.WatchPlaylistEndpoint;

/**
 * Shares YouTube Music's catalog search, Library playlists and playback commands
 * between Gemini and Android Auto. MusicBrowserService supplies the clients even
 * when the user hasn't opened the Search or Library screen.
 */
@SuppressWarnings("unused")
public final class MusicBrowserPatch {

    /**
     * The first request uses a browse ID. Home returns a continuation token for later pages
     * and the Library returns a pagination command.
     */
    public interface PhoneBrowseClient {
        ListenableFuture<PhoneBrowseResponse> patch_requestBrowse(
                String browseId, Executor executor);
        ListenableFuture<PhoneBrowseResponse> patch_requestBrowseContinuation(
                String continuation, Executor executor);
        ListenableFuture<PhoneBrowseResponse> patch_requestLibraryPagination(
                Object paginationCommand, Executor executor);
    }

    /**
     * The first Library page nests the playlist grid inside a tab's sections.
     * For later pages, {@link #patch_getPaginatedLibraryGrid} reads the grid without a tab.
     */
    public interface PhoneBrowseResponse {
        MessageLite patch_getResponse();
        Iterable<PhoneBrowseTab> patch_getTabs();
        @Nullable GridRenderer patch_getPaginatedLibraryGrid();
    }

    public interface PhoneBrowseTab {
        @Nullable Iterable<?> patch_getSectionContents();
    }

    /** The Library grid includes artists and podcasts as well as playlists. */
    public interface GridRenderer {
        Iterable<?> patch_getItems();
        Iterable<?> patch_getPaginationCommands();
    }

    public interface PhoneBrowseItem {
        /** @return The playlist page's browse ID, or null to skip this Library item. */
        @Nullable String patch_getPlaylistBrowseId();
        @Nullable Uri patch_getArtworkUri();
        @Nullable CharSequence patch_getTitle();
        @Nullable CharSequence patch_getSubtitle();
    }

    /** Android Auto loads the whole folder. A voice search can stop at the first playable match. */
    interface PlaylistConsumer {
        boolean isDone();
        void addPlaylist(String playlistId, String title, PhoneBrowseItem item);
        void finish(String reason);
    }

    public interface PhoneSearchClient {
        ListenableFuture<PhoneSearchResponse> patch_search(String query, boolean uploaded,
                                                          @Nullable String params, Executor executor);
    }

    public interface PhoneSearchResponse {
        MessageLite patch_getResponse();
    }

    static final String PHONE_LIBRARY_BROWSE_ID = "FEmusic_library_landing";
    private static final String EPISODES_FOR_LATER_BROWSE_ID = "VLSE";
    static final int REQUEST_TIMEOUT_MS = 30_000;
    static final int MAX_COMMAND_BYTES = 16 * 1024;

    static final Executor BACKGROUND_EXECUTOR = Utils::runOnBackgroundThread;
    static final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Nullable
    private static volatile PhoneBrowseClient phoneBrowseClient;
    @Nullable
    private static volatile PhoneSearchClient phoneSearchClient;

    private MusicBrowserPatch() {}

    /** Injection point. Saves the phone browse client when MusicBrowserService starts. */
    public static void setPhoneBrowseClient(PhoneBrowseClient client) {
        phoneBrowseClient = client;
        Logger.printDebug(() -> "Ready to request phone Library contents: " +
                client.getClass().getName());
    }

    @Nullable
    static PhoneBrowseClient getPhoneBrowseClient() {
        return phoneBrowseClient;
    }

    /** Injection point. Saves the phone search client when MusicBrowserService starts. */
    public static void setPhoneSearchClient(@Nullable PhoneSearchClient client) {
        phoneSearchClient = client;
    }

    @Nullable
    static PhoneSearchClient getPhoneSearchClient() {
        return phoneSearchClient;
    }

    /**
     * Android Auto needs a list of results. Gemini needs one media ID and may have to
     * check the Library first. Let {@code onResults} decide when to complete {@code request}.
     */
    static void searchCatalog(PhoneSearchClient client, String query, CompletableFuture<?> request,
                              Consumer<List<SearchResult>> onResults) {
        search(client, query, false, null, request, onResults);
    }

    static void searchUploads(PhoneSearchClient client, String query, CompletableFuture<List<SearchResult>> uploads) {
        search(client, query, true, null, uploads, uploads::complete);
    }

    private static void search(PhoneSearchClient client, String query, boolean uploaded, @Nullable String params,
                               CompletableFuture<?> request, Consumer<List<SearchResult>> onResults) {
        if (request.isDone()) return;
        try {
            var response = client.patch_search(query, uploaded, params, BACKGROUND_EXECUTOR);

            // A new search or a timeout can end the request before the response arrives.
            request.whenComplete((ignored, error) -> response.cancel(true));
            response.addListener(() -> {
                if (request.isDone()) return;
                try {
                    MessageLite searchResponse = response.get().patch_getResponse();
                    var contents = SearchResponse.parseFrom(searchResponse.toByteArray()).getContents();
                    String uploadParams = uploaded && params == null
                            ? MusicSearchResponseParser.uploadedSearchParams(contents) : "";

                    // The first response can describe the Uploads tab without listing its tracks.
                    if (!uploadParams.isEmpty()) {
                        search(client, query, true, uploadParams, request, onResults);
                    } else {
                        onResults.accept(MusicSearchResponseParser.parseSearchResults(contents, uploaded));
                    }
                } catch (Exception ex) {
                    request.completeExceptionally(ex);
                }
            }, BACKGROUND_EXECUTOR);
        } catch (Exception ex) {
            request.completeExceptionally(ex);
        }
    }

    /**
     * Prefers a saved playlist over a public one with the same title.
     *
     * @param fallbackMediaId Catalog result to use if the Library lookup fails or finds no match.
     */
    static void findLibraryPlaylist(Predicate<String> matchesTitle, CompletableFuture<String> request,
                                    @Nullable String fallbackMediaId) {
        PhoneBrowseClient client = phoneBrowseClient;
        if (client == null) {
            request.complete(fallbackMediaId);
            return;
        }
        requestLibraryPage(client, new PlaylistConsumer() {
            @Override
            public boolean isDone() {
                return request.isDone();
            }

            @Override
            public void addPlaylist(String playlistId, String title, PhoneBrowseItem item) {
                if (!matchesTitle.test(title)) return;
                String mediaId = createPlaylistMediaId(playlistId);
                if (mediaId != null) request.complete(mediaId);
            }

            @Override
            public void finish(String reason) {
                request.complete(fallbackMediaId);
            }
        }, null);
    }

    /**
     * A Library page supplies the command to fetch the next page. Send it back to the
     * same client even if the service has since created a new one.
     */
    static void requestLibraryPage(PhoneBrowseClient client, PlaylistConsumer consumer,
                                   @Nullable Object paginationCommand) {
        if (consumer.isDone()) return;
        final boolean firstPage = paginationCommand == null;
        try {
            var response = firstPage
                    ? client.patch_requestBrowse(PHONE_LIBRARY_BROWSE_ID, BACKGROUND_EXECUTOR)
                    : client.patch_requestLibraryPagination(paginationCommand, BACKGROUND_EXECUTOR);
            response.addListener(() -> readLibraryPage(client, consumer, response, firstPage), BACKGROUND_EXECUTOR);
        } catch (RuntimeException ex) {
            // If the client throws before returning a future, no listener will finish the request.
            Logger.printException(() -> "Could not request YTM Library", ex);
            consumer.finish("failed");
        }
    }

    private static void readLibraryPage(PhoneBrowseClient client, PlaylistConsumer consumer,
                                        ListenableFuture<PhoneBrowseResponse> response, boolean firstPage) {
        if (consumer.isDone()) return;
        try {
            PhoneBrowseResponse page = response.get();
            Object next = firstPage
                    ? appendInitialLibraryPlaylists(page, consumer)
                    : appendPaginatedLibraryPlaylists(page, consumer);

            // A voice search can finish in addPlaylist before we reach the last page.
            if (consumer.isDone()) return;
            if (next == null) consumer.finish("completed");
            else requestLibraryPage(client, consumer, next);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            Logger.printException(() -> "YTM Library request interrupted", ex);
            consumer.finish("interrupted");
        } catch (ExecutionException | RuntimeException ex) {
            Logger.printException(() -> "YTM Library request failed", ex);
            consumer.finish("failed");
        }
    }

    @Nullable
    private static Object appendInitialLibraryPlaylists(PhoneBrowseResponse libraryResponse,
                                                        PlaylistConsumer consumer) {
        Object paginationCommand = null;
        for (PhoneBrowseTab tab : libraryResponse.patch_getTabs()) {
            Iterable<?> sectionRenderers = tab.patch_getSectionContents();
            if (sectionRenderers == null) continue;
            for (Object sectionRenderer : sectionRenderers) {
                if (!(sectionRenderer instanceof GridRenderer gridRenderer)) continue;
                collectPlaylistsFromGrid(gridRenderer, consumer);
                if (consumer.isDone()) return null;
                if (paginationCommand == null) {
                    paginationCommand = firstPaginationCommand(gridRenderer);
                }
            }
        }

        return paginationCommand;
    }

    @Nullable
    private static Object appendPaginatedLibraryPlaylists(PhoneBrowseResponse libraryResponse,
                                                          PlaylistConsumer consumer) {
        GridRenderer gridRenderer = libraryResponse.patch_getPaginatedLibraryGrid();
        if (gridRenderer == null) return null;
        collectPlaylistsFromGrid(gridRenderer, consumer);
        return consumer.isDone() ? null : firstPaginationCommand(gridRenderer);
    }

    private static void collectPlaylistsFromGrid(GridRenderer gridRenderer, PlaylistConsumer consumer) {
        for (Object libraryItem : gridRenderer.patch_getItems()) {
            if (consumer.isDone()) return;
            if (!(libraryItem instanceof PhoneBrowseItem item)) continue;
            try {
                addLibraryPlaylist(item, consumer);
            } catch (RuntimeException ex) {
                Logger.printException(() -> "Could not read a phone Library item", ex);
            }
        }
    }

    @Nullable
    private static Object firstPaginationCommand(GridRenderer gridRenderer) {
        // TODO: Check whether pagination needs every command when YTM returns more than one.
        Iterator<?> commands = gridRenderer.patch_getPaginationCommands().iterator();
        return commands.hasNext() ? commands.next() : null;
    }

    /**
     * Injection point for {@link PhoneBrowseItem#patch_getPlaylistBrowseId}.
     * A Library item has two tap actions, and either can open the playlist page.
     *
     * @return null if neither action opens a playlist or if they open different playlists.
     */
    @Nullable
    public static String resolvePlaylistBrowseId(@Nullable String firstBrowseId,
                                                 @Nullable String secondBrowseId) {
        // YouTube Music prefixes playlist browse IDs with "VL". Ignore actions for other page types.
        if (firstBrowseId != null && !firstBrowseId.startsWith("VL")) firstBrowseId = null;
        if (secondBrowseId != null && !secondBrowseId.startsWith("VL")) secondBrowseId = null;
        if (firstBrowseId == null) return secondBrowseId;
        if (secondBrowseId == null || firstBrowseId.equals(secondBrowseId)) return firstBrowseId;
        return null;
    }

    private static void addLibraryPlaylist(PhoneBrowseItem libraryItem, PlaylistConsumer consumer) {
        String playlistBrowseId = libraryItem.patch_getPlaylistBrowseId();
        if (playlistBrowseId == null) return;
        // TODO: Verify whether the "Episodes for Later" page (VLSE) can be played as a playlist.
        if (EPISODES_FOR_LATER_BROWSE_ID.equals(playlistBrowseId)) return;

        CharSequence titleText = libraryItem.patch_getTitle();
        String title = titleText == null ? "" : titleText.toString();
        if (title.isEmpty()) return;

        // Strip the "VL" prefix before building the playback command.
        consumer.addPlaylist(playlistBrowseId.substring(2), title, libraryItem);
    }

    /**
     * A playlist ID alone cannot be passed to {@code onPlayFromMediaId}.
     * The patch replaces this stub with YouTube Music's code to build a playback
     * command from the playlist ID and encode it as a media ID.
     */
    @Nullable
    @SuppressWarnings("SameReturnValue")
    static String createPlaylistMediaId(String playlistId) {
        return null;
    }

    private static final int ORDERED_PLAYBACK = 2;
    private static final int UPLOADED_COLLECTION = 1;
    private static final int CATALOG_COLLECTION = 2;

    /** Ordered playlist commands for podcasts and uploaded music. */
    static byte[] orderedPlaylistCommand(String playlistId, boolean uploaded) {
        if (playlistId.isEmpty()) return new byte[0];
        var collection = PlaylistCollectionOptions.newBuilder()
                .setCollectionType(uploaded ? UPLOADED_COLLECTION : CATALOG_COLLECTION);
        var playlist = WatchPlaylistEndpoint.newBuilder()
                .setPlaylistId(playlistId)
                .setPlaybackOptions(PlaylistPlaybackOptions.newBuilder().setPlaybackOrder(ORDERED_PLAYBACK))
                .setSupportedConfig(PlaylistSupportedConfig.newBuilder()
                        .setMusicConfig(MusicPlaylistConfig.newBuilder().setCollectionOptions(collection)));
        return NavigationEndpoint.newBuilder().setWatchPlaylistEndpoint(playlist).build().toByteArray();
    }

    /**
     * @param preserveCommand True to encode the original command with its playback options intact.
     * @return The media ID, or null if the command is oversized or unplayable.
     */
    @Nullable
    static String playbackMediaId(byte[] playCommandBytes, boolean preserveCommand) {
        if (playCommandBytes.length > MAX_COMMAND_BYTES) return null;
        var playCommand = new ProtoMessage(playCommandBytes);
        if (!isPlayable(playCommand)) return null;
        String playlistId = watchPlaylistId(playCommand);
        // A menu can offer "Shuffle play" first, so restore the order of ordinary playlists.
        // Keep "RD" commands intact for both mixes and artist shuffle.
        if (!preserveCommand && !playlistId.isEmpty() && !playlistId.startsWith(RADIO_PLAYLIST_PREFIX)) {
            return createPlaylistMediaId(playlistId);
        }
        return encodeCommand(playCommandBytes);
    }

    /** Replaced during patching with YTM's command parser and media ID encoder. */
    private static String encodeCommand(byte[] command) {
        throw new UnsupportedOperationException("Media command bridge was not installed");
    }
}
