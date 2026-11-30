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
     * The channel page of the web client is the only response with the channel handle that
     * YouTube always sends. The owner url of the web client player response is left out at times.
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

    private static String createBrowseBody(String channelId) throws JSONException {
        JSONObject client = new JSONObject();
        client.put("clientName", "WEB");
        client.put("clientVersion", WEB_CLIENT_VERSION);
        // The request fails with an empty language or country, but not without them.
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
        body.put("browseId", channelId);

        return body.toString();
    }

    @Nullable
    private static String fetchChannelId(String videoId) {
        ChannelIdRequest request = ChannelIdRequest.fetchRequestIfNeeded(videoId);
        Pair<String, String> channelInfo = request.getChannelInfo();
        if (channelInfo == null && request.getFuture().isCancelled()) {
            // Closing the menu cancels its pending request, which can be the same request.
            channelInfo = ChannelIdRequest.fetchRequestIfNeeded(videoId).getChannelInfo();
        }

        if (channelInfo == null || channelInfo.second.isEmpty()) {
            Logger.printDebug(() -> "No channel id for video: " + videoId);
            return null;
        }
        return channelInfo.second;
    }

    /**
     * @return The '@handle' of the channel that published the video, or null if it cannot be found.
     */
    @Nullable
    public static String fetchChannelHandle(String videoId) {
        Utils.verifyOffMainThread();

        String channelId = fetchChannelId(videoId);
        if (channelId == null) {
            return null;
        }

        HttpURLConnection connection = null;
        try {
            connection = openPostConnection(BROWSE_URL);
            connection.setRequestProperty("X-YouTube-Client-Name", WEB_CLIENT_NAME_ID);
            connection.setRequestProperty("X-YouTube-Client-Version", WEB_CLIENT_VERSION);
            writeBody(connection, createBrowseBody(channelId));

            final int responseCode = connection.getResponseCode();
            if (responseCode != HttpURLConnection.HTTP_OK) {
                Logger.printDebug(() -> "Channel handle request failed with code: " + responseCode);
                return null;
            }

            JSONObject json = Requester.parseJSONObject(connection);
            String channelUrl = json.getJSONObject("metadata")
                    .getJSONObject("channelMetadataRenderer")
                    .getString("vanityChannelUrl");

            final int handleIndex = channelUrl.indexOf('@');
            if (handleIndex < 0) {
                Logger.printDebug(() -> "Channel url has no handle: " + channelUrl);
                return null;
            }
            String handle = Uri.decode(channelUrl.substring(handleIndex));

            return isValidHandle(handle) ? handle : null;
        } catch (Exception ex) {
            Logger.printInfo(() -> "fetchChannelHandle failed for channel: " + channelId, ex);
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
