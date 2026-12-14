/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6402
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.returnyoutubedislike.ReturnYouTubeDislike;

/**
 * Shows the view count of the song or video in the player, before the like button of the action bar.
 */
@SuppressWarnings("unused")
public final class PlayerViewCountPatch {

    static final boolean ENABLED = Settings.PLAYER_VIEW_COUNT.get();

    private static final String PLAYER_URL = "https://music.youtube.com/youtubei/v1/player?prettyPrint=false";
    private static final String CLIENT_NAME = "WEB_REMIX";
    private static final String CLIENT_VERSION = "1.20260914.01.00";
    private static final int TIMEOUT_MILLISECONDS = 8_000;
    private static final int MAX_CACHED_COUNTS = 100;

    private static final Map<String, Long> viewCounts = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(MAX_CACHED_COUNTS));

    @Nullable
    private static volatile String currentVideoId;

    /**
     * Formatted count of the track on screen, or null if it is not known. Main thread only.
     */
    @Nullable
    private static String currentCount;

    /**
     * If the count of the track on screen is being fetched. Main thread only.
     */
    private static boolean currentLoading;

    /**
     * Views of the players that are attached. Main thread only.
     */
    private static final Set<PlayerViewCountView> views = Collections.newSetFromMap(new WeakHashMap<>());

    private PlayerViewCountPatch() {
    }

    /**
     * Injection point.
     */
    public static void newVideoLoaded(@Nullable String videoId) {
        if (!ENABLED || videoId == null || videoId.isEmpty() || videoId.equals(currentVideoId)) {
            return;
        }
        try {
            currentVideoId = videoId;
            Long cached = viewCounts.get(videoId);
            showCount(videoId, cached, cached == null);
            if (cached != null) {
                return;
            }
            Utils.runOnBackgroundThread(() -> {
                Long count = fetchViewCount(videoId);
                if (count != null) {
                    viewCounts.put(videoId, count);
                }
                showCount(videoId, count, false);
            });
        } catch (Exception ex) {
            Logger.printException(() -> "newVideoLoaded failure", ex);
        }
    }

    static void addView(PlayerViewCountView view) {
        views.add(view);
        view.setCount(currentCount, currentLoading);
    }

    static void removeView(PlayerViewCountView view) {
        views.remove(view);
    }

    /**
     * @param loading If the count is being fetched. The count of the previous track is then kept in
     *                view without its number, so the buttons do not move until the count is known.
     */
    private static void showCount(String videoId, @Nullable Long count, boolean loading) {
        Utils.runOnMainThread(() -> {
            if (!videoId.equals(currentVideoId)) {
                return;
            }
            currentCount = count == null ? null : ReturnYouTubeDislike.formatLikeCount(count);
            currentLoading = loading;
            for (PlayerViewCountView view : views) {
                view.setCount(currentCount, loading);
            }
        });
    }

    @Nullable
    private static Long fetchViewCount(String videoId) {
        Utils.verifyOffMainThread();
        try {
            HttpURLConnection connection = Requester.openConnection(PLAYER_URL);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setConnectTimeout(TIMEOUT_MILLISECONDS);
            connection.setReadTimeout(TIMEOUT_MILLISECONDS);
            connection.setRequestProperty("Content-Type", "application/json");

            JSONObject client = new JSONObject()
                    .put("clientName", CLIENT_NAME)
                    .put("clientVersion", CLIENT_VERSION);
            byte[] body = new JSONObject()
                    .put("videoId", videoId)
                    .put("context", new JSONObject().put("client", client))
                    .toString()
                    .getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = connection.getOutputStream()) {
                out.write(body);
            }

            final int status = connection.getResponseCode();
            if (status != Requester.HTTP_STATUS_CODE_SUCCESS) {
                Logger.printDebug(() -> "View count request failed with HTTP " + status);
                connection.disconnect();
                return null;
            }

            // The track does not have to be playable with this client, the details are still there.
            JSONObject details = Requester.parseJSONObjectAndDisconnect(connection)
                    .optJSONObject("videoDetails");
            if (details == null || !details.has("viewCount")) {
                Logger.printDebug(() -> "No view count for " + videoId);
                return null;
            }
            final long count = details.getLong("viewCount");
            Logger.printDebug(() -> "View count of " + videoId + ": " + count);
            return count;
        } catch (IOException | JSONException ex) {
            Logger.printDebug(() -> "View count request failed", ex);
        }
        return null;
    }
}
