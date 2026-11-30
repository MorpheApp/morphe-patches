/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.spoof.requests;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.requests.Route;
import app.morphe.extension.shared.spoof.ClientType;
import app.morphe.extension.shared.spoof.SpoofVideoStreamsPatch;
import app.morphe.extension.shared.spoof.js.JavaScriptManager;
import app.morphe.extension.shared.spoof.potoken.PoTokenManager;

@SuppressWarnings("unused")
public final class PlayerRoutes {

    private static final Route.CompiledRoute GET_PLAYER_STREAMING_DATA = new Route(
            Route.Method.POST,
            "player" +
                    "?fields=responseContext.visitorData,playabilityStatus,streamingData,playerConfig" +
                    "&alt=proto"
    ).compile();

    /**
     * Playback never needs the video details, so they are only asked for by downloads,
     * which name the saved file after them.
     */
    private static final Route.CompiledRoute GET_PLAYER_STREAMING_DATA_WITH_DETAILS = new Route(
            Route.Method.POST,
            "player?alt=proto"
    ).compile();

    private static final Route.CompiledRoute GET_REEL_STREAMING_DATA = new Route(
            Route.Method.POST,
            "reel/reel_item_watch" +
                    "?fields=responseContext.visitorData,playerResponse.playabilityStatus,playerResponse.streamingData,playerResponse.playerConfig" +
                    "&alt=proto"
    ).compile();

    private static final Route.CompiledRoute GET_REEL_STREAMING_DATA_WITH_DETAILS = new Route(
            Route.Method.POST,
            "reel/reel_item_watch?alt=proto"
    ).compile();

    private static final String YT_API_URL = "https://youtubei.googleapis.com/youtubei/v1/";

    /**
     * Path of InnerTube on the website. The API host ignores the cookies of a web sign in,
     * so a signed in web client uses the host of its website, as the website does.
     */
    private static final String WEB_API_PATH = "/youtubei/v1/";

    private PlayerRoutes() {
    }

    static String createInnertubeBody(ClientType clientType,
                                      String videoId,
                                      @Nullable String visitorId) {
        JSONObject innerTubeBody = new JSONObject();

        try {
            JSONObject context = new JSONObject();

            JSONObject client = new JSONObject();
            // The website names only its client and its browser.
            final boolean web = clientType.isWebClient();
            if (!web) {
                client.put("deviceMake", clientType.deviceMake);
                client.put("deviceModel", clientType.deviceModel);
            }
            client.put("clientName", clientType.clientName);
            client.put("clientVersion", clientType.clientVersion);
            if (Utils.isNotEmpty(visitorId)) {
                client.put("visitorData", visitorId);
            }
            if (web) {
                client.put("userAgent", clientType.getUserAgent());
            } else {
                client.put("osName", clientType.osName);
                client.put("osVersion", clientType.osVersion);
            }

            String androidSdkVersion = clientType.androidSdkVersion;
            if (Utils.isNotEmpty(androidSdkVersion)) {
                client.put("androidSdkVersion", androidSdkVersion);
            }

            String platform = web ? null : clientType.clientPlatform;
            if (Utils.isNotEmpty(platform)) {
                client.put("platform", platform);
            }

            Locale streamLocale = SpoofVideoStreamsPatch.getLocaleOverride();
            client.put("hl", streamLocale.getLanguage());
            client.put("gl", streamLocale.getCountry());
            context.put("client", client);

            if (clientType.usePlayerEndpoint) {
                innerTubeBody.put("contentCheckOk", true);
                innerTubeBody.put("racyCheckOk", true);
                innerTubeBody.put("videoId", videoId);
            } else {
                JSONObject playerRequest = new JSONObject();
                playerRequest.put("contentCheckOk", true);
                playerRequest.put("racyCheckOk", true);
                playerRequest.put("videoId", videoId);

                innerTubeBody.put("playerRequest", playerRequest);
                innerTubeBody.put("disablePlayerResponse", false);
            }

            if (clientType.requireJS) {
                JSONObject configInfo = new JSONObject();
                configInfo.put("appInstallData", "");
                client.put("configInfo", configInfo);

                JSONObject user = new JSONObject();
                user.put("lockedSafetyMode", false);
                context.put("user", user);

                JSONObject contentPlaybackContext = new JSONObject();
                contentPlaybackContext.put(
                        "referer",
                        web
                                ? clientType.getWebsiteOrigin() + "/watch?v=" + videoId
                                : String.format("https://www.youtube.com/tv#/watch?v=%s", videoId)
                );
                contentPlaybackContext.put("html5Preference", "HTML5_PREF_WANTS");
                Integer signatureTimestamp = JavaScriptManager.getSignatureTimestamp();
                if (signatureTimestamp != null) {
                    contentPlaybackContext.put("signatureTimestamp", signatureTimestamp);
                }

                JSONObject devicePlaybackCapabilities = new JSONObject();
                devicePlaybackCapabilities.put("supportsVp9Encoding", true);
                devicePlaybackCapabilities.put("supportXhr", true);

                JSONObject playbackContext = new JSONObject();
                playbackContext.put("contentPlaybackContext", contentPlaybackContext);
                playbackContext.put("devicePlaybackCapabilities", devicePlaybackCapabilities);

                innerTubeBody.put("playbackContext", playbackContext);
            }

            if (clientType.requirePoToken) {
                String poToken = PoTokenManager.getPlayerPoToken(videoId, visitorId);
                if (Utils.isNotEmpty(poToken)) {
                    JSONObject serviceIntegrityDimensions = new JSONObject();
                    serviceIntegrityDimensions.put("poToken", poToken);
                    innerTubeBody.put("serviceIntegrityDimensions", serviceIntegrityDimensions);
                }
            }

            innerTubeBody.put("context", context);
        } catch (JSONException e) {
            Logger.printException(() -> "Failed to create innerTubeBody", e);
        }

        return innerTubeBody.toString();
    }

    static HttpURLConnection getPlayerResponseConnectionFromRoute(ClientType clientType) throws IOException {
        return getPlayerResponseConnectionFromRoute(clientType, false, false);
    }

    /**
     * @param webSignIn If the request is made with the cookies of a web sign in.
     */
    static HttpURLConnection getPlayerResponseConnectionFromRoute(ClientType clientType,
                                                                  boolean includeVideoDetails,
                                                                  boolean webSignIn) throws IOException {
        Route.CompiledRoute route;
        if (!clientType.usePlayerEndpoint) {
            route = includeVideoDetails
                    ? GET_REEL_STREAMING_DATA_WITH_DETAILS
                    : GET_REEL_STREAMING_DATA;
        } else {
            route = includeVideoDetails
                    ? GET_PLAYER_STREAMING_DATA_WITH_DETAILS
                    : GET_PLAYER_STREAMING_DATA;
        }
        HttpURLConnection connection = Requester.getConnectionFromCompiledRoute(
                webSignIn ? clientType.getWebsiteOrigin() + WEB_API_PATH : YT_API_URL, route);

        connection.setRequestProperty("Content-Type", "application/json");
        connection.setRequestProperty("User-Agent", clientType.getUserAgent());
        // Not a typo. "Client-Name" uses the client type id.
        connection.setRequestProperty("X-YouTube-Client-Name", String.valueOf(clientType.id));
        connection.setRequestProperty("X-YouTube-Client-Version", clientType.clientVersion);

        connection.setUseCaches(false);
        connection.setDoOutput(true);

        return connection;
    }
}
