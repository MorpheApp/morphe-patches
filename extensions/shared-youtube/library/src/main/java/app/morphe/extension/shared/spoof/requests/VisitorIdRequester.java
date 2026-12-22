/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.spoof.requests;

import androidx.annotation.GuardedBy;
import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.spoof.ClientType;

public final class VisitorIdRequester {

    private record VisitorData(String visitorId, long fetchedTime) {
        private static final long VISITOR_ID_EXPIRATION_MS = 30L * 24 * 60 * 60 * 1000; // 30 days

        boolean isNotExpired() {
            return Utils.isNotEmpty(visitorId) && System.currentTimeMillis()
                    - fetchedTime < VISITOR_ID_EXPIRATION_MS;
        }

        String getFetchedTimeFormatted() {
            return Instant.ofEpochMilli(fetchedTime).atZone(ZoneOffset.UTC).toString();
        }
    }

    private static final String YT_API_URL_FORMAT = "https://youtubei.googleapis.com/youtubei/v1/%s" +
            "?prettyPrint=false&fields=responseContext.visitorData";


    /**
     * Suffix of the key of the visitor id that a client which can be signed in uses for its signed out requests,
     * such as in the incognito mode of the app.
     */
    private static final String SIGNED_OUT_KEY_SUFFIX = "_SIGNED_OUT";

    /**
     * A visitor id the server asked to confirm it is not a bot is replaced only if it is at least this old.
     * If the server asks this again of a newer visitor id, it asks it of the network and not of the visitor id,
     * so a new visitor id is not fetched for each video.
     */
    private static final long MIN_VISITOR_ID_AGE_TO_REPLACE_AFTER_BOT_CHECK_MS = 60 * 1000;

    // To prevent bot scores from increasing, a different visitorId must be used for each client.
    // Generally, the expiration date of a visitorId is quite long (over 2 years).
    @GuardedBy("itself")
    private static final Map<String, VisitorData> cache = new HashMap<>(
            2 * ClientType.values().length);

    static {
        loadVisitorIds();
    }

    /**
     * The server asks a signed out request that has the visitor id of the signed in requests
     * to sign in to confirm it is not a bot, so a client that can be signed in has another visitor id
     * for its signed out requests.
     *
     * @param signedIn If the requests of the client are signed in to an account.
     */
    private static String getCacheKey(ClientType clientType, boolean signedIn) {
        if (signedIn || !(clientType.canLogin || clientType.supportsOAuth2)) {
            return clientType.name();
        }
        return clientType.name() + SIGNED_OUT_KEY_SUFFIX;
    }

    private static void loadVisitorIds() {
        String clientIds = SharedYouTubeSettings.SPOOF_VIDEO_STREAMS_CLIENT_IDS.get();
        if (clientIds.isEmpty()) {
            return;
        }
        try {
            JSONObject json = new JSONObject(clientIds);
            synchronized (cache) {
                // The visitor ids of a client that is removed are dropped once they expire.
                for (Iterator<String> keys = json.keys(); keys.hasNext(); ) {
                    String key = keys.next();
                    JSONObject visitorJson = json.getJSONObject(key);
                    VisitorData visitor = new VisitorData(
                            visitorJson.getString("visitorId"),
                            visitorJson.getLong("fetchedTime")
                    );
                    final boolean isNotExpired = visitor.isNotExpired();
                    if (isNotExpired) {
                        cache.put(key, visitor);
                    }
                    // Don't log visitor id and use UTC timezone to not leak device timezone.
                    Logger.printDebug(() -> (isNotExpired ? "Loaded visitorId" : "Ignoring expired")
                            + " key: " + key
                            + " fetchedTime: " + visitor.getFetchedTimeFormatted());
                }
            }
        } catch (JSONException ex) {
            Logger.printException(() -> "Failed to load visitor IDs from saved data", ex);
            SharedYouTubeSettings.SPOOF_VIDEO_STREAMS_CLIENT_IDS.resetToDefault();
        }
    }

    private static void saveVisitorId(String key, String visitorId, boolean updatedByPlayer) {
        Logger.printDebug(() -> "Save visitorId for key: " + key + " updated by player: " + updatedByPlayer);

        synchronized (cache) {
            cache.put(key, new VisitorData(visitorId, System.currentTimeMillis()));
            saveCache();
        }
    }

    /**
     * Removes the visitor id of a client, so a new one is fetched for its next request.
     *
     * @param signedIn If the request of the client was signed in to an account.
     */
    public static void discardVisitorId(ClientType clientType, boolean signedIn) {
        String key = getCacheKey(clientType, signedIn);
        Logger.printDebug(() -> "Discard visitorId for key: " + key);

        synchronized (cache) {
            cache.remove(key);
            saveCache();
        }
    }

    /**
     * Removes the visitor id of the signed out requests of a client, after the server asked a request
     * with it to sign in to confirm it is not a bot, so a new one is fetched for the next request of the client.
     * The server keeps asking this of the same visitor id, so every request of the client then fails,
     * such as after many Shorts are scrolled in the incognito mode of the app.
     *
     * @param visitorId The visitor id the request was sent with, or null if it was sent without one.
     * @return If the next request of the client is sent with another visitor id: the visitor id was removed,
     *         or another request of the client was asked the same and already replaced it.
     */
    public static boolean discardBotCheckedVisitorId(ClientType clientType, @Nullable String visitorId) {
        String key = getCacheKey(clientType, false);
        synchronized (cache) {
            VisitorData visitor = cache.get(key);
            if (visitor == null || !visitor.visitorId.equals(visitorId)) {
                Logger.printDebug(() -> "VisitorId already replaced after bot check for key: " + key);
                return true;
            }
            if (System.currentTimeMillis() - visitor.fetchedTime < MIN_VISITOR_ID_AGE_TO_REPLACE_AFTER_BOT_CHECK_MS) {
                Logger.printDebug(() -> "Keeping new visitorId after bot check for key: " + key);
                return false;
            }
            Logger.printDebug(() -> "Discard visitorId after bot check for key: " + key);
            cache.remove(key);
            saveCache();
            return true;
        }
    }

    @GuardedBy("cache")
    private static void saveCache() {
        JSONObject json = new JSONObject();
        try {
            for (Map.Entry<String, VisitorData> entry : cache.entrySet()) {
                VisitorData visitor = entry.getValue();
                JSONObject data = new JSONObject()
                        .put("visitorId", visitor.visitorId)
                        .put("fetchedTime", visitor.fetchedTime);
                json.put(entry.getKey(), data);
            }
            SharedYouTubeSettings.SPOOF_VIDEO_STREAMS_CLIENT_IDS.save(json.toString());
        } catch (JSONException ex) {
            Logger.printException(() -> "Failed to update visitor IDs", ex);
        }
    }

    /**
     * @param authorization The Authorization header the requests of the client are sent with,
     *                      or null if they are signed out. A visitor id that is not saved yet is fetched with it.
     */
    @Nullable
    public static String getVisitorId(ClientType clientType, @Nullable String authorization) {
        String key = getCacheKey(clientType, Utils.isNotEmpty(authorization));
        VisitorData cachedData;
        synchronized (cache) {
            cachedData = cache.get(key);
        }
        if (cachedData != null && cachedData.isNotExpired()) {
            return cachedData.visitorId;
        }

        if (!Utils.isNetworkConnected()) {
            return null;
        }

        String fetchedVisitorId = send(clientType, authorization);
        if (Utils.isNotEmpty(fetchedVisitorId)) {
            saveVisitorId(key, fetchedVisitorId, false);
        }
        return fetchedVisitorId;
    }

    /**
     * @param signedIn  If the request of the client was signed in to an account.
     * @param visitorId The visitor id included in the response from the '/player' or '/reel/reel_item_watch' endpoint.
     */
    public static void updateVisitorIdIfNeed(ClientType clientType, boolean signedIn, @Nullable String visitorId) {
        // If it is not null, it means a new visitor id has been issued.
        if (Utils.isNotEmpty(visitorId)) {
            saveVisitorId(getCacheKey(clientType, signedIn), visitorId, true);
        }
    }

    private static String createInnertubeBody(ClientType clientType) {
        JSONObject innerTubeBody = new JSONObject();

        try {
            JSONObject context = new JSONObject();

            JSONObject client = new JSONObject();
            client.put("clientName", clientType.clientName);
            client.put("clientVersion", clientType.getClientVersion());
            String platform = clientType.clientPlatform;
            if (Utils.isNotEmpty(platform)) {
                client.put("platform", platform);
            }
            client.put("hl", "en-GB");
            client.put("gl", "GB");
            client.put("utcOffsetMinutes", 0);
            context.put("client", client);

            JSONObject request = new JSONObject();
            request.put("useSsl", true);
            context.put("request", request);

            JSONObject user = new JSONObject();
            user.put("lockedSafetyMode", false);
            context.put("user", user);

            innerTubeBody.put("context", context);
        } catch (JSONException ex) {
            Logger.printException(() -> "Failed to create innerTubeBody", ex);
        }

        return innerTubeBody.toString();
    }

    @Nullable
    private static String send(ClientType clientType, @Nullable String authorization) {
        final long start = System.currentTimeMillis();
        try {
            Utils.verifyOffMainThread();

            final int connectionTimeoutMillis = 5000;
            String url = String.format(YT_API_URL_FORMAT,
                    // TVHTML5 does not support the '/visitor_id' endpoint.
                    clientType == ClientType.TV_SABR || clientType == ClientType.TV_SABR_WII_U
                            || clientType == ClientType.TV_DASH ? "guide" : "visitor_id"
            );
            HttpURLConnection connection = Requester.openConnection(url);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Accept-Language", "en-GB, en;q=0.9");
            connection.setRequestProperty("Content-Type", "application/json");
            if (Utils.isNotEmpty(authorization)) {
                connection.setRequestProperty("Authorization", authorization);
            }
            connection.setRequestProperty("User-Agent", clientType.getUserAgent());
            connection.setRequestProperty("X-YouTube-Client-Name", String.valueOf(clientType.id));
            connection.setRequestProperty("X-YouTube-Client-Version", clientType.getClientVersion());
            connection.setConnectTimeout(connectionTimeoutMillis);
            connection.setReadTimeout(connectionTimeoutMillis);

            String innerTubeBody = createInnertubeBody(clientType);
            byte[] requestBody = innerTubeBody.getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(requestBody.length);
            connection.getOutputStream().write(requestBody);

            final int responseCode = connection.getResponseCode();
            if (responseCode == HttpURLConnection.HTTP_OK) {
                JSONObject response = Requester.parseJSONObjectAndDisconnect(connection);
                return response.getJSONObject("responseContext").getString("visitorData");
            }

            if (Logger.isDebugEnabled()) {
                String responseMessage = connection.getResponseMessage();
                Logger.LogMessage logMessage = () -> "Debug: Unexpected visitorId response code: "
                        + responseCode + " message: " + responseMessage + " client: " + clientType;
                if (BaseSettings.DEBUG_TOAST_ON_ERROR.get()) {
                    Logger.printException(logMessage);
                } else {
                    Logger.printDebug(logMessage);
                }
            }

            connection.disconnect();
        } catch (SocketTimeoutException ex) {
            Logger.LogMessage message = () -> "Debug: Fetch visitor data timeout";
            if (Logger.isDebugEnabled()) {
                Logger.printException(message, ex);
            } else {
                Logger.printInfo(message, ex);
            }
        } catch (IOException ex) {
            // A slow or broken connection, which is not an error of the patch.
            Logger.LogMessage message = () -> "Failed to fetch visitor data";
            if (Logger.isDebugEnabled()) {
                Logger.printException(message, ex);
            } else {
                Logger.printInfo(message, ex);
            }
        } catch (JSONException ex) {
            Logger.printException(() -> "Failed to parse visitor data", ex);
        } catch (Exception ex) {
            Logger.printException(() -> "send failure", ex);
        } finally {
            Logger.printDebug(() -> "Fetch took: " + (System.currentTimeMillis() - start) + "ms");
        }

        return null;
    }
}
