/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.music.patches.AndroidAutoPatch.BACKGROUND_EXECUTOR;
import static app.morphe.extension.music.patches.AndroidAutoPatch.REQUEST_TIMEOUT_MS;
import static app.morphe.extension.music.patches.AndroidAutoPatch.createPlaylistMediaId;
import static app.morphe.extension.music.patches.AndroidAutoPatch.isAndroidAutoConnected;
import static app.morphe.extension.music.patches.AndroidAutoPatch.mainHandler;
import static app.morphe.extension.music.patches.AndroidAutoSearchPatch.getPhoneSearchClient;
import static app.morphe.extension.music.patches.AndroidAutoSearchPatch.searchYouTubeMusic;

import android.os.Bundle;

import androidx.annotation.MainThread;
import androidx.annotation.Nullable;

import java.util.concurrent.CompletableFuture;

import app.morphe.extension.music.patches.AndroidAutoSearchPatch.PhoneSearchClient;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Without Premium, YouTube Music's voice search can return only podcasts for a song request.
 * When Android Auto is connected, the patch uses the search behind the car's search box
 * to find a result that YouTube Music can play.
 */
@SuppressWarnings("unused")
public final class AndroidAutoGeminiPatch {

    /**
     * Gives the patch access to {@code onPlayFromMediaId} on the same session that received
     * the search. YouTube Music uses the result's encoded playback command as its media ID.
     */
    public interface MediaSessionCallback {
        void patch_playFromMediaId(String mediaId, @Nullable Bundle extras);
    }

    private static final String GOOGLE_APP_PACKAGE = "com.google.android.googlequicksearchbox";
    private static final String LIKED_MUSIC_PLAYLIST_ID = "LM";

    @Nullable
    private static CompletableFuture<String> pendingVoiceSearch;

    private AndroidAutoGeminiPatch() {}

    /**
     * Injection point in {@code onPlayFromSearch}. The Google app uses the same package name
     * for Gemini and its other voice searches, so this hook handles both in Android Auto.
     *
     * @return true if the patch took over playback, false to let YouTube Music handle the request.
     */
    @MainThread
    public static boolean handlePlayFromSearch(MediaSessionCallback sessionCallback, @Nullable String query,
                                               @Nullable Bundle extras, @Nullable String requestingPackage) {
        if (!GOOGLE_APP_PACKAGE.equals(requestingPackage) || !isAndroidAutoConnected()) return false;

        try {
            // Even when YouTube Music handles the new request, a late result could interrupt it.
            if (pendingVoiceSearch != null) {
                pendingVoiceSearch.cancel(false);
                pendingVoiceSearch = null;
            }

            GeminiSearch search = GeminiSearch.from(query, extras);
            if (search == null || search.text().isEmpty()) return false;

            // "LM" always refers to the user's own likes. A title search can find a public playlist.
            if (search.matchesLikedMusic()) {
                String mediaId = createPlaylistMediaId(LIKED_MUSIC_PLAYLIST_ID);
                if (mediaId == null) return false;
                sessionCallback.patch_playFromMediaId(mediaId, extras);
                return true;
            }

            PhoneSearchClient client = getPhoneSearchClient();
            if (client == null) return false;

            searchAndPlay(client, search, sessionCallback, extras);
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "handlePlayFromSearch failure", ex);
            return false;
        }
    }

    @MainThread
    private static void searchAndPlay(PhoneSearchClient client, GeminiSearch search,
                                      MediaSessionCallback sessionCallback, @Nullable Bundle extras) {
        Bundle playbackExtras = extras == null ? null : new Bundle(extras);
        var mediaIdFuture = new CompletableFuture<String>();
        pendingVoiceSearch = mediaIdFuture;

        // The timeout covers both the search and any pages of saved playlists.
        Runnable timeout = () -> mediaIdFuture.cancel(false);
        mainHandler.postDelayed(timeout, REQUEST_TIMEOUT_MS);
        mediaIdFuture.whenCompleteAsync((mediaId, error) -> {
            mainHandler.removeCallbacks(timeout);

            // Cancelling a search cannot remove a result already queued on the main thread.
            if (pendingVoiceSearch != mediaIdFuture) return;
            pendingVoiceSearch = null;
            if (mediaIdFuture.isCancelled()) return;
            if (error != null) {
                Logger.printException(() -> "Could not resolve Gemini search", error);
                return;
            }

            // A search can finish after the car disconnects or MusicBrowserService restarts.
            if (mediaId == null || client != getPhoneSearchClient() || !isAndroidAutoConnected()) return;
            try {
                sessionCallback.patch_playFromMediaId(mediaId, playbackExtras);
            } catch (Exception ex) {
                Logger.printException(() -> "Could not play Gemini search result", ex);
            }
        }, Utils::runOnMainThread);

        BACKGROUND_EXECUTOR.execute(() -> searchYouTubeMusic(
                client, search.searchQuery(), mediaIdFuture,
                results -> search.resolveMediaId(results, mediaIdFuture)));
    }
}
