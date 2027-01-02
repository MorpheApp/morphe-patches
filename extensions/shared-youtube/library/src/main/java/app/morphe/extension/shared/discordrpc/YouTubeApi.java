/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7441
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.discordrpc;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.spoof.ClientType;

/**
 * Requests to the YouTube websites, without an account.
 * All requests block and must be made off the main thread.
 */
final class YouTubeApi {

    private static final String MUSIC_CLIENT_NAME = "WEB_REMIX";
    private static final String MUSIC_CLIENT_VERSION = "1.20260914.01.00";
    private static final int TIMEOUT_MS = 8_000;

    private YouTubeApi() {
    }

    static HttpURLConnection openConnection(String url) throws IOException {
        HttpURLConnection connection = Requester.openConnection(url);
        connection.setConnectTimeout(TIMEOUT_MS);
        connection.setReadTimeout(TIMEOUT_MS);
        return connection;
    }

    /**
     * Sends a request as the desktop website of YouTube.
     *
     * @param body Body of the request, without the context.
     * @return The response, or null if what the request asks for does not exist.
     */
    @Nullable
    static JSONObject requestYouTube(String url, JSONObject body) throws IOException, JSONException {
        HttpURLConnection connection = openConnection(url);
        connection.setRequestProperty("User-Agent", ClientType.WEB.getUserAgent());
        return request(connection, ClientType.WEB.clientName, ClientType.WEB.getClientVersion(), body);
    }

    /**
     * Sends a request as the website of YouTube Music.
     *
     * @param body Body of the request, without the context.
     * @return The response, or null if what the request asks for does not exist.
     */
    @Nullable
    static JSONObject requestMusic(String url, JSONObject body) throws IOException, JSONException {
        return request(openConnection(url), MUSIC_CLIENT_NAME, MUSIC_CLIENT_VERSION, body);
    }

    @Nullable
    private static JSONObject request(HttpURLConnection connection, String clientName, String clientVersion,
                                      JSONObject body) throws IOException, JSONException {
        Utils.verifyOffMainThread();
        connection.setRequestMethod("POST");
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json");
        JSONObject client = new JSONObject()
                .put("clientName", clientName)
                .put("clientVersion", clientVersion);
        body.put("context", new JSONObject().put("client", client));
        Requester.writeBody(connection, body.toString().getBytes(StandardCharsets.UTF_8));

        final int status = connection.getResponseCode();
        if (status == Requester.HTTP_STATUS_CODE_SUCCESS) {
            return Requester.parseJSONObjectAndDisconnect(connection);
        }
        connection.disconnect();
        String message = connection.getURL().getPath() + " request failed with HTTP " + status;
        if (status == Requester.HTTP_STATUS_CODE_BAD_REQUEST || status == Requester.HTTP_STATUS_CODE_NOT_FOUND) {
            Logger.printDebug(() -> message);
            return null;
        }
        throw new IOException(message);
    }
}
