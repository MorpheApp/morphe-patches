/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.utils.requests;

import android.util.Pair;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Future;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

public class GetPlaylistsRequest {
    public static final Map<String, GetPlaylistsRequest> cache = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(50));

    private final Future<List<Pair<String, String>>> future;

    private GetPlaylistsRequest(String playlistId, Map<String, String> requestHeader) {
        this.future = Utils.submitOnBackgroundThread(() -> fetch(playlistId, requestHeader));
    }

    @Nullable
    public List<Pair<String, String>> getPlaylists() {
        return PlaylistRoutes.getResult(future, "getPlaylists");
    }

    public static void clear() {
        cache.clear();
    }

    public static GetPlaylistsRequest fetchRequestIfNeeded(String playlistId, Map<String, String> requestHeader) {
        return cache.computeIfAbsent(
                Objects.requireNonNull(playlistId),
                k -> new GetPlaylistsRequest(playlistId, requestHeader)
        );
    }

    @Nullable
    private static List<Pair<String, String>> parseResponse(JSONObject json) {
        try {
            Object addToPlaylistRendererElement = json.getJSONArray("contents").get(0);
            if (addToPlaylistRendererElement instanceof JSONObject addToPlaylistRendererObj) {
                JSONArray playlistsJsonArray = addToPlaylistRendererObj
                        .getJSONObject("addToPlaylistRenderer")
                        .getJSONArray("playlists");

                int playlistsLength = playlistsJsonArray.length();
                List<Pair<String, String>> playlists = new ArrayList<>(playlistsLength);

                for (int i = 0; i < playlistsLength; i++) {
                    Object elementsElement = playlistsJsonArray.get(i);
                    if (elementsElement instanceof JSONObject elementJson) {
                        JSONObject renderer = elementJson.getJSONObject("playlistAddToOptionRenderer");
                        String id = renderer.getString("playlistId");
                        String title = ((JSONObject) renderer.getJSONObject("title")
                                .getJSONArray("runs")
                                .get(0))
                                .getString("text");
                        playlists.add(new Pair<>(id, title));
                    }
                }

                if (!playlists.isEmpty()) {
                    return playlists;
                }
            }
        } catch (JSONException e) {
            Logger.printException(() -> "parseResponse failed: " + json, e);
        }
        return null;
    }

    @Nullable
    private static List<Pair<String, String>> fetch(String playlistId, Map<String, String> requestHeader) {
        JSONObject json = PlaylistRoutes.send(PlaylistRoutes.GET_PLAYLISTS, PlaylistRoutes.getPlaylistsBody(playlistId),
                requestHeader, "Get playlists, playlistId: " + playlistId);
        if (json != null) {
            return parseResponse(json);
        }
        return null;
    }
}
