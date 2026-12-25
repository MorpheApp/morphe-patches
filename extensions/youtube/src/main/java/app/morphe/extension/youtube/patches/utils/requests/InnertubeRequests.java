/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils.requests;

import android.os.Build;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.requests.Route;

/**
 * What the requests to the InnerTube API have in common.
 */
public final class InnertubeRequests {

    private static final String YT_API_URL = "https://youtubei.googleapis.com/youtubei/v1/";

    private static final int ANDROID_CLIENT_ID = 3;

    interface BodyWriter {
        void write(JSONObject body) throws JSONException;
    }

    private InnertubeRequests() {
    }

    /**
     * @return The body with what the writer adds to it, or an empty array if the writer failed.
     */
    static byte[] createBody(BodyWriter writer) {
        try {
            JSONObject body = new JSONObject();
            writer.write(body);
            return body.toString().getBytes(StandardCharsets.UTF_8);
        } catch (JSONException ex) {
            Logger.printException(() -> "createBody failed", ex);
        }
        return new byte[0];
    }

    /**
     * The Android client on this device.
     *
     * @param locale Locale of the texts in the response, or null for the language of the device
     *               without its country.
     */
    static JSONObject createAndroidClient(String clientVersion, @Nullable Locale locale) throws JSONException {
        Locale requestLocale = locale == null ? Locale.getDefault() : locale;
        return new JSONObject()
                .put("clientName", "ANDROID")
                .put("clientVersion", clientVersion)
                .put("deviceMake", Build.MANUFACTURER)
                .put("deviceModel", Build.MODEL)
                .put("osName", "Android")
                .put("osVersion", Build.VERSION.RELEASE)
                .put("androidSdkVersion", Build.VERSION.SDK_INT)
                // Display metadata needs the regional language too (en-IN uses lakh/crore).
                .put("hl", locale == null ? requestLocale.getLanguage() : requestLocale.toLanguageTag())
                .put("gl", requestLocale.getCountry());
    }

    static JSONObject createContext(JSONObject client) throws JSONException {
        return new JSONObject().put("client", client);
    }

    static HttpURLConnection getConnection(Route.CompiledRoute route, String userAgent,
                                           int timeoutMilliseconds) throws IOException {
        HttpURLConnection connection = Requester.getConnectionFromCompiledRoute(YT_API_URL, route);
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setRequestProperty("User-Agent", userAgent);
        connection.setUseCaches(false);
        connection.setDoOutput(true);
        connection.setConnectTimeout(timeoutMilliseconds);
        connection.setReadTimeout(timeoutMilliseconds);
        return connection;
    }

    /**
     * A connection as the Android client.
     *
     * @param authHeaders Headers of the account, or null for a request without an account.
     */
    static HttpURLConnection getAndroidConnection(Route.CompiledRoute route, String userAgent, String clientVersion,
                                                  int timeoutMilliseconds,
                                                  @Nullable Map<String, String> authHeaders) throws IOException {
        HttpURLConnection connection = getConnection(route, userAgent, timeoutMilliseconds);
        connection.setRequestProperty("X-YouTube-Client-Name", String.valueOf(ANDROID_CLIENT_ID));
        connection.setRequestProperty("X-YouTube-Client-Version", clientVersion);
        connection.setRequestProperty("X-GOOG-API-FORMAT-VERSION", "2");
        Requester.setHeaders(connection, authHeaders);
        return connection;
    }

    /**
     * @param name The name of the request in the log.
     * @return The response, or null if the server did not accept the request.
     */
    @Nullable
    public static JSONObject send(HttpURLConnection connection, byte[] requestBody, String name)
            throws IOException, JSONException {
        Requester.writeBody(connection, requestBody);

        final int responseCode = connection.getResponseCode();
        if (responseCode == Requester.HTTP_STATUS_CODE_SUCCESS) {
            return Requester.parseJSONObject(connection);
        }
        Logger.printInfo(() -> name + " failed with code: " + responseCode);
        connection.disconnect();
        return null;
    }
}
