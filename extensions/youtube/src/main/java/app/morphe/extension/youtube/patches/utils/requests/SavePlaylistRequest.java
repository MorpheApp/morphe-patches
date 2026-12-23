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

public class SavePlaylistRequest {
    private final Future<Boolean> future;

    private SavePlaylistRequest(String playlistId, String libraryId, Map<String, String> requestHeader) {
        this.future = Utils.submitOnBackgroundThread(() -> fetch(playlistId, libraryId, requestHeader));
    }

    @Nullable
    public Boolean getResult() {
        return PlaylistRoutes.getResult(future, "getResult");
    }

    public static SavePlaylistRequest fetchRequestIfNeeded(
            String playlistId,
            String libraryId,
            Map<String, String> requestHeader
    ) {
        return new SavePlaylistRequest(Objects.requireNonNull(playlistId), libraryId, requestHeader);
    }

    @Nullable
    private static Boolean parseResponse(JSONObject json) {
        try {
            return "STATUS_SUCCEEDED".equals(json.getString("status"));
        } catch (JSONException e) {
            Logger.printException(() -> "parseResponse failed: " + json, e);
        }
        return null;
    }

    @Nullable
    private static Boolean fetch(
            String playlistId,
            String libraryId,
            Map<String, String> requestHeader
    ) {
        Objects.requireNonNull(libraryId);
        JSONObject json = PlaylistRoutes.send(PlaylistRoutes.EDIT_PLAYLIST,
                PlaylistRoutes.savePlaylistBody(libraryId, playlistId),
                requestHeader, "Save playlist, playlistId: " + playlistId + ", libraryId: " + libraryId);
        if (json != null) {
            return parseResponse(json);
        }
        return null;
    }
}
