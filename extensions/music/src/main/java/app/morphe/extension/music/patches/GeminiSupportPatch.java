/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.music.patches.MusicBrowserPatch.BACKGROUND_EXECUTOR;
import static app.morphe.extension.music.patches.MusicBrowserPatch.REQUEST_TIMEOUT_MS;
import static app.morphe.extension.music.patches.MusicBrowserPatch.createPlaylistMediaId;
import static app.morphe.extension.music.patches.MusicBrowserPatch.getPhoneSearchClient;
import static app.morphe.extension.music.patches.MusicBrowserPatch.mainHandler;
import static app.morphe.extension.music.patches.MusicBrowserPatch.searchCatalog;

import android.os.Bundle;

import androidx.annotation.MainThread;
import androidx.annotation.Nullable;

import java.util.concurrent.CompletableFuture;

import app.morphe.extension.music.patches.MusicBrowserPatch.PhoneSearchClient;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * When Gemini chooses YouTube Music, the Google app can send a search to its media session.
 * On a non-Premium account, the media browser can return only podcasts even for a song request.
 *
 * This patch searches the phone app's catalog and lets YouTube Music build the queue
 * from the result selected by {@link GeminiSearch}.
 */
@SuppressWarnings("unused")
public final class GeminiSupportPatch {

    /**
     * Lets the extension call YouTube Music's {@code onPlayFromMediaId} on the same session
     * that received the search. YouTube Music then builds the queue for the selected result.
     */
    public interface MediaSessionCallback {
        void patch_playFromMediaId(String mediaId, @Nullable Bundle extras);
    }

    private static final String GOOGLE_APP_PACKAGE = "com.google.android.googlequicksearchbox";

    // YouTube Music resolves "LM" to the signed-in user's Liked Music playlist.
    private static final String LIKED_MUSIC_PLAYLIST_ID = "LM";

    @Nullable
    private static CompletableFuture<String> pendingSearch;

    private GeminiSupportPatch() {}

    /**
     * Injection point in YouTube Music's {@code onPlayFromSearch}.
     * Gemini and other searches from the Google app use the same caller package,
     * so this hook handles both.
     *
     * @return true to skip YouTube Music's search once the patch starts playback or a lookup,
     *         false to let YouTube Music handle the request.
     */
    @MainThread
    public static boolean handlePlayFromSearch(MediaSessionCallback callback, @Nullable String query,
                                               @Nullable Bundle extras, @Nullable String callerPackage) {
        if (!GOOGLE_APP_PACKAGE.equals(callerPackage)) return false;

        try {
            // Cancel before checking whether we can handle the new request. Otherwise a slow
            // search for the previous song could interrupt the one YouTube Music starts next.
            if (pendingSearch != null) {
                pendingSearch.cancel(false);
                pendingSearch = null;
            }

            GeminiSearch search = GeminiSearch.from(query, extras);
            if (search == null || search.text().isEmpty()) return false;

            // Searching for "liked songs" by title can return a public playlist with that name.
            if (search.matchesPlaylistAlias("liked songs", "liked music")) {
                String mediaId = createPlaylistMediaId(LIKED_MUSIC_PLAYLIST_ID);
                if (mediaId == null) return false;
                callback.patch_playFromMediaId(mediaId, extras);
                return true;
            }

            PhoneSearchClient client = getPhoneSearchClient();
            if (client == null) return false;

            searchAndPlay(client, search, callback, extras);

            // Returning false would let YouTube Music start a second search for this request.
            // The slower search could interrupt playback started by the faster one.
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "handlePlayFromSearch failure", ex);
            return false;
        }
    }

    @MainThread
    private static void searchAndPlay(PhoneSearchClient client, GeminiSearch search,
                                      MediaSessionCallback callback, @Nullable Bundle extras) {
        // The search can finish after onPlayFromSearch returns, so keep a copy of the original extras.
        Bundle playbackExtras = extras == null ? null : new Bundle(extras);
        var request = new CompletableFuture<String>();
        pendingSearch = request;

        // Give the whole request one timeout so a long Library search can't extend it with each page.
        Runnable timeout = () -> request.cancel(false);
        mainHandler.postDelayed(timeout, REQUEST_TIMEOUT_MS);
        request.whenCompleteAsync((mediaId, error) -> {
            mainHandler.removeCallbacks(timeout);

            // Cancellation can't remove a callback already queued on the main thread.
            if (pendingSearch != request) return;
            pendingSearch = null;
            if (request.isCancelled()) return;
            if (error != null) {
                Logger.printException(() -> "Could not resolve Gemini search", error);
                return;
            }

            // If the service has replaced the search client, this result belongs to the old session.
            if (mediaId == null || client != getPhoneSearchClient()) return;
            try {
                callback.patch_playFromMediaId(mediaId, playbackExtras);
            } catch (Exception ex) {
                Logger.printException(() -> "Could not play Gemini search result", ex);
            }
        }, Utils::runOnMainThread);

        BACKGROUND_EXECUTOR.execute(() -> searchCatalog(client, search.catalogQuery(), request,
                results -> search.resolveMediaId(results, request)));
    }
}
