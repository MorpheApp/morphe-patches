/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.utils.requests;

import android.os.Build;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Future;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.FutureUtils;
import app.morphe.extension.shared.requests.RequestErrors;
import app.morphe.extension.shared.requests.Route;

public final class PlaylistRoutes {

    private static final String CLIENT_VERSION = "20.26.46";
    private static final String PACKAGE_NAME = "com.google.android.youtube";

    private static final int CONNECTION_TIMEOUT_MILLISECONDS = 10 * 1000;

    private static final int MAX_MILLISECONDS_TO_WAIT_FOR_FETCH = 20 * 1000;

    public static final Route.CompiledRoute CREATE_PLAYLIST = new Route(
            Route.Method.POST, "playlist/create?prettyPrint=false"
    ).compile();

    public static final Route.CompiledRoute GET_SET_VIDEO_ID = new Route(
            Route.Method.POST, "next?prettyPrint=false"
    ).compile();

    public static final Route.CompiledRoute EDIT_PLAYLIST = new Route(
            Route.Method.POST, "browse/edit_playlist?fields=status,playlistEditResults"
    ).compile();

    /**
     * Removes the like of a video, which also removes the video from the liked videos.
     */
    public static final Route.CompiledRoute REMOVE_LIKE = new Route(
            Route.Method.POST, "like/removelike?prettyPrint=false"
    ).compile();

    public static final Route.CompiledRoute GET_PLAYLISTS = new Route(
            Route.Method.POST, "playlist/get_add_to_playlist?prettyPrint=false"
    ).compile();

    public static final Route.CompiledRoute BROWSE_PLAYLIST = new Route(
            Route.Method.POST, "browse?prettyPrint=false"
    ).compile();

    private static final String PLAYLIST_VIDEO_FIELDS =
            "contents.playlistVideoRenderer(videoId,setVideoId),continuations";
    private static final String PLAYLIST_VIDEO_LIST_FIELDS =
            "playlistVideoListRenderer(" + PLAYLIST_VIDEO_FIELDS + ")";

    /**
     * The ids of the videos of a playlist. Without the mask, a page of 20 videos is about 2 MB.
     */
    public static final Route.CompiledRoute BROWSE_PLAYLIST_VIDEO_IDS = new Route(
            Route.Method.POST,
            "browse?fields=contents.singleColumnBrowseResultsRenderer.tabs.tabRenderer.content.sectionListRenderer"
                    + ".contents(" + PLAYLIST_VIDEO_LIST_FIELDS + ",itemSectionRenderer.contents." + PLAYLIST_VIDEO_LIST_FIELDS + ")"
                    + ",continuationContents.playlistVideoListContinuation(" + PLAYLIST_VIDEO_FIELDS + ")&prettyPrint=false"
    ).compile();

    private static final String PLAYLIST_SEARCH_VIDEO_FIELDS =
            "contents.playlistVideoRenderer(videoId,title,thumbnail,lengthText,shortBylineText.runs.text,videoInfo)"
                    + ",continuations";
    private static final String PLAYLIST_SEARCH_VIDEO_LIST_FIELDS =
            "playlistVideoListRenderer(" + PLAYLIST_SEARCH_VIDEO_FIELDS + ")";

    /**
     * The title of a playlist, and the videos of a playlist with what is shown of them in the playlist.
     */
    public static final Route.CompiledRoute BROWSE_PLAYLIST_SEARCH_VIDEOS = new Route(
            Route.Method.POST,
            "browse?fields=header.pageHeaderRenderer.pageTitle"
                    + ",contents.singleColumnBrowseResultsRenderer.tabs.tabRenderer.content.sectionListRenderer"
                    + ".contents(" + PLAYLIST_SEARCH_VIDEO_LIST_FIELDS + ",itemSectionRenderer.contents." + PLAYLIST_SEARCH_VIDEO_LIST_FIELDS + ")"
                    + ",continuationContents.playlistVideoListContinuation(" + PLAYLIST_SEARCH_VIDEO_FIELDS + ")&prettyPrint=false"
    ).compile();

    // A field the renderer does not have fails the whole request with code 400.
    private static final String PLAYLIST_CLEANUP_VIDEO_FIELDS =
            "contents.playlistVideoRenderer(videoId,setVideoId,isPlayable,navigationEndpoint,thumbnailOverlays)"
                    + ",continuations";
    private static final String PLAYLIST_CLEANUP_VIDEO_LIST_FIELDS =
            "playlistVideoListRenderer(" + PLAYLIST_CLEANUP_VIDEO_FIELDS + ")";

    /**
     * The header of a playlist, with its title and whether the user owns it,
     * and the fields of each video that the playlist cleanup decides by.
     */
    public static final Route.CompiledRoute BROWSE_PLAYLIST_CLEANUP_VIDEOS = new Route(
            Route.Method.POST,
            "browse?fields=header"
                    + ",contents.singleColumnBrowseResultsRenderer.tabs.tabRenderer.content.sectionListRenderer"
                    + ".contents(" + PLAYLIST_CLEANUP_VIDEO_LIST_FIELDS + ",itemSectionRenderer.contents." + PLAYLIST_CLEANUP_VIDEO_LIST_FIELDS + ")"
                    + ",continuationContents.playlistVideoListContinuation(" + PLAYLIST_CLEANUP_VIDEO_FIELDS + ")&prettyPrint=false"
    ).compile();

    public static final Route.CompiledRoute GET_MIX_PLAYLIST = new Route(
            Route.Method.POST,
            "next" +
                    "?fields=contents.singleColumnWatchNextResults." +
                    "playlist.playlist.contents.playlistPanelVideoRenderer." +
                    "navigationEndpoint.coWatchWatchEndpointWrapperCommand." +
                    "watchEndpoint.watchEndpoint.playerParams" +
                    ",contents.singleColumnWatchNextResults." +
                    "playlist.playlist.contents.playlistPanelVideoRenderer." +
                    "navigationEndpoint.watchEndpoint.playerParams" +
                    "&prettyPrint=false"
    ).compile();

    /**
     * The urls that report the playback of a video, which add the video to the watch history.
     */
    public static final Route.CompiledRoute GET_PLAYBACK_TRACKING = new Route(
            Route.Method.POST, "player?fields=playbackTracking,videoDetails.lengthSeconds&prettyPrint=false"
    ).compile();

    private PlaylistRoutes() {
    }

    private static byte[] createBody(@Nullable Locale locale, InnertubeRequests.BodyWriter writer) {
        return InnertubeRequests.createBody(body -> {
            body.put("context", InnertubeRequests.createContext(
                    InnertubeRequests.createAndroidClient(CLIENT_VERSION, locale)));
            writer.write(body);
        });
    }

    /**
     * A body that also asks for videos the server otherwise wants a confirmation for.
     */
    private static byte[] createVideoBody(@Nullable Locale locale, InnertubeRequests.BodyWriter writer) {
        return createBody(locale, body -> {
            body.put("contentCheckOk", true);
            body.put("racyCheckOk", true);
            writer.write(body);
        });
    }

    public static byte[] createPlaylistBody(String videoId, String title) {
        return createVideoBody(null, body -> {
            body.put("params", "CAQ%3D");
            body.put("title", title);
            body.put("videoIds", new JSONArray().put(videoId));
        });
    }

    public static byte[] getSetVideoIdBody(String videoId, String playlistId) {
        return getSetVideoIdBody(videoId, playlistId, null);
    }

    /** Localized display metadata, while existing playlist-edit callers keep their context. */
    public static byte[] getSetVideoIdBody(String videoId, String playlistId, @Nullable Locale locale) {
        return createVideoBody(locale, body -> {
            body.put("videoId", videoId);
            body.put("playlistId", playlistId);
        });
    }

    public static byte[] editPlaylistBody(String videoId, String playlistId, @Nullable String setVideoId) {
        return createVideoBody(null, body -> {
            body.put("playlistId", playlistId);
            body.put("actions", new JSONArray().put(setVideoId != null && !setVideoId.isEmpty()
                    ? createAction("ACTION_REMOVE_VIDEO", "setVideoId", setVideoId)
                    : createAction("ACTION_ADD_VIDEO", "addedVideoId", videoId)));
        });
    }

    private static JSONObject createAction(String action, String key, String value) throws JSONException {
        return new JSONObject().put("action", action).put(key, value);
    }

    /**
     * Removes several entries of a playlist with one request.
     *
     * @param setVideoIds Entries to remove by their id in the playlist.
     * @param videoIds    Videos to remove whose entry id is not known. Every entry of such a video is removed.
     */
    public static byte[] removeVideosBody(String playlistId, Collection<String> setVideoIds, Collection<String> videoIds) {
        return createVideoBody(null, body -> {
            JSONArray actions = new JSONArray();
            for (String setVideoId : setVideoIds) {
                actions.put(createAction("ACTION_REMOVE_VIDEO", "setVideoId", setVideoId));
            }
            for (String videoId : videoIds) {
                actions.put(createAction("ACTION_REMOVE_VIDEO_BY_VIDEO_ID", "removedVideoId", videoId));
            }
            body.put("playlistId", playlistId);
            body.put("actions", actions);
        });
    }

    public static byte[] removeLikeBody(String videoId) {
        return createVideoBody(null, body -> body.put("target", new JSONObject().put("videoId", videoId)));
    }

    /**
     * @param predecessorSetVideoId The entry to move the video after,
     *                              or null to move the video to the start of the playlist.
     */
    public static byte[] moveVideoBody(String playlistId, String setVideoId, @Nullable String predecessorSetVideoId) {
        return createVideoBody(null, body -> {
            JSONObject action = createAction("ACTION_MOVE_VIDEO_AFTER", "setVideoId", setVideoId);
            // Without a predecessor the video is moved to the start.
            // ACTION_MOVE_VIDEO_TO_BEGINNING fails with code 500.
            if (predecessorSetVideoId != null) {
                action.put("movedSetVideoIdPredecessor", predecessorSetVideoId);
            }
            body.put("playlistId", playlistId);
            body.put("actions", new JSONArray().put(action));
        });
    }

    public static byte[] getPlaylistsBody(String playlistId) {
        return createVideoBody(null, body -> {
            body.put("playlistId", playlistId);
            body.put("excludeWatchLater", false);
        });
    }

    public static byte[] videoBody(String videoId) {
        return createVideoBody(null, body -> body.put("videoId", videoId));
    }

    public static byte[] getMixPlaylistBody(String videoId) {
        return getSetVideoIdBody(videoId, "RD" + videoId);
    }

    public static byte[] browsePlaylistBody(String playlistId) {
        return createBody(null, body -> body.put("browseId", "VL" + playlistId));
    }

    public static byte[] browseContinuationBody(String continuation) {
        return createBody(null, body -> body.put("continuation", continuation));
    }

    /**
     * @param playlistId      The playlist to add the videos to.
     * @param addedPlaylistId The playlist whose videos are added.
     */
    public static byte[] savePlaylistBody(String playlistId, String addedPlaylistId) {
        return createVideoBody(null, body -> {
            body.put("playlistId", playlistId);
            body.put("actions", new JSONArray().put(
                    createAction("ACTION_ADD_PLAYLIST", "addedFullListId", addedPlaylistId)));
        });
    }

    public static String getUserAgent() {
        return String.format(Locale.US,
                "%s/%s (Linux; U; Android %s; %s; %s Build/%s)",
                PACKAGE_NAME, CLIENT_VERSION, Build.VERSION.RELEASE,
                Locale.getDefault(), Build.MODEL, Build.ID);
    }

    public static HttpURLConnection getConnection(Route.CompiledRoute route, @Nullable Map<String, String> authHeaders) throws IOException {
        return InnertubeRequests.getAndroidConnection(
                route, getUserAgent(), CLIENT_VERSION, CONNECTION_TIMEOUT_MILLISECONDS, authHeaders);
    }

    /**
     * @param name The name of the request in the log.
     * @return The response, or null if the server did not accept the request.
     */
    @Nullable
    static JSONObject sendOrThrow(Route.CompiledRoute route, byte[] requestBody, @Nullable Map<String, String> authHeaders,
                                  String name) throws IOException, JSONException {
        return InnertubeRequests.send(getConnection(route, authHeaders), requestBody, name);
    }

    /**
     * Must be called off the main thread.
     *
     * @param name The name of the request in the log.
     * @return The response, or null if the request failed.
     */
    @Nullable
    static JSONObject send(Route.CompiledRoute route, byte[] requestBody, @Nullable Map<String, String> authHeaders,
                           String name) {
        Utils.verifyOffMainThread();

        final long startTime = System.currentTimeMillis();
        Logger.printDebug(() -> "Sending request: " + name);

        try {
            return sendOrThrow(route, requestBody, authHeaders, name);
        } catch (Exception ex) {
            RequestErrors.log(name, ex);
        } finally {
            Logger.printDebug(() -> name + " took: " + (System.currentTimeMillis() - startTime) + "ms");
        }
        return null;
    }

    /**
     * @param name The name of the result in the log.
     * @return The result of a playlist request, or null if it failed or did not finish in time.
     */
    @Nullable
    static <T> T getResult(Future<T> future, String name) {
        Logger.printExceptionIfDebug(() -> !future.isDone() && Utils.isCurrentlyOnMainThread()
                ? "Debug: Blocking main thread"
                : null);
        return FutureUtils.getOrNull(future, MAX_MILLISECONDS_TO_WAIT_FOR_FETCH, name);
    }
}
