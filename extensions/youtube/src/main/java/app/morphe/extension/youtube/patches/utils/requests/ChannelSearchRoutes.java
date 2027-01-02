/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2964
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.utils.requests;

import android.util.Base64;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.ProtoWriter;
import app.morphe.extension.shared.requests.RequestErrors;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.requests.Route;

/**
 * Searching inside a channel is a browse request for the channel "Search" tab. The backend of
 * this app is not served that tab, so the request is sent unauthenticated as the mobile web
 * client, which is. The channel description is fetched the same way, as unauthenticated
 * requests are not auto-translated.
 */
public final class ChannelSearchRoutes {

    private static final String CLIENT_NAME = "MWEB";
    /**
     * Lists the uploads of a channel as a list of 100 uploads per page. The mobile web client lists
     * 20 per page, and lists only the 20 newest uploads if the newest one is a Short.
     */
    private static final String UPLOADS_CLIENT_NAME = "WEB";
    private static final String CLIENT_VERSION = "2.20250101.00.00";
    private static final String USER_AGENT = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    // The server rejects the request if either of these is sent empty.
    private static final String DEFAULT_LANGUAGE = "en";
    private static final String DEFAULT_COUNTRY = "US";

    private static final int CONNECTION_TIMEOUT_MILLISECONDS = 10 * 1000;

    public static final Route.CompiledRoute CHANNEL_SEARCH = new Route(
            Route.Method.POST,
            "browse?prettyPrint=false"
    ).compile();

    /**
     * The channel description in the default language of the channel, regardless of the language
     * of the request. The description of the channel metadata is instead in the language of
     * the request, if the uploader added a translation of the description.
     */
    public static final Route.CompiledRoute GET_CHANNEL_DESCRIPTION = new Route(
            Route.Method.POST,
            "browse" +
                    "?prettyPrint=false" +
                    "&fields=microformat.microformatDataRenderer.channelProfileMicroformatDetails.profilePage.description"
    ).compile();

    /**
     * The name of a channel, in the language of the request if the channel added a translation.
     */
    public static final Route.CompiledRoute GET_CHANNEL_NAME = new Route(
            Route.Method.POST,
            "browse" +
                    "?prettyPrint=false" +
                    "&fields=metadata.channelMetadataRenderer.title"
    ).compile();

    /**
     * The channel id of a channel url, such as "<a href="https://www.youtube.com/@handle">...</a>".
     */
    public static final Route.CompiledRoute RESOLVE_CHANNEL_URL = new Route(
            Route.Method.POST,
            "navigation/resolve_url" +
                    "?prettyPrint=false" +
                    "&fields=endpoint.browseEndpoint.browseId"
    ).compile();

    /**
     * The title of a video in the language of the request, if the uploader added a translation
     * of the title. Titles that are not translated by the uploader are the original title.
     */
    public static final Route.CompiledRoute GET_LOCALIZED_VIDEO_TITLE = new Route(
            Route.Method.POST,
            "next" +
                    "?prettyPrint=false" +
                    "&fields=playerOverlays.playerOverlayRenderer.videoDetails.playerOverlayVideoDetailsRenderer.title"
    ).compile();

    /**
     * The exact publish date and view count of a video, for search results that are not in
     * the listed uploads of the channel. The search only shows these rounded, such as
     * "3 years ago" or "1.2M views", which is not enough to sort by them. The length is shown
     * for every video but live streams and Premieres.
     * The description and tags tell whether a video matches a search by more than its title.
     */
    public static final Route.CompiledRoute GET_VIDEO_DETAILS = new Route(
            Route.Method.POST,
            "player" +
                    "?prettyPrint=false" +
                    "&fields=microformat.playerMicroformatRenderer.publishDate" +
                    ",videoDetails.viewCount,videoDetails.lengthSeconds" +
                    ",videoDetails.shortDescription,videoDetails.keywords"
    ).compile();

    /**
     * If the video is live now or upcoming, for the body of {@link #createWebVideoBody(String, Locale)}.
     * The unauthenticated player response usually asks to sign in instead of telling it.
     * The response leaves out isLive if it is false, and has the video id if the server answered.
     */
    public static final Route.CompiledRoute GET_LIVE_STATUS = new Route(
            Route.Method.POST,
            "next" +
                    "?prettyPrint=false" +
                    "&fields=currentVideoEndpoint.watchEndpoint.videoId" +
                    ",contents.twoColumnWatchNextResults.results.results.contents" +
                    ".videoPrimaryInfoRenderer.viewCount.videoViewCountRenderer.isLive"
    ).compile();

    /**
     * The title, the channel, the length and the planned start of an upcoming live stream or Premiere.
     */
    public static final Route.CompiledRoute GET_UPCOMING_STREAM = new Route(
            Route.Method.POST,
            "player" +
                    "?prettyPrint=false" +
                    "&fields=playabilityStatus.liveStreamability.liveStreamabilityRenderer.offlineSlate" +
                    ".liveStreamOfflineSlateRenderer.scheduledStartTime" +
                    ",microformat.playerMicroformatRenderer.liveBroadcastDetails.startTimestamp" +
                    ",videoDetails.title,videoDetails.author,videoDetails.lengthSeconds"
    ).compile();

    private static final String SEARCH_RESULT_FIELD =
            "contents.sectionListRenderer.contents.itemSectionRenderer.contents";
    private static final String SEARCH_RESULT_VIDEO_FIELD = SEARCH_RESULT_FIELD + ".videoWithContextRenderer";
    /**
     * The Shorts are in the shelves of the search results.
     */
    private static final String SEARCH_RESULT_SHORT_FIELD =
            SEARCH_RESULT_FIELD + ".gridShelfViewModel.contents.shortsLockupViewModel";

    /**
     * The search results of a video id or of a title, which include the video with its title as shown
     * in the lists in the language of the request, or in the language of the searched title.
     * Titles that are not translated by the uploader can be auto-translated in the lists,
     * but not in the title of {@link #GET_LOCALIZED_VIDEO_TITLE}.
     */
    public static final Route.CompiledRoute GET_LIST_VIDEO_TITLE = new Route(
            Route.Method.POST,
            "search" +
                    "?prettyPrint=false" +
                    "&fields=" + SEARCH_RESULT_VIDEO_FIELD + ".videoId" +
                    "," + SEARCH_RESULT_VIDEO_FIELD + ".headline.runs" +
                    "," + SEARCH_RESULT_SHORT_FIELD + ".onTap.innertubeCommand.reelWatchEndpoint.videoId" +
                    "," + SEARCH_RESULT_SHORT_FIELD + ".overlayMetadata.primaryText.content"
    ).compile();

    private ChannelSearchRoutes() {
    }

    /**
     * The language of the request includes the country, as titles can be translated
     * to a regional variant of the language, such as zh-CN and zh-TW.
     * The country of the request is the default country, as the server rejects some countries.
     */
    public static byte[] createVideoBody(String videoId, Locale locale) {
        return InnertubeRequests.createBody(body -> {
            body.put("context", createVideoContext(locale));
            body.put("videoId", videoId);
        });
    }

    /**
     * Same as {@link #createVideoBody(String, Locale)}, for the search of a video id or of a title.
     */
    public static byte[] createVideoSearchBody(String query, Locale locale) {
        return InnertubeRequests.createBody(body -> {
            body.put("context", createVideoContext(locale));
            body.put("query", query);
        });
    }

    /**
     * Like {@link #createVideoBody(String, Locale)}, but as the web client, whose watch page response
     * has the layout of {@link #GET_LIVE_STATUS}, with the language without the country, and with
     * the country of the locale instead of the default country.
     */
    public static byte[] createWebVideoBody(String videoId, Locale locale) {
        return InnertubeRequests.createBody(body -> {
            body.put("context", createContext(UPLOADS_CLIENT_NAME, locale));
            body.put("videoId", videoId);
        });
    }

    private static JSONObject createVideoContext(Locale locale) throws JSONException {
        String language = orDefault(locale.getLanguage(), DEFAULT_LANGUAGE);
        if (!locale.getCountry().isEmpty()) {
            language += "-" + locale.getCountry();
        }
        return createContext(CLIENT_NAME, language, DEFAULT_COUNTRY);
    }

    public static byte[] createChannelBody(String channelId, Locale locale) {
        return InnertubeRequests.createBody(body -> {
            body.put("context", createContext(locale));
            body.put("browseId", channelId);
        });
    }

    public static byte[] createUrlBody(String url, Locale locale) {
        return InnertubeRequests.createBody(body -> {
            body.put("context", createContext(locale));
            body.put("url", url);
        });
    }

    /**
     * The uploads playlist of a channel is its id with the "UC" prefix replaced,
     * and is browsed like a channel.
     */
    public static byte[] createUploadsBody(String channelId, Locale locale) {
        return InnertubeRequests.createBody(body -> {
            body.put("context", createContext(UPLOADS_CLIENT_NAME, locale));
            body.put("browseId", "VLUU" + channelId.substring(2));
        });
    }

    public static byte[] createUploadsContinuationBody(String continuationToken, Locale locale) {
        return InnertubeRequests.createBody(body -> {
            body.put("context", createContext(UPLOADS_CLIENT_NAME, locale));
            body.put("continuation", continuationToken);
        });
    }

    /**
     * Browse params of the channel "Posts" tab for the web client: {2: "community", 110: {1: {9: {}}}}.
     * If the server does not take these, the params of the tab are read from the tabs of the response.
     */
    public static final String POSTS_TAB_PARAMS = "Egljb21tdW5pdHnyBgQKAkoA";

    /**
     * The posts tab of a channel, as the web client, which is served it without signing in.
     *
     * @param params Params of the posts tab.
     */
    public static byte[] createPostsTabBody(String channelId, String params, Locale locale) {
        return InnertubeRequests.createBody(body -> {
            body.put("context", createContext(UPLOADS_CLIENT_NAME, locale));
            body.put("browseId", channelId);
            body.put("params", params);
        });
    }

    public static byte[] createBody(String channelId, String query, Locale locale) {
        return InnertubeRequests.createBody(body -> {
            body.put("context", createContext(locale));
            body.put("browseId", channelId);
            body.put("params", createSearchTabParams(query));
            body.put("query", query);
        });
    }

    public static byte[] createContinuationBody(String continuationToken, Locale locale) {
        return InnertubeRequests.createBody(body -> {
            body.put("context", createContext(locale));
            body.put("continuation", continuationToken);
        });
    }

    private static JSONObject createContext(Locale locale) throws JSONException {
        return createContext(CLIENT_NAME, locale);
    }

    private static JSONObject createContext(String clientName, Locale locale) throws JSONException {
        return createContext(clientName,
                orDefault(locale.getLanguage(), DEFAULT_LANGUAGE),
                orDefault(locale.getCountry(), DEFAULT_COUNTRY));
    }

    private static JSONObject createContext(String clientName, String language, String country) throws JSONException {
        return InnertubeRequests.createContext(new JSONObject()
                .put("clientName", clientName)
                .put("clientVersion", CLIENT_VERSION)
                .put("hl", language)
                .put("gl", country));
    }

    private static String orDefault(String value, String fallback) {
        return value.isEmpty() ? fallback : value;
    }

    /**
     * Browse params of the channel "Search" tab, byte for byte what the server itself returns
     * when it resolves a channel search url for a mobile client:
     * {2: "search", 5: query, 23: 0, 50: "", 110: {1: {11: {}}}}.
     * The web shape of these params is a different one, which this backend ignores.
     */
    private static String createSearchTabParams(String query) {
        ProtoWriter tabSelector = new ProtoWriter().writeMessage(1,
                new ProtoWriter().writeMessage(11, new ProtoWriter()));
        ProtoWriter params = new ProtoWriter()
                .writeString(2, "search")
                .writeString(5, query)
                .writeVarint(23, 0)
                .writeString(50, "")
                .writeMessage(110, tabSelector);
        return Base64.encodeToString(params.toByteArray(), Base64.URL_SAFE | Base64.NO_WRAP);
    }

    /**
     * @return The response, or null if the request failed.
     */
    @Nullable
    public static JSONObject fetch(Route.CompiledRoute route, byte[] requestBody) {
        Utils.verifyOffMainThread();

        try {
            HttpURLConnection connection = getConnection(route);
            Requester.writeBody(connection, requestBody);

            final int responseCode = connection.getResponseCode();
            if (responseCode != Requester.HTTP_STATUS_CODE_SUCCESS) {
                String error = Requester.parseErrorStringAndDisconnect(connection);
                Logger.printDebug(() -> route.getCompiledRoute() + " failed with code: "
                        + responseCode + " error: " + error);
                return null;
            }

            return Requester.parseJSONObject(connection);
        } catch (Exception ex) {
            RequestErrors.log(route.getCompiledRoute(), ex);
        }
        return null;
    }

    public static HttpURLConnection getConnection(Route.CompiledRoute route) throws IOException {
        return InnertubeRequests.getConnection(route, USER_AGENT, CONNECTION_TIMEOUT_MILLISECONDS);
    }
}
