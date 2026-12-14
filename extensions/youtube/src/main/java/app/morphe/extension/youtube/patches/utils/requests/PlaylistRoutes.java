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
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.requests.Route;

public final class PlaylistRoutes {

    private static final String YT_API_URL = "https://youtubei.googleapis.com/youtubei/v1/";

    private static final int CLIENT_ID = 3;
    private static final String CLIENT_NAME = "ANDROID";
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

    private static JSONObject androidContext() throws JSONException {
        JSONObject client = new JSONObject();
        client.put("clientName", CLIENT_NAME);
        client.put("clientVersion", CLIENT_VERSION);
        client.put("deviceMake", Build.MANUFACTURER);
        client.put("deviceModel", Build.MODEL);
        client.put("osName", "Android");
        client.put("osVersion", Build.VERSION.RELEASE);
        client.put("androidSdkVersion", Build.VERSION.SDK_INT);
        Locale localeDefault = Locale.getDefault();
        client.put("hl", localeDefault.getLanguage());
        client.put("gl", localeDefault.getCountry());

        JSONObject context = new JSONObject();
        context.put("client", client);
        return context;
    }

    private static JSONObject getBaseContentJson() throws JSONException {
        JSONObject body = new JSONObject();
        body.put("context", androidContext());
        body.put("contentCheckOk", true);
        body.put("racyCheckOk", true);
        return body;
    }

    public static byte[] createPlaylistBody(String videoId, String title) {
        try {
            JSONObject body = getBaseContentJson();
            body.put("params", "CAQ%3D");
            body.put("title", title);
            JSONArray videoIds = new JSONArray();
            videoIds.put(videoId);
            body.put("videoIds", videoIds);
            return body.toString().getBytes(StandardCharsets.UTF_8);
        } catch (JSONException ex) {
            Logger.printException(() -> "createPlaylistBody failed", ex);
        }
        return new byte[0];
    }

    public static byte[] getSetVideoIdBody(String videoId, String playlistId) {
        return getSetVideoIdBody(videoId, playlistId, null);
    }

    /** Localized display metadata, while existing playlist-edit callers keep their context. */
    public static byte[] getSetVideoIdBody(String videoId, String playlistId, @Nullable Locale locale) {
        try {
            JSONObject body = getBaseContentJson();
            if (locale != null) {
                JSONObject client = body.getJSONObject("context").getJSONObject("client");
                client.put("hl", locale.toLanguageTag());
                client.put("gl", locale.getCountry());
            }
            body.put("videoId", videoId);
            body.put("playlistId", playlistId);
            return body.toString().getBytes(StandardCharsets.UTF_8);
        } catch (JSONException ex) {
            Logger.printException(() -> "getSetVideoIdBody failed", ex);
        }
        return new byte[0];
    }

    public static byte[] editPlaylistBody(String videoId, String playlistId, String setVideoId) {
        try {
            JSONObject body = getBaseContentJson();
            body.put("playlistId", playlistId);

            JSONObject action = new JSONObject();
            if (setVideoId != null && !setVideoId.isEmpty()) {
                action.put("action", "ACTION_REMOVE_VIDEO");
                action.put("setVideoId", setVideoId);
            } else {
                action.put("action", "ACTION_ADD_VIDEO");
                action.put("addedVideoId", videoId);
            }
            JSONArray actions = new JSONArray();
            actions.put(action);
            body.put("actions", actions);
            return body.toString().getBytes(StandardCharsets.UTF_8);
        } catch (JSONException ex) {
            Logger.printException(() -> "editPlaylistBody failed", ex);
        }
        return new byte[0];
    }

    /**
     * Removes several entries of a playlist with one request.
     *
     * @param setVideoIds Entries to remove by their id in the playlist.
     * @param videoIds    Videos to remove whose entry id is not known. Every entry of such a video is removed.
     */
    public static byte[] removeVideosBody(String playlistId, Collection<String> setVideoIds, Collection<String> videoIds) {
        try {
            JSONObject body = getBaseContentJson();
            body.put("playlistId", playlistId);

            JSONArray actions = new JSONArray();
            for (String setVideoId : setVideoIds) {
                JSONObject action = new JSONObject();
                action.put("action", "ACTION_REMOVE_VIDEO");
                action.put("setVideoId", setVideoId);
                actions.put(action);
            }
            for (String videoId : videoIds) {
                JSONObject action = new JSONObject();
                action.put("action", "ACTION_REMOVE_VIDEO_BY_VIDEO_ID");
                action.put("removedVideoId", videoId);
                actions.put(action);
            }
            body.put("actions", actions);
            return body.toString().getBytes(StandardCharsets.UTF_8);
        } catch (JSONException ex) {
            Logger.printException(() -> "removeVideosBody failed", ex);
        }
        return new byte[0];
    }

    public static byte[] removeLikeBody(String videoId) {
        try {
            JSONObject body = getBaseContentJson();
            JSONObject target = new JSONObject();
            target.put("videoId", videoId);
            body.put("target", target);
            return body.toString().getBytes(StandardCharsets.UTF_8);
        } catch (JSONException ex) {
            Logger.printException(() -> "removeLikeBody failed", ex);
        }
        return new byte[0];
    }

    /**
     * @param predecessorSetVideoId The entry to move the video after,
     *                              or null to move the video to the start of the playlist.
     */
    public static byte[] moveVideoBody(String playlistId, String setVideoId, @Nullable String predecessorSetVideoId) {
        try {
            JSONObject body = getBaseContentJson();
            body.put("playlistId", playlistId);

            JSONObject action = new JSONObject();
            action.put("action", "ACTION_MOVE_VIDEO_AFTER");
            action.put("setVideoId", setVideoId);
            // Without a predecessor the video is moved to the start.
            // ACTION_MOVE_VIDEO_TO_BEGINNING fails with code 500.
            if (predecessorSetVideoId != null) {
                action.put("movedSetVideoIdPredecessor", predecessorSetVideoId);
            }
            JSONArray actions = new JSONArray();
            actions.put(action);
            body.put("actions", actions);
            return body.toString().getBytes(StandardCharsets.UTF_8);
        } catch (JSONException ex) {
            Logger.printException(() -> "moveVideoBody failed", ex);
        }
        return new byte[0];
    }

    public static byte[] getPlaylistsBody(String playlistId) {
        try {
            JSONObject body = getBaseContentJson();
            body.put("playlistId", playlistId);
            body.put("excludeWatchLater", false);
            return body.toString().getBytes(StandardCharsets.UTF_8);
        } catch (JSONException ex) {
            Logger.printException(() -> "getPlaylistsBody failed", ex);
        }
        return new byte[0];
    }

    public static byte[] videoBody(String videoId) {
        try {
            JSONObject body = getBaseContentJson();
            body.put("videoId", videoId);
            return body.toString().getBytes(StandardCharsets.UTF_8);
        } catch (JSONException ex) {
            Logger.printException(() -> "videoBody failed", ex);
        }
        return new byte[0];
    }

    public static byte[] getMixPlaylistBody(String videoId) {
        try {
            JSONObject body = getBaseContentJson();
            body.put("videoId", videoId);
            body.put("playlistId", "RD" + videoId);
            return body.toString().getBytes(StandardCharsets.UTF_8);
        } catch (JSONException ex) {
            Logger.printException(() -> "getMixPlaylistBody failed", ex);
        }
        return new byte[0];
    }

    public static byte[] browsePlaylistBody(String playlistId) {
        try {
            JSONObject body = new JSONObject();
            body.put("context", androidContext());
            body.put("browseId", "VL" + playlistId);
            return body.toString().getBytes(StandardCharsets.UTF_8);
        } catch (JSONException ex) {
            Logger.printException(() -> "browsePlaylistBody failed", ex);
        }
        return new byte[0];
    }

    public static byte[] browseContinuationBody(String continuation) {
        try {
            JSONObject body = new JSONObject();
            body.put("context", androidContext());
            body.put("continuation", continuation);
            return body.toString().getBytes(StandardCharsets.UTF_8);
        } catch (JSONException ex) {
            Logger.printException(() -> "browseContinuationBody failed", ex);
        }
        return new byte[0];
    }

    public static byte[] savePlaylistBody(String playlistId, String libraryId) {
        try {
            JSONObject body = getBaseContentJson();
            body.put("playlistId", playlistId);

            JSONObject action = new JSONObject();
            action.put("action", "ACTION_ADD_PLAYLIST");
            action.put("addedFullListId", libraryId);
            JSONArray actions = new JSONArray();
            actions.put(action);
            body.put("actions", actions);
            return body.toString().getBytes(StandardCharsets.UTF_8);
        } catch (JSONException ex) {
            Logger.printException(() -> "savePlaylistBody failed", ex);
        }
        return new byte[0];
    }

    public static String getUserAgent() {
        return String.format(Locale.US,
                "%s/%s (Linux; U; Android %s; %s; %s Build/%s)",
                PACKAGE_NAME, CLIENT_VERSION, Build.VERSION.RELEASE,
                Locale.getDefault(), Build.MODEL, Build.ID);
    }

    public static HttpURLConnection getConnection(Route.CompiledRoute route, Map<String, String> authHeaders) throws IOException {
        HttpURLConnection connection = Requester.getConnectionFromCompiledRoute(YT_API_URL, route);
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setRequestProperty("User-Agent", getUserAgent());
        connection.setRequestProperty("X-YouTube-Client-Name", String.valueOf(CLIENT_ID));
        connection.setRequestProperty("X-YouTube-Client-Version", CLIENT_VERSION);
        connection.setRequestProperty("X-GOOG-API-FORMAT-VERSION", "2");
        connection.setUseCaches(false);
        connection.setDoOutput(true);
        connection.setConnectTimeout(CONNECTION_TIMEOUT_MILLISECONDS);
        connection.setReadTimeout(CONNECTION_TIMEOUT_MILLISECONDS);

        if (authHeaders != null) {
            for (Map.Entry<String, String> entry : authHeaders.entrySet()) {
                String value = entry.getValue();
                if (value != null && !value.isEmpty()) {
                    connection.setRequestProperty(entry.getKey(), value);
                }
            }
        }

        return connection;
    }

    /**
     * @param name The name of the result in the log.
     * @return The result of a playlist request, or null if it failed or did not finish in time.
     */
    @Nullable
    static <T> T getResult(Future<T> future, String name) {
        try {
            Logger.printExceptionIfDebug(() -> !future.isDone() && Utils.isCurrentlyOnMainThread()
                    ? "Debug: Blocking main thread"
                    : null);
            return future.get(MAX_MILLISECONDS_TO_WAIT_FOR_FETCH, TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            Logger.printInfo(() -> name + " timed out", ex);
        } catch (InterruptedException ex) {
            Logger.printException(() -> name + " interrupted", ex);
            Thread.currentThread().interrupt();
        } catch (ExecutionException ex) {
            Logger.printException(() -> name + " failure", ex);
        }
        return null;
    }

    static void handleConnectionError(String message, @Nullable Exception ex) {
        Logger.printInfo(() -> message, ex);
    }
}
