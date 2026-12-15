/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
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

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.requests.Route;

public final class ChannelIdRoutes {

    private static final String YT_API_URL = "https://youtubei.googleapis.com/youtubei/v1/";

    private static final int CLIENT_ID = 3;
    private static final String CLIENT_VERSION = Utils.getAppVersionName();
    private static final String PACKAGE_NAME = "com.google.android.youtube";

    private static final int CONNECTION_TIMEOUT_MILLISECONDS = 5 * 1000;

    public static final Route.CompiledRoute GET_CHANNEL_ID = new Route(
            Route.Method.POST,
            "player" +
                    "?prettyPrint=false" +
                    "&fields=videoDetails"
    ).compile();

    public static final Route.CompiledRoute GET_DESCRIPTION = new Route(
            Route.Method.POST,
            "player" +
                    "?prettyPrint=false" +
                    "&fields=videoDetails.shortDescription"
    ).compile();

    /**
     * The title as set by the uploader, which is not translated to the language of the request,
     * and the name of the channel.
     */
    public static final Route.CompiledRoute GET_TITLE = new Route(
            Route.Method.POST,
            "player" +
                    "?prettyPrint=false" +
                    "&fields=videoDetails.title,videoDetails.author"
    ).compile();

    private ChannelIdRoutes() {
    }

    public static byte[] createBody(String videoId) {
        return createBody("videoId", videoId, null);
    }

    public static byte[] createSearchBody(String query, Locale locale) {
        return createBody("query", query, locale);
    }

    private static byte[] createBody(String parameter, String value, @Nullable Locale locale) {
        try {
            JSONObject context = getJsonObject(locale);

            JSONObject innerTubeBody = new JSONObject();
            innerTubeBody.put("context", context);

            innerTubeBody.put("contentCheckOk", true);
            innerTubeBody.put("racyCheckOk", true);
            innerTubeBody.put(parameter, value);

            return innerTubeBody.toString().getBytes(StandardCharsets.UTF_8);
        } catch (JSONException ex) {
            Logger.printException(() -> "createBody failed", ex);
        }
        return new byte[0];
    }

    private static JSONObject getJsonObject(@Nullable Locale locale) throws JSONException {
        JSONObject client = new JSONObject();
        client.put("clientName", "ANDROID");
        client.put("clientVersion", CLIENT_VERSION);
        client.put("deviceMake", Build.MANUFACTURER);
        client.put("deviceModel", Build.MODEL);
        client.put("osName", "Android");
        client.put("osVersion", Build.VERSION.RELEASE);
        client.put("androidSdkVersion", Build.VERSION.SDK_INT);
        Locale requestLocale = locale == null ? Locale.getDefault() : locale;
        // Display metadata needs the regional language too (en-IN uses lakh/crore).
        client.put("hl", locale == null ? requestLocale.getLanguage() : requestLocale.toLanguageTag());
        client.put("gl", requestLocale.getCountry());

        JSONObject context = new JSONObject();
        context.put("client", client);
        return context;
    }

    public static HttpURLConnection getConnection(Route.CompiledRoute route) throws IOException {
        return getConnection(route, CLIENT_VERSION, CONNECTION_TIMEOUT_MILLISECONDS);
    }

    /**
     * A connection to the InnerTube API as the Android client.
     */
    static HttpURLConnection getConnection(Route.CompiledRoute route, String clientVersion,
                                           int timeoutMilliseconds) throws IOException {
        String userAgent = String.format(Locale.US,
                "%s/%s(Linux; U; Android %s; %s; %s Build/%s)",
                PACKAGE_NAME, clientVersion, Build.VERSION.RELEASE,
                Locale.getDefault(), Build.MODEL, Build.ID);

        HttpURLConnection connection = Requester.getConnectionFromCompiledRoute(YT_API_URL, route);
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setRequestProperty("User-Agent", userAgent);
        connection.setRequestProperty("X-YouTube-Client-Name", String.valueOf(CLIENT_ID));
        connection.setRequestProperty("X-YouTube-Client-Version", clientVersion);
        connection.setRequestProperty("X-GOOG-API-FORMAT-VERSION", "2");
        connection.setUseCaches(false);
        connection.setDoOutput(true);
        connection.setConnectTimeout(timeoutMilliseconds);
        connection.setReadTimeout(timeoutMilliseconds);

        return connection;
    }
}
