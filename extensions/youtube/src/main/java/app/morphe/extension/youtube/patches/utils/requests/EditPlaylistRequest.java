/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.utils.requests;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Future;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

public class EditPlaylistRequest {
    private final Future<String> future;

    private EditPlaylistRequest(
            String videoId,
            String playlistId,
            @Nullable String setVideoId,
            Map<String, String> requestHeader
    ) {
        this.future = Utils.submitOnBackgroundThread(() -> fetch(videoId, playlistId, setVideoId, requestHeader));
    }

    @Nullable
    public String getResult() {
        return PlaylistRoutes.getResult(future, "getResult");
    }

    public static EditPlaylistRequest fetchRequestIfNeeded(
            String videoId,
            String playlistId,
            @Nullable String setVideoId,
            Map<String, String> requestHeader
    ) {
        return new EditPlaylistRequest(Objects.requireNonNull(videoId), playlistId, setVideoId, requestHeader);
    }

    /**
     * Moves an entry of a playlist. Must be called off the main thread.
     *
     * @param predecessorSetVideoId The entry to move the video after,
     *                              or null to move the video to the start of the playlist.
     */
    public static void moveVideo(
            String playlistId,
            String setVideoId,
            @Nullable String predecessorSetVideoId,
            Map<String, String> requestHeader
    ) {
        JSONObject json = PlaylistRoutes.send(PlaylistRoutes.EDIT_PLAYLIST,
                PlaylistRoutes.moveVideoBody(playlistId, setVideoId, predecessorSetVideoId),
                requestHeader, "Move video, playlistId: " + playlistId + ", setVideoId: " + setVideoId);
        if (json != null && "STATUS_SUCCEEDED".equals(json.optString("status"))) {
            return;
        }
        Logger.printInfo(() -> "Could not move video in playlist: " + json);
    }

    @Nullable
    private static String parseResponse(JSONObject json, boolean remove) {
        try {
            if ("STATUS_SUCCEEDED".equals(json.getString("status"))) {
                if (remove) {
                    return "";
                }
                Object playlistEditResultsElement = json.getJSONArray("playlistEditResults").get(0);
                if (playlistEditResultsElement instanceof JSONObject elementJson) {
                    return elementJson
                            .getJSONObject("playlistEditVideoAddedResultData")
                            .getString("setVideoId");
                }
            }
        } catch (JSONException e) {
            Logger.printException(() -> "parseResponse failed: " + json, e);
        }
        return null;
    }

    @Nullable
    private static String fetch(
            String videoId,
            String playlistId,
            @Nullable String setVideoId,
            Map<String, String> requestHeader
    ) {
        JSONObject json = PlaylistRoutes.send(PlaylistRoutes.EDIT_PLAYLIST,
                PlaylistRoutes.editPlaylistBody(videoId, playlistId, setVideoId),
                requestHeader, "Edit playlist, videoId: " + videoId + ", playlistId: " + playlistId
                        + ", setVideoId: " + setVideoId);
        if (json != null) {
            return parseResponse(json, setVideoId != null && !setVideoId.isEmpty());
        }
        return null;
    }
}
