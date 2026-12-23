/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.utils.requests;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.RequestErrors;
import app.morphe.extension.shared.requests.Route;
import app.morphe.extension.shared.utils.JsonUtils;

public class GetPlaylistItemsRequest {

    /**
     * A playlist has at most 5000 videos, and a page after the first has 60 videos.
     */
    private static final int MAX_PLAYLIST_PAGES = 100;

    private GetPlaylistItemsRequest() {
    }

    /**
     * @return The ids of the videos of all the pages of the playlist, with the id of their entry in the
     *         playlist if it's known, or null if the request failed. Only a failure of the first page
     *         returns null, as the videos of the other pages are still valid.
     */
    @Nullable
    public static Map<String, String> fetchVideoIds(String playlistId, Map<String, String> requestHeader) {
        Utils.verifyOffMainThread();
        final long startTime = System.currentTimeMillis();

        try {
            Map<String, String> videos = new HashMap<>();
            PagesResult result = fetchPages(PlaylistRoutes.BROWSE_PLAYLIST_VIDEO_IDS, playlistId, requestHeader,
                    (response, page) -> {
                        JSONArray contents = page.optJSONArray("contents");
                        for (JSONObject element : JsonUtils.objects(contents)) {
                            JSONObject renderer = JsonUtils.findObject(element, "playlistVideoRenderer");
                            String videoId = renderer == null ? "" : renderer.optString("videoId");
                            if (!videoId.isEmpty()) {
                                videos.put(videoId, renderer.optString("setVideoId"));
                            }
                        }
                        return true;
                    });
            if (result == PagesResult.FAILED) {
                return null;
            }
            Logger.printDebug(() -> "Fetched " + videos.size() + " video ids of playlist: " + playlistId);
            return videos;
        } catch (Exception ex) {
            RequestErrors.log("Playlist video ids request", ex);
        } finally {
            Logger.printDebug(() -> "playlist video ids fetch took: " + (System.currentTimeMillis() - startTime) + "ms");
        }
        return null;
    }

    enum PagesResult {
        /** The first page could not be fetched. */
        FAILED,
        /** A page after the first could not be fetched, or the callback stopped the pages. */
        PARTIAL,
        COMPLETE
    }

    interface PageCallback {
        /**
         * @param response Response the page is in. The response of the first page has the header of the playlist.
         * @param page     Renderer of the page, with the videos of the page in its contents.
         * @return Whether to fetch the next page.
         */
        boolean onPage(JSONObject response, JSONObject page);
    }

    /**
     * Fetches the pages of the videos of a playlist one after the other.
     *
     * @param route Browse route, whose field mask keeps the playlist video list renderers and their continuations.
     * @return Whether all pages were fetched. A page after the first that fails only stops the pages,
     *         as the videos of the pages before it are still valid.
     */
    static PagesResult fetchPages(Route.CompiledRoute route, String playlistId, Map<String, String> requestHeader,
                                  PageCallback callback) throws IOException, JSONException {
        JSONObject response = sendRequest(route, PlaylistRoutes.browsePlaylistBody(playlistId), requestHeader);
        if (response == null) {
            return PagesResult.FAILED;
        }

        JSONObject page = findPlaylistRenderer(response);
        for (int i = 0; page != null && i < MAX_PLAYLIST_PAGES; i++) {
            if (!callback.onPage(response, page)) {
                return PagesResult.PARTIAL;
            }

            JSONArray continuations = page.optJSONArray("continuations");
            if (continuations == null || continuations.length() == 0) {
                break;
            }
            response = sendRequest(route,
                    PlaylistRoutes.browseContinuationBody(continuations.getJSONObject(0)
                            .getJSONObject("nextContinuationData").getString("continuation")),
                    requestHeader);
            if (response == null) {
                return PagesResult.PARTIAL;
            }
            page = JsonUtils.findObject(response, "continuationContents", "playlistVideoListContinuation");
        }
        return PagesResult.COMPLETE;
    }

    @Nullable
    private static JSONObject sendRequest(Route.CompiledRoute route, byte[] requestBody, Map<String, String> requestHeader)
            throws IOException, JSONException {
        return PlaylistRoutes.sendOrThrow(route, requestBody, requestHeader, "Browse playlist");
    }

    @Nullable
    public static Map<String, String> fetch(String playlistId, Map<String, String> requestHeader) {
        JSONObject json = PlaylistRoutes.send(PlaylistRoutes.BROWSE_PLAYLIST, PlaylistRoutes.browsePlaylistBody(playlistId),
                requestHeader, "Get playlist items, playlistId: " + playlistId);
        return json == null ? null : parseResponse(json);
    }

    /**
     * @return The renderer of the first page of the videos, or null if the playlist has no videos.
     */
    @Nullable
    private static JSONObject findPlaylistRenderer(JSONObject json) throws JSONException {
        JSONObject contents = json.optJSONObject("contents");
        if (contents == null) {
            Logger.printDebug(() -> "JSON contents are missing, cannot parse response");
            return null;
        }
        JSONObject columnRenderer = contents.optJSONObject("singleColumnBrowseResultsRenderer");
        if (columnRenderer == null) {
            columnRenderer = contents.optJSONObject("twoColumnBrowseResultsRenderer");
        }
        if (columnRenderer == null) {
            return null;
        }

        JSONArray sectionContents = columnRenderer
                .getJSONArray("tabs")
                .getJSONObject(0)
                .getJSONObject("tabRenderer")
                .getJSONObject("content")
                .getJSONObject("sectionListRenderer")
                .getJSONArray("contents");

        for (int i = 0, length = sectionContents.length(); i < length; i++) {
            JSONObject section = sectionContents.getJSONObject(i);
            if (section.has("playlistVideoListRenderer")) {
                return section.getJSONObject("playlistVideoListRenderer");
            }
            if (section.has("itemSectionRenderer")) {
                JSONArray inner = section.getJSONObject("itemSectionRenderer").getJSONArray("contents");
                for (int j = 0, innerLength = inner.length(); j < innerLength; j++) {
                    JSONObject innerItem = inner.getJSONObject(j);
                    if (innerItem.has("playlistVideoListRenderer")) {
                        return innerItem.getJSONObject("playlistVideoListRenderer");
                    }
                }
            }
        }
        return null;
    }

    @Nullable
    private static Map<String, String> parseResponse(JSONObject json) {
        try {
            JSONObject playlistRenderer = findPlaylistRenderer(json);
            JSONArray playlistContents = playlistRenderer == null ? null : playlistRenderer.getJSONArray("contents");
            if (playlistContents == null) {
                return null;
            }

            Map<String, String> result = new HashMap<>();
            for (JSONObject element : JsonUtils.objects(playlistContents)) {
                JSONObject renderer = element.optJSONObject("playlistVideoRenderer");
                if (renderer == null) {
                    continue;
                }
                String videoId = renderer.optString("videoId");
                String setVideoId = renderer.optString("setVideoId");
                if (!videoId.isEmpty() && !setVideoId.isEmpty()) {
                    result.put(videoId, setVideoId);
                }
            }

            return result.isEmpty() ? null : result;
        } catch (JSONException e) {
            Logger.printException(() -> "parseResponse failed", e);
        }
        return null;
    }
}
