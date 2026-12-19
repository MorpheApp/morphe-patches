/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3852
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.music.patches.AndroidAutoPatch.BACKGROUND_EXECUTOR;
import static app.morphe.extension.music.patches.AndroidAutoPatch.REQUEST_TIMEOUT_MS;
import static app.morphe.extension.music.patches.AndroidAutoPatch.createPlayableSearchResults;
import static app.morphe.extension.music.patches.AndroidAutoPatch.mainHandler;

import android.support.v4.media.MediaBrowserCompat;

import androidx.annotation.Nullable;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.protobuf.MessageLite;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import app.morphe.extension.music.patches.AndroidAutoSearchResponseParser.SearchResult;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.BrowseResponseOuterClass.SearchResponse;

/**
 * Voice and typed requests use the same YouTube Music search. The car's search box also
 * sends a second request for songs the user uploaded.
 */
@SuppressWarnings("unused")
public final class AndroidAutoSearchPatch {
    /**
     * Sends a search through the same client the phone's Search screen uses.
     */
    public interface PhoneSearchClient {
        ListenableFuture<PhoneSearchResponse> patch_search(String query, boolean uploaded,
                                                          @Nullable String params, Executor executor);
    }

    /**
     * Gives the parser access to the original response, including each result's playback commands.
     */
    public interface PhoneSearchResponse {
        MessageLite patch_getResponse();
    }

    /**
     * A query from Android Auto's search box and the callback for displaying the results.
     */
    public interface SearchRequest {
        @Nullable String patch_query();

        /**
         * YouTube Music reports a failed search as null and a successful search with no matches as an empty list.
         */
        void patch_deliverSearchResults(@Nullable List<MediaBrowserCompat.MediaItem> playableResults);
    }

    private static final long TYPING_DELAY_MS = 250;
    @Nullable
    private static TypedSearch pendingSearch;
    @Nullable
    private static volatile PhoneSearchClient phoneSearchClient;

    private AndroidAutoSearchPatch() {}

    /**
     * Injection point. MusicBrowserService starts even if the user never opens the phone's Search screen.
     */
    public static void setPhoneSearchClient(@Nullable PhoneSearchClient client) {
        phoneSearchClient = client;
    }

    @Nullable
    static PhoneSearchClient getPhoneSearchClient() {
        return phoneSearchClient;
    }

    /**
     * Injection point. Cancel an older query here because clearing the search box or going
     * offline can bypass {@link #handleSearch}.
     */
    public static void onSearchRequest(SearchRequest request) {
        TypedSearch previous;
        synchronized (AndroidAutoSearchPatch.class) {
            previous = pendingSearch;
            if (previous != null && previous.query.equals(request.patch_query())) previous = null;
        }
        if (previous != null) previous.finish(Collections.emptyList());
    }

    /**
     * Injection point. YouTube Music delivers local matches itself. On failure or no matches
     * the patch must send a result to stop Android Auto's loading indicator.
     */
    public static void onOfflineSearch(SearchRequest request, ListenableFuture<Map<?, ?>> response) {
        try {
            response.addListener(() -> {
                List<MediaBrowserCompat.MediaItem> noMatches = null;
                try {
                    var matches = response.get();
                    if (matches != null && !matches.isEmpty()) return;
                    noMatches = Collections.emptyList();
                } catch (Exception ex) {
                    Logger.printException(() -> "Could not read Android Auto Library search results", ex);
                }
                deliver(request, noMatches);
            }, mainHandler::post);
        } catch (RuntimeException ex) {
            Logger.printException(() -> "onOfflineSearch failure", ex);
        }
    }

    private static void deliver(SearchRequest request, @Nullable List<MediaBrowserCompat.MediaItem> results) {
        try {
            request.patch_deliverSearchResults(results);
        } catch (Exception ex) {
            Logger.printException(() -> "Could not deliver Android Auto search results", ex);
        }
    }

    // Search submission and typing delay

    /**
     * Injection point for online searches. Wait for a pause in typing before sending the query.
     *
     * @return true if the patch will deliver the results, false to continue YouTube Music's search.
     */
    public static boolean handleSearch(SearchRequest request) {
        PhoneSearchClient client = phoneSearchClient;
        if (client == null) return false;
        String query = request.patch_query();
        if (query == null || query.trim().isEmpty()) return false;
        TypedSearch search;
        TypedSearch previous;
        synchronized (AndroidAutoSearchPatch.class) {
            previous = pendingSearch;
            if (previous != null && !previous.finished.get()
                    && previous.client == client && previous.query.equals(query)) {
                previous.requests.add(request);
                return true;
            }
            search = new TypedSearch(request, client, query);
            pendingSearch = search;
        }
        if (previous != null) previous.finish(Collections.emptyList());
        mainHandler.postDelayed(search.timeout, REQUEST_TIMEOUT_MS);
        mainHandler.postDelayed(search.submit, TYPING_DELAY_MS);
        return true;
    }

    /**
     * Android Auto can submit the same query twice. Both requests need a reply, even when
     * they share the same search.
     */
    private static final class TypedSearch {
        final PhoneSearchClient client;
        final String query;
        final AtomicBoolean finished = new AtomicBoolean();
        final CompletableFuture<List<SearchResult>> musicResults = new CompletableFuture<>();
        final CompletableFuture<List<SearchResult>> uploadResults = new CompletableFuture<>();
        final Runnable timeout = this::finishAvailableResults;
        final Runnable submit = () -> BACKGROUND_EXECUTOR.execute(this::start);
        final List<SearchRequest> requests = new ArrayList<>();

        TypedSearch(SearchRequest request, PhoneSearchClient client, String query) {
            this.client = client;
            this.query = query;
            requests.add(request);
        }

        void start() {
            if (finished.get()) return;
            if (client != phoneSearchClient) {
                finish(Collections.emptyList());
                return;
            }
            // An empty Uploads response can arrive before the regular search results.
            CompletableFuture.allOf(musicResults, uploadResults)
                    .whenComplete((ignored, error) -> finishAvailableResults());
            searchYouTubeMusic(client, query, musicResults, musicResults::complete);
            submitSearch(client, query, true, null, uploadResults, uploadResults::complete);
        }

        void finishAvailableResults() {
            if (finished.get()) return;
            try {
                finish(availableResults());
            } catch (Exception ex) {
                Logger.printException(() -> "Could not finish Android Auto search", ex);
                finish(null);
            }
        }

        void finish(@Nullable List<MediaBrowserCompat.MediaItem> playableResults) {
            if (!finished.compareAndSet(false, true)) return;
            mainHandler.removeCallbacks(timeout);
            mainHandler.removeCallbacks(submit);
            synchronized (AndroidAutoSearchPatch.class) {
                if (pendingSearch == this) pendingSearch = null;
            }
            musicResults.cancel(false);
            uploadResults.cancel(false);
            Utils.runOnMainThread(() -> {
                for (SearchRequest request : requests) deliver(request, playableResults);
            });
        }

        /**
         * If one request fails or times out, Android Auto can still display results from the other.
         */
        @Nullable
        List<MediaBrowserCompat.MediaItem> availableResults() {
            List<SearchResult> combined = new ArrayList<>();
            boolean completed = false;
            for (var response : List.of(musicResults, uploadResults)) {
                if (!response.isDone() || response.isCancelled()) continue;
                try {
                    var results = response.getNow(null);
                    if (results == null) continue;
                    completed = true;
                    combined.addAll(results);
                } catch (Exception ex) {
                    Logger.printException(() -> "Could not read Android Auto search response", ex);
                }
            }
            return completed ? createPlayableSearchResults(combined) : null;
        }
    }

    /**
     * The search box needs a list of results. A voice request needs a single media ID
     * and can stay open while {@code onResults} checks the user's saved playlists.
     */
    static void searchYouTubeMusic(PhoneSearchClient client, String query, CompletableFuture<?> pendingRequest,
                                   Consumer<List<SearchResult>> onResults) {
        submitSearch(client, query, false, null, pendingRequest, onResults);
    }

    private static void submitSearch(PhoneSearchClient client, String query, boolean uploaded, @Nullable String params,
                                     CompletableFuture<?> pendingRequest, Consumer<List<SearchResult>> onResults) {
        if (pendingRequest.isDone()) return;
        try {
            var responseFuture = client.patch_search(query, uploaded, params, BACKGROUND_EXECUTOR);

            pendingRequest.whenComplete((ignored, error) -> responseFuture.cancel(true));
            responseFuture.addListener(() -> {
                if (pendingRequest.isDone()) return;
                try {
                    MessageLite searchResponse = responseFuture.get().patch_getResponse();
                    var contents = SearchResponse.parseFrom(searchResponse.toByteArray()).getContents();
                    String uploadParams = uploaded && params == null
                            ? AndroidAutoSearchResponseParser.uploadedSearchParams(contents) : "";

                    // The first response can describe the Uploads tab without listing its tracks.
                    if (!uploadParams.isEmpty()) {
                        submitSearch(client, query, true, uploadParams, pendingRequest, onResults);
                    } else {
                        onResults.accept(AndroidAutoSearchResponseParser.parseSearchResults(contents, uploaded));
                    }
                } catch (Exception ex) {
                    pendingRequest.completeExceptionally(ex);
                }
            }, BACKGROUND_EXECUTOR);
        } catch (Exception ex) {
            pendingRequest.completeExceptionally(ex);
        }
    }
}
