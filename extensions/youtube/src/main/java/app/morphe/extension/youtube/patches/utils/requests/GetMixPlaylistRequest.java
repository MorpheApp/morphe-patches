/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils.requests;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Future;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.FutureUtils;

public class GetMixPlaylistRequest {
    private static final long MAX_MILLISECONDS_TO_WAIT_FOR_FETCH = 10 * 1000; // 10 seconds

    private static final Map<String, GetMixPlaylistRequest> cache = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(30));

    public final String videoId;
    private final Future<Boolean> future;

    private GetMixPlaylistRequest(String videoId, Map<String, String> requestHeader) {
        this.videoId = videoId;
        this.future = Utils.submitOnBackgroundThread(() -> fetch(videoId, requestHeader));
    }

    /**
     * @return The result, or null if the fetch failed, or if it is not done and this is the main thread.
     */
    @Nullable
    public Boolean getResult() {
        if (!future.isDone()) {
            // Speed override can be called concurrently while prefetch is still running.
            // The main thread never waits, because the pitch and the speed overrides
            // of one video can each wait in turn, and Android shows an ANR after 5 seconds.
            if (Utils.isCurrentlyOnMainThread()) {
                Logger.printDebug(() -> "Fetch is not complete: " + videoId);
                return null;
            }
            Logger.printDebug(() -> "Waiting until fetch is complete: " + videoId);
        }
        return FutureUtils.getOrNull(future, MAX_MILLISECONDS_TO_WAIT_FOR_FETCH, "getResult: " + videoId);
    }

    public static GetMixPlaylistRequest fetchRequestIfNeeded(String videoId, Map<String, String> requestHeader) {
        cache.computeIfAbsent(
                Objects.requireNonNull(videoId),
                k -> new GetMixPlaylistRequest(videoId, requestHeader)
        );
        return cache.get(videoId);
    }

    @Nullable
    public static GetMixPlaylistRequest getRequestForVideoId(String videoId) {
        return cache.get(videoId);
    }

    private static Boolean parseResponse(JSONObject json) {
        try {
            JSONObject singleColumnWatchNextResults = json.getJSONObject("contents")
                    .getJSONObject("singleColumnWatchNextResults");
            if (!singleColumnWatchNextResults.has("playlist")) {
                return false;
            }
            JSONObject playlist = singleColumnWatchNextResults.getJSONObject("playlist")
                    .getJSONObject("playlist");
            if (!(playlist.getJSONArray("contents").get(0) instanceof JSONObject firstPlaylistContent)) {
                return false;
            }
            JSONObject navigationEndpoint = firstPlaylistContent.getJSONObject("playlistPanelVideoRenderer")
                    .getJSONObject("navigationEndpoint");

            // YouTube removed the "coWatchWatchEndpointWrapperCommand" wrapper and now returns
            // the watch endpoint directly under the navigation endpoint, which broke
            // music detection (https://github.com/MorpheApp/morphe-patches/issues/2936).
            // Support both the new direct path and the legacy wrapper path.
            JSONObject watchEndpoint = null;
            if (navigationEndpoint.has("watchEndpoint")) {
                watchEndpoint = navigationEndpoint.getJSONObject("watchEndpoint");
            } else if (navigationEndpoint.has("coWatchWatchEndpointWrapperCommand")) {
                watchEndpoint = navigationEndpoint.getJSONObject("coWatchWatchEndpointWrapperCommand")
                        .getJSONObject("watchEndpoint")
                        .getJSONObject("watchEndpoint");
            }

            if (watchEndpoint == null || !watchEndpoint.has("playerParams")) {
                return false;
            }

            return watchEndpoint.getString("playerParams").startsWith("8AUB");
        } catch (JSONException e) {
            Logger.printDebug(() -> "parseResponse failed: " + json, e);
        }

        return false;
    }

    private static Boolean fetch(String videoId, Map<String, String> requestHeader) {
        JSONObject json = PlaylistRoutes.send(PlaylistRoutes.GET_MIX_PLAYLIST, PlaylistRoutes.getMixPlaylistBody(videoId),
                requestHeader, "Get mix playlist, videoId: " + videoId);
        if (json != null) {
            return parseResponse(json);
        }
        return false;
    }
}
