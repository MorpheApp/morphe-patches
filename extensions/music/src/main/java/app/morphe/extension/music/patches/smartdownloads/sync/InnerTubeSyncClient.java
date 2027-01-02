/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7246
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.smartdownloads.sync;

import android.os.Build;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.music.shared.WebRequests;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.InnertubeText;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.requests.Route;

/**
 * Reads and writes the backup playlist of an account. All requests of one client are sent for the same account.
 * <p>
 * The response of a request is never logged, as it has the playlists and the songs of the user.
 */
final class InnerTubeSyncClient {

    static final class StatusException extends IOException {
        final int status;

        StatusException(int status) {
            super("Request failed with status: " + status);
            this.status = status;
        }
    }

    /**
     * The headers of the account are only sent to this url.
     */
    static final String YT_API_URL = "https://youtubei.googleapis.com/youtubei/v1/";

    private static final Route.CompiledRoute BROWSE = new Route(
            Route.Method.POST, "browse?prettyPrint=false").compile();
    private static final Route.CompiledRoute CREATE_PLAYLIST = new Route(
            Route.Method.POST, "playlist/create?prettyPrint=false").compile();
    private static final Route.CompiledRoute EDIT_PLAYLIST = new Route(
            Route.Method.POST, "browse/edit_playlist?prettyPrint=false").compile();

    private static final String CLIENT_NAME = "ANDROID_MUSIC";
    private static final int CLIENT_ID = 21;

    private static final String LIBRARY_PLAYLISTS_BROWSE_ID = "FEmusic_liked_playlists";
    static final String PLAYLIST_BROWSE_ID_PREFIX = "VL";
    /**
     * Other devices find the playlist by its title, so it's not translated.
     */
    static final String PLAYLIST_TITLE = "Morphe Smart Downloads Backup";
    private static final String PRIVATE = "PRIVATE";

    private static final int MAX_LIBRARY_PAGES = 20;
    private static final int CONNECT_TIMEOUT_MILLISECONDS = 15_000;
    private static final int READ_TIMEOUT_MILLISECONDS = 20_000;

    private final Map<String, String> accountHeaders;

    InnerTubeSyncClient(Map<String, String> accountHeaders) {
        this.accountHeaders = accountHeaders;
    }

    /**
     * @return Ids of the playlists in the library that have the title of a backup.
     */
    Set<String> findPlaylistIds() throws IOException, JSONException {
        Set<String> playlistIds = new LinkedHashSet<>();
        JSONObject body = createBody().put("browseId", LIBRARY_PLAYLISTS_BROWSE_ID);
        for (int page = 0; page < MAX_LIBRARY_PAGES; page++) {
            JSONObject response = post(BROWSE, body);
            addPlaylistIds(response, playlistIds);
            if (!playlistIds.isEmpty()) break;

            List<JSONObject> continuations = new ArrayList<>();
            WebRequests.collectRenderers(response, "nextContinuationData", continuations);
            if (continuations.isEmpty()) break;
            body = createBody().put("continuation", continuations.get(0).optString("continuation"));
        }
        return playlistIds;
    }

    /**
     * @return The backup, or null if the account cannot open the playlist or it has no backup that can be read.
     */
    @Nullable
    SmartSyncPayload readBackup(String playlistId) throws IOException, JSONException {
        JSONObject response;
        try {
            response = post(BROWSE, createBody().put("browseId", PLAYLIST_BROWSE_ID_PREFIX + playlistId));
        } catch (StatusException ex) {
            switch (ex.status) {
                case Requester.HTTP_STATUS_CODE_BAD_REQUEST,
                     Requester.HTTP_STATUS_CODE_FORBIDDEN,
                     Requester.HTTP_STATUS_CODE_NOT_FOUND -> {
                    Logger.printInfo(() -> "Playlist cannot be opened", ex);
                    return null;
                }
                default -> throw ex;
            }
        }
        String description = findDescription(response);
        return description == null ? null : SmartSyncPayload.decode(description);
    }

    /**
     * @return The id of the new playlist.
     */
    String createBackup(String description) throws IOException, JSONException {
        JSONObject response = post(CREATE_PLAYLIST, createBody()
                .put("title", PLAYLIST_TITLE)
                .put("privacyStatus", PRIVATE)
                .put("description", description));
        String playlistId = withoutPrefix(response.optString("playlistId"));
        if (playlistId.isEmpty()) throw new IOException("Playlist was not created");
        return playlistId;
    }

    /**
     * Also makes the playlist private again, if the user shared it.
     */
    void updateBackup(String playlistId, String description) throws IOException, JSONException {
        JSONObject response = post(EDIT_PLAYLIST, createBody()
                .put("playlistId", playlistId)
                .put("actions", new JSONArray()
                        .put(new JSONObject()
                                .put("action", "ACTION_SET_PLAYLIST_PRIVACY")
                                .put("playlistPrivacy", PRIVATE))
                        .put(new JSONObject()
                                .put("action", "ACTION_SET_PLAYLIST_DESCRIPTION")
                                .put("playlistDescription", description))));
        String status = response.optString("status");
        if (!status.equals("STATUS_SUCCEEDED")) throw new IOException("Playlist was not changed: " + status);
    }

    private static JSONObject createBody() throws JSONException {
        return new JSONObject().put("context", new JSONObject().put("client", new JSONObject()
                .put("clientName", CLIENT_NAME)
                .put("clientVersion", Utils.getAppVersionName())
                .put("hl", Requester.getAppLocale().getLanguage())));
    }

    private JSONObject post(Route.CompiledRoute route, JSONObject body) throws IOException {
        HttpURLConnection connection = Requester.getConnectionFromCompiledRoute(YT_API_URL, route);
        try {
            String appVersion = Utils.getAppVersionName();
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("User-Agent", "com.google.android.apps.youtube.music/"
                    + appVersion + " (Linux; U; Android " + Build.VERSION.RELEASE + ") gzip");
            // Not a typo. "Client-Name" uses the client type id.
            connection.setRequestProperty("X-YouTube-Client-Name", String.valueOf(CLIENT_ID));
            connection.setRequestProperty("X-YouTube-Client-Version", appVersion);
            Requester.setHeaders(connection, accountHeaders);
            // A redirect could send the headers of the account to another host.
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setDoOutput(true);
            connection.setConnectTimeout(CONNECT_TIMEOUT_MILLISECONDS);
            connection.setReadTimeout(READ_TIMEOUT_MILLISECONDS);
            Requester.writeBody(connection, body.toString().getBytes(StandardCharsets.UTF_8));

            final int status = connection.getResponseCode();
            if (status != Requester.HTTP_STATUS_CODE_SUCCESS) throw new StatusException(status);
            return Requester.parseJSONObject(connection);
        } catch (JSONException ex) {
            // Without the cause, as its message can have the whole response.
            throw new IOException("Response is not JSON");
        } finally {
            connection.disconnect();
        }
    }

    private static void addPlaylistIds(@Nullable Object node, Set<String> playlistIds) {
        if (node instanceof JSONObject object) {
            if (PLAYLIST_TITLE.equals(getText(object.opt("title")))) {
                // Not any id in the item, as its menu can have the id of a mix of the playlist.
                String playlistId = object.optString("playlistId");
                if (playlistId.isEmpty()) playlistId = findPlaylistBrowseId(object);
                if (playlistId != null) playlistIds.add(withoutPrefix(playlistId));
            }
            for (Iterator<String> keys = object.keys(); keys.hasNext(); ) {
                addPlaylistIds(object.opt(keys.next()), playlistIds);
            }
        } else if (node instanceof JSONArray array) {
            for (int i = 0; i < array.length(); i++) {
                addPlaylistIds(array.opt(i), playlistIds);
            }
        }
    }

    @Nullable
    private static String findPlaylistBrowseId(@Nullable Object node) {
        if (node instanceof JSONObject object) {
            String browseId = object.optString("browseId");
            if (browseId.startsWith(PLAYLIST_BROWSE_ID_PREFIX)) return browseId;

            for (Iterator<String> keys = object.keys(); keys.hasNext(); ) {
                String found = findPlaylistBrowseId(object.opt(keys.next()));
                if (found != null) return found;
            }
        } else if (node instanceof JSONArray array) {
            for (int i = 0; i < array.length(); i++) {
                String found = findPlaylistBrowseId(array.opt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    /**
     * @return The first text that has a whole backup, as the response can also have a shortened description.
     */
    @Nullable
    private static String findDescription(@Nullable Object node) {
        String text = getText(node);
        if (SmartSyncPayload.hasMarkers(text)) return text;

        if (node instanceof JSONObject object) {
            for (Iterator<String> keys = object.keys(); keys.hasNext(); ) {
                String found = findDescription(object.opt(keys.next()));
                if (found != null) return found;
            }
        } else if (node instanceof JSONArray array) {
            for (int i = 0; i < array.length(); i++) {
                String found = findDescription(array.opt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    /**
     * @return The text of a string or a text object, or an empty string for anything else.
     */
    private static String getText(@Nullable Object node) {
        if (node instanceof String text) return text;
        return node instanceof JSONObject object ? InnertubeText.of(object) : "";
    }

    private static String withoutPrefix(String playlistId) {
        return playlistId.startsWith(PLAYLIST_BROWSE_ID_PREFIX)
                ? playlistId.substring(PLAYLIST_BROWSE_ID_PREFIX.length())
                : playlistId;
    }
}
