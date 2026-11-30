/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2763
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils.requests;

import android.net.Uri;
import android.util.Pair;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;

/**
 * Submits a channel to the AiSList community list, which the AI channel filter reads back
 * from its published blocklist and warnlist.
 */
public final class AiSListSubmitRequest {

    /**
     * The Android client player response has no microformat, so the web client is used
     * because it is the only one returning the owner profile url with the channel handle.
     */
    private static final String PLAYER_URL = "https://www.youtube.com/youtubei/v1/player"
            + "?prettyPrint=false&fields=microformat.playerMicroformatRenderer.ownerProfileUrl";
    /**
     * The web client player response is unplayable without a token, and YouTube can leave out
     * its microformat, so the channel page metadata is used when the player has no owner url.
     */
    private static final String BROWSE_URL = "https://www.youtube.com/youtubei/v1/browse"
            + "?prettyPrint=false&fields=metadata.channelMetadataRenderer.vanityChannelUrl";
    private static final String WEB_CLIENT_NAME_ID = "1";
    private static final String WEB_CLIENT_VERSION = "2.20250101.00.00";

    private static final String SUBMIT_URL = "https://api.aisloplist.com";

    private static final int TIMEOUT_MS = 10 * 1000;
    private static final int HTTP_TOO_MANY_REQUESTS = 429;

    /**
     * Longest handle the API accepts, including the leading '@'.
     */
    private static final int MAX_HANDLE_LENGTH = 31;

    private static final String SUBMIT_FAILED_KEY = "morphe_aislist_submit_failed";

    private AiSListSubmitRequest() {
    }

    private static JSONObject createWebBody() throws JSONException {
        JSONObject client = new JSONObject();
        client.put("clientName", "WEB");
        client.put("clientVersion", WEB_CLIENT_VERSION);
        // An empty language makes the player leave out the microformat,
        // and an empty country makes the browse request fail.
        Locale locale = Locale.getDefault();
        String language = locale.getLanguage();
        if (!language.isEmpty()) {
            client.put("hl", language);
        }
        String country = locale.getCountry();
        if (!country.isEmpty()) {
            client.put("gl", country);
        }

        JSONObject context = new JSONObject();
        context.put("client", client);

        JSONObject body = new JSONObject();
        body.put("context", context);
        return body;
    }

    /**
     * @return The '@handle' of the channel that published the video, or null if it cannot be found.
     */
    @Nullable
    public static String fetchChannelHandle(String videoId) {
        Utils.verifyOffMainThread();

        try {
            JSONObject playerBody = createWebBody();
            playerBody.put("contentCheckOk", true);
            playerBody.put("racyCheckOk", true);
            playerBody.put("videoId", videoId);

            String profileUrl = fetchWebUrl(PLAYER_URL, playerBody,
                    "microformat", "playerMicroformatRenderer", "ownerProfileUrl");

            if (profileUrl == null) {
                Pair<String, String> channelInfo = ChannelIdRequest
                        .fetchRequestIfNeeded(videoId).getChannelInfo();
                if (channelInfo == null || channelInfo.second.isEmpty()) {
                    return null;
                }

                JSONObject browseBody = createWebBody();
                browseBody.put("browseId", channelInfo.second);

                profileUrl = fetchWebUrl(BROWSE_URL, browseBody,
                        "metadata", "channelMetadataRenderer", "vanityChannelUrl");
                if (profileUrl == null) {
                    return null;
                }
            }

            final int handleIndex = profileUrl.indexOf('@');
            if (handleIndex < 0) {
                final String url = profileUrl;
                Logger.printDebug(() -> "Channel url has no handle: " + url);
                return null;
            }
            String handle = Uri.decode(profileUrl.substring(handleIndex));

            return isValidHandle(handle) ? handle : null;
        } catch (JSONException ex) {
            Logger.printException(() -> "fetchChannelHandle failure", ex);
            return null;
        }
    }

    /**
     * @return The url at {@code response[objectKey][rendererKey][urlKey]} of a web client request,
     *         or null if the request fails or the response has no such url.
     */
    @Nullable
    private static String fetchWebUrl(String url, JSONObject body,
                                      String objectKey, String rendererKey, String urlKey) {
        HttpURLConnection connection = null;
        try {
            connection = openPostConnection(url);
            connection.setRequestProperty("X-YouTube-Client-Name", WEB_CLIENT_NAME_ID);
            connection.setRequestProperty("X-YouTube-Client-Version", WEB_CLIENT_VERSION);
            writeBody(connection, body.toString());

            final int responseCode = connection.getResponseCode();
            if (responseCode != HttpURLConnection.HTTP_OK) {
                Logger.printDebug(() -> urlKey + " request failed with code: " + responseCode);
                return null;
            }

            return Requester.parseJSONObject(connection)
                    .getJSONObject(objectKey)
                    .getJSONObject(rendererKey)
                    .getString(urlKey);
        } catch (Exception ex) {
            Logger.printInfo(() -> urlKey + " request failed", ex);
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    /**
     * Sends the submission. The channel is added to a list only after the maintainers review it.
     *
     * @return The string key of the message to show for the outcome.
     */
    public static String submit(String handle, String videoUrl, String username) {
        Utils.verifyOffMainThread();

        HttpURLConnection connection = null;
        try {
            JSONObject body = new JSONObject();
            body.put("channel_handle", handle);
            body.put("video_url", videoUrl);
            body.put("username", username);

            connection = openPostConnection(SUBMIT_URL);
            writeBody(connection, body.toString());

            final int responseCode = connection.getResponseCode();
            if (responseCode == HttpURLConnection.HTTP_OK) {
                return "morphe_aislist_submit_success";
            }

            // The API describes its errors in a plain text body, which is only used for logging.
            String errorResponse;
            try {
                errorResponse = Requester.parseErrorString(connection);
            } catch (Exception ex) {
                errorResponse = "";
            }
            final String error = errorResponse;
            Logger.printDebug(() -> "Submit failed with code: " + responseCode
                    + " response: " + error);

            return switch (responseCode) {
                case HttpURLConnection.HTTP_CONFLICT -> "morphe_aislist_submit_failed_conflict";
                case HTTP_TOO_MANY_REQUESTS -> "morphe_aislist_submit_failed_rate_limit";
                case HttpURLConnection.HTTP_BAD_REQUEST -> "morphe_aislist_submit_failed_rejected";
                default -> SUBMIT_FAILED_KEY;
            };
        } catch (Exception ex) {
            Logger.printInfo(() -> "submit failed for channel: " + handle, ex);
            return SUBMIT_FAILED_KEY;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    /**
     * Mirrors the field rules of the API, which no longer rejects malformed handles itself.
     */
    private static boolean isValidHandle(String handle) {
        final int codePointCount = handle.codePointCount(0, handle.length());
        if (codePointCount < 4 || codePointCount > MAX_HANDLE_LENGTH) {
            return false;
        }

        for (int i = 1; i < handle.length();) {
            final int codePoint = handle.codePointAt(i);
            final int type = Character.getType(codePoint);

            if (!Character.isLetterOrDigit(codePoint)
                    && type != Character.NON_SPACING_MARK
                    && type != Character.COMBINING_SPACING_MARK
                    && type != Character.ENCLOSING_MARK
                    && codePoint != '_'
                    && codePoint != '-'
                    && codePoint != '.'
                    && codePoint != '·') {
                return false;
            }

            i += Character.charCount(codePoint);
        }

        return true;
    }

    private static HttpURLConnection openPostConnection(String url) throws Exception {
        HttpURLConnection connection = Requester.openConnection(url);
        connection.setRequestMethod("POST");
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setUseCaches(false);
        connection.setDoOutput(true);
        connection.setConnectTimeout(TIMEOUT_MS);
        connection.setReadTimeout(TIMEOUT_MS);
        return connection;
    }

    private static void writeBody(HttpURLConnection connection, String body) throws Exception {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        connection.setFixedLengthStreamingMode(bytes.length);
        connection.getOutputStream().write(bytes);
    }
}
