/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3852
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.music.patches.AndroidAutoPatch.createPlayableSearchResults;
import static app.morphe.extension.music.patches.MusicBrowserPatch.BACKGROUND_EXECUTOR;
import static app.morphe.extension.music.patches.MusicBrowserPatch.REQUEST_TIMEOUT_MS;
import static app.morphe.extension.music.patches.MusicBrowserPatch.getPhoneSearchClient;
import static app.morphe.extension.music.patches.MusicBrowserPatch.mainHandler;
import static app.morphe.extension.music.patches.MusicBrowserPatch.searchCatalog;
import static app.morphe.extension.music.patches.MusicBrowserPatch.searchUploads;

import android.support.v4.media.MediaBrowserCompat;

import androidx.annotation.Nullable;

import com.google.common.util.concurrent.ListenableFuture;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

import app.morphe.extension.music.patches.MusicBrowserPatch.PhoneSearchClient;
import app.morphe.extension.music.patches.MusicSearchResponseParser.SearchResult;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Supplies results as the user types in Android Auto. For voice playback, the Google app
 * calls the media session's {@code onPlayFromSearch}, which {@link GeminiSupportPatch} handles.
 */
@SuppressWarnings("unused")
public final class AndroidAutoSearchPatch {
    /** Added to YTM's Auto search request to read the query and return results. */
    public interface SearchRequest {
        @Nullable String patch_query();
        /** YTM reports null as a failed search; an empty list means success with no matches. */
        void patch_deliverSearchResults(@Nullable List<MediaBrowserCompat.MediaItem> playableResults);
    }

    // Each keystroke can trigger a search. Wait for a pause before querying the catalog and uploads.
    private static final long TYPING_DELAY_MS = 250;
    @Nullable
    private static SearchLoad pendingSearch;

    private AndroidAutoSearchPatch() {}

    /** Injection point. Clearing the query or searching offline can bypass handleSearch. */
    public static void onSearchRequest(SearchRequest request) {
        SearchLoad previous;
        synchronized (AndroidAutoSearchPatch.class) {
            previous = pendingSearch;
            if (previous != null && previous.query.equals(request.patch_query())) previous = null;
        }
        if (previous != null) previous.finish(Collections.emptyList());
    }

    /** Injection point. YTM delivers local matches but only logs an empty or failed Library search. */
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
     * Injection point after YTM's caller and local-search checks. Queues a phone search after typing stops.
     * @return true when the patch will deliver results; false to continue YTM's native search.
     */
    public static boolean handleSearch(SearchRequest request) {
        PhoneSearchClient client = getPhoneSearchClient();
        if (client == null) return false;
        String query = request.patch_query();
        if (query == null || query.trim().isEmpty()) return false;
        SearchLoad load;
        SearchLoad previous;
        synchronized (AndroidAutoSearchPatch.class) {
            previous = pendingSearch;
            if (previous != null && !previous.finished.get()
                    && previous.client == client && previous.query.equals(query)) {
                previous.requests.add(request);
                return true;
            }
            pendingSearch = load = new SearchLoad(request, client, query);
        }
        if (previous != null) previous.finish(Collections.emptyList());
        // YTM can finish a pending search even after switching networks.
        mainHandler.postDelayed(load.timeout, REQUEST_TIMEOUT_MS);
        mainHandler.postDelayed(load.submit, TYPING_DELAY_MS);
        return true;
    }

    /** Identical queries share a pending search. Each caller receives the results once. */
    private static final class SearchLoad {
        final PhoneSearchClient client;
        final String query;
        final AtomicBoolean finished = new AtomicBoolean();
        final CompletableFuture<List<SearchResult>> catalog = new CompletableFuture<>();
        final CompletableFuture<List<SearchResult>> uploads = new CompletableFuture<>();
        final Runnable timeout = this::finishAvailableResults;
        final Runnable submit = () -> BACKGROUND_EXECUTOR.execute(this::start);
        final List<SearchRequest> requests = new ArrayList<>();

        SearchLoad(SearchRequest request, PhoneSearchClient client, String query) {
            this.client = client;
            this.query = query;
            requests.add(request);
        }

        void start() {
            if (finished.get()) return;
            if (client != getPhoneSearchClient()) {
                finish(Collections.emptyList());
                return;
            }
            // Uploads can return no matches while the catalog is still loading.
            CompletableFuture.allOf(catalog, uploads).whenComplete((ignored, error) -> finishAvailableResults());
            searchCatalog(client, query, catalog, catalog::complete);
            searchUploads(client, query, uploads);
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
            catalog.cancel(false);
            uploads.cancel(false);
            Utils.runOnMainThread(() -> {
                for (SearchRequest request : requests) deliver(request, playableResults);
            });
        }

        /** Keep catalog or upload results if the other request fails or is still pending. */
        @Nullable
        List<MediaBrowserCompat.MediaItem> availableResults() {
            List<SearchResult> combined = new ArrayList<>();
            boolean completed = false;
            for (var response : List.of(catalog, uploads)) {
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
}
