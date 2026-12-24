/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.utils.requests;

import android.util.Pair;

import org.jetbrains.annotations.Nullable;
import org.json.JSONObject;

import java.net.HttpURLConnection;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.Future;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.FutureUtils;
import app.morphe.extension.shared.requests.RequestErrors;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.utils.JsonUtils;

@SuppressWarnings("unused")
public class ChannelIdRequest {
    // Must be less than 5 seconds to ensure Android "App not responding" dialog does not show.
    private static final int MAX_MILLISECONDS_TO_WAIT_FOR_FETCH = 3 * 1000;
    private final String videoId;
    private final Future<Pair<String, String>> future;
    private volatile String videoTitle = "";
    @Nullable
    private volatile HttpURLConnection openConnection;

    private static final Map<String, ChannelIdRequest> cache = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(50));

    private ChannelIdRequest(String videoId) {
        this.videoId = videoId;
        this.future = Utils.submitOnBackgroundThread(() -> fetch(videoId));
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    public boolean fetchIsDone() {
        return future.isDone();
    }

    /**
     * @return The pending fetch, to wait for it off the main thread.
     */
    public Future<Pair<String, String>> getFuture() {
        return future;
    }

    /**
     * Stops the fetch if it is not done yet, such as when nothing is waiting for it anymore.
     * The next request of the video fetches it again.
     */
    public void cancelIfNotDone() {
        if (future.isDone()) {
            return;
        }

        cache.remove(videoId, this);
        future.cancel(true);
        HttpURLConnection connection = openConnection;
        if (connection != null) {
            // Closing the connection also stops a response that is still being read.
            Utils.runOnBackgroundThread(connection::disconnect);
        }
    }

    @Nullable
    public Pair<String, String> getChannelInfo() {
        Logger.printDebug(() -> !fetchIsDone() && Utils.isCurrentlyOnMainThread()
                ? "Debug: Blocking main thread"
                : null);
        return FutureUtils.getOrNull(future, MAX_MILLISECONDS_TO_WAIT_FOR_FETCH, "getChannelId");
    }

    /**
     * @return The request of the video: the cached one, unless it failed, such as without a connection,
     * as a failed request is sent again.
     */
    public static ChannelIdRequest fetchRequestIfNeeded(String videoId) {
        return cache.compute(videoId, (id, request) -> {
            if (request != null) {
                if (!request.fetchIsDone()) {
                    return request;
                }
                try {
                    if (request.future.get() != null) {
                        return request;
                    }
                } catch (Exception ex) {
                    Logger.printDebug(() -> "Previous request failed: " + id);
                }
            }
            return new ChannelIdRequest(id);
        });
    }

    /** Reuses an existing response without starting a request or waiting for it. */
    public static String getVideoTitleIfAvailable(String videoId) {
        ChannelIdRequest request = cache.get(videoId);
        return request == null ? "" : request.videoTitle;
    }

    @Nullable
    private JSONObject sendRequest(String videoId, boolean watchPage) {
        Utils.verifyOffMainThread();

        final long startTime = System.currentTimeMillis();
        Logger.printDebug(() -> "Fetching config request");

        try {
            byte[] requestBody = watchPage
                    ? ChannelIdRoutes.createWatchPageBody(videoId)
                    : ChannelIdRoutes.createBody(videoId);
            HttpURLConnection connection = watchPage
                    ? ChannelIdRoutes.getWatchPageConnection()
                    : ChannelIdRoutes.getConnection(ChannelIdRoutes.GET_CHANNEL_ID);
            openConnection = connection;
            // The fetch can start before the constructor sets the future.
            if (future != null && future.isCancelled()) {
                return null; // Canceled before the request was sent.
            }
            Requester.writeBody(connection, requestBody);
            int responseCode = connection.getResponseCode();
            if (responseCode == 200 && connection.getContentLength() != 0) {
                return Requester.parseJSONObject(connection);
            }
            Logger.printInfo(() -> "Channel id request failed with code: " + responseCode);
        } catch (Exception ex) {
            RequestErrors.log("Channel id request", ex);
        } finally {
            Logger.printDebug(() -> "Fetched channel id request, took: " + (System.currentTimeMillis() - startTime) + "ms");
        }
        return null;
    }

    @Nullable
    private Pair<String, String> fetch(String videoId) {
        JSONObject json = sendRequest(videoId, false);
        JSONObject videoDetails = JsonUtils.findObject(json, "videoDetails");
        if (videoDetails != null) {
            if (videoId.equals(videoDetails.optString("videoId"))) {
                videoTitle = videoDetails.optString("title");
            }
            String channelId = videoDetails.optString("channelId", "");
            if (!channelId.isEmpty()) {
                return new Pair<>(videoDetails.optString("author", ""), channelId);
            }
        }

        // YouTube can answer the player request without the details of the video.
        Logger.printDebug(() -> "Player response has no channel, using the watch page: " + videoId);
        JSONObject watchPage = sendRequest(videoId, true);
        for (JSONObject content : JsonUtils.objects(JsonUtils.findArray(watchPage, "contents",
                "twoColumnWatchNextResults", "results", "results", "contents"))) {
            JSONObject owner = JsonUtils.findObject(content, "videoSecondaryInfoRenderer", "owner", "videoOwnerRenderer");
            String channelId = JsonUtils.findString(owner, "navigationEndpoint", "browseEndpoint", "browseId");
            if (channelId != null) {
                String name = String.join("", JsonUtils.strings(JsonUtils.findArray(owner, "title", "runs"), "text"));
                return new Pair<>(name, channelId);
            }
        }
        return null;
    }
}
