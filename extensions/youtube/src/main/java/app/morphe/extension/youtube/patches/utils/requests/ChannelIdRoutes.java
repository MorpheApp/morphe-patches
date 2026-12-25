/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.utils.requests;

import android.os.Build;

import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.Locale;
import java.util.Map;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Route;

public final class ChannelIdRoutes {

    private static final String CLIENT_VERSION = Utils.getAppVersionName();
    private static final String PACKAGE_NAME = "com.google.android.youtube";

    static final String WEB_CLIENT_VERSION = "2.20250101.00.00";
    private static final String WEB_USER_AGENT = "Mozilla/5.0";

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

    /**
     * The channel below the player of the web client. Unlike the player response, it is also sent
     * if YouTube asks the connection to sign in to confirm it is not a bot.
     */
    static final Route.CompiledRoute GET_CHANNEL_ID_OF_WATCH_PAGE = new Route(
            Route.Method.POST,
            "next" +
                    "?prettyPrint=false" +
                    "&fields=contents.twoColumnWatchNextResults.results.results.contents" +
                    ".videoSecondaryInfoRenderer.owner.videoOwnerRenderer" +
                    "(title.runs.text,navigationEndpoint.browseEndpoint.browseId)"
    ).compile();

    private ChannelIdRoutes() {
    }

    public static byte[] createBody(String videoId) {
        return createBody("videoId", videoId, null);
    }

    public static byte[] createSearchBody(String query, Locale locale) {
        return createBody("query", query, locale);
    }

    static byte[] createWatchPageBody(String videoId) {
        return InnertubeRequests.createBody(body -> {
            body.put("context", InnertubeRequests.createContext(new JSONObject()
                    .put("clientName", "WEB")
                    .put("clientVersion", WEB_CLIENT_VERSION)));
            body.put("videoId", videoId);
        });
    }

    private static byte[] createBody(String parameter, String value, @Nullable Locale locale) {
        return InnertubeRequests.createBody(body -> {
            body.put("context", InnertubeRequests.createContext(
                    InnertubeRequests.createAndroidClient(CLIENT_VERSION, locale)));
            body.put("contentCheckOk", true);
            body.put("racyCheckOk", true);
            body.put(parameter, value);
        });
    }

    static HttpURLConnection getWatchPageConnection() throws IOException {
        return InnertubeRequests.getConnection(GET_CHANNEL_ID_OF_WATCH_PAGE, WEB_USER_AGENT,
                CONNECTION_TIMEOUT_MILLISECONDS);
    }

    public static HttpURLConnection getConnection(Route.CompiledRoute route) throws IOException {
        return getConnection(route, CLIENT_VERSION, CONNECTION_TIMEOUT_MILLISECONDS, null);
    }

    /**
     * A connection to the InnerTube API as the Android client.
     */
    static HttpURLConnection getConnection(Route.CompiledRoute route, String clientVersion, int timeoutMilliseconds,
                                           @Nullable Map<String, String> authHeaders) throws IOException {
        String userAgent = String.format(Locale.US,
                "%s/%s(Linux; U; Android %s; %s; %s Build/%s)",
                PACKAGE_NAME, clientVersion, Build.VERSION.RELEASE,
                Locale.getDefault(), Build.MODEL, Build.ID);

        return InnertubeRequests.getAndroidConnection(route, userAgent, clientVersion, timeoutMilliseconds, authHeaders);
    }
}
