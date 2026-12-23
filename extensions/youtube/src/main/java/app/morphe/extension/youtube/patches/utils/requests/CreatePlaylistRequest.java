/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.utils.requests;

import static app.morphe.extension.shared.StringRef.str;

import android.util.Pair;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Future;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

public class CreatePlaylistRequest {
    private final Future<Pair<String, String>> future;

    private CreatePlaylistRequest(String videoId, Map<String, String> requestHeader) {
        this.future = Utils.submitOnBackgroundThread(() -> fetch(videoId, requestHeader));
    }

    @Nullable
    public Pair<String, String> getPlaylistId() {
        return PlaylistRoutes.getResult(future, "getPlaylistId");
    }

    public static CreatePlaylistRequest fetchRequestIfNeeded(String videoId, Map<String, String> requestHeader) {
        return new CreatePlaylistRequest(Objects.requireNonNull(videoId), requestHeader);
    }

    @Nullable
    private static String parseCreatePlaylistResponse(JSONObject json) {
        try {
            return json.getString("playlistId");
        } catch (JSONException e) {
            Logger.printException(() -> "parseCreatePlaylistResponse failed: " + json, e);
        }
        return null;
    }

    @Nullable
    private static String parseSetVideoIdResponse(JSONObject json) {
        try {
            Object secondaryContentsElement = json.getJSONObject("contents")
                    .getJSONObject("singleColumnWatchNextResults")
                    .getJSONObject("playlist")
                    .getJSONObject("playlist")
                    .getJSONArray("contents")
                    .get(0);

            if (secondaryContentsElement instanceof JSONObject elementJson) {
                return elementJson
                        .getJSONObject("playlistPanelVideoRenderer")
                        .getString("playlistSetVideoId");
            }
        } catch (JSONException e) {
            Logger.printException(() -> "parseSetVideoIdResponse failed: " + json, e);
        }
        return null;
    }

    @Nullable
    private static Pair<String, String> fetch(String videoId, Map<String, String> requestHeader) {
        JSONObject createPlaylistJson = PlaylistRoutes.send(PlaylistRoutes.CREATE_PLAYLIST,
                PlaylistRoutes.createPlaylistBody(videoId, str("morphe_queue_manager_playlist_title")),
                requestHeader, "Create playlist, videoId: " + videoId);
        String playlistId = createPlaylistJson == null ? null : parseCreatePlaylistResponse(createPlaylistJson);
        if (playlistId == null) {
            return null;
        }

        JSONObject setVideoIdJson = PlaylistRoutes.send(PlaylistRoutes.GET_SET_VIDEO_ID,
                PlaylistRoutes.getSetVideoIdBody(videoId, playlistId),
                requestHeader, "Get set video id, playlistId: " + playlistId);
        String setVideoId = setVideoIdJson == null ? null : parseSetVideoIdResponse(setVideoIdJson);
        return setVideoId == null ? null : new Pair<>(playlistId, setVideoId);
    }
}
