/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6970
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.livecalendar;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.utils.JsonUtils;

/**
 * An upcoming live stream or Premiere.
 */
record UpcomingStream(String videoId, String title, String channel, long startMillis, long endMillis) {

    private static final String PLAYER_URL = "https://youtubei.googleapis.com/youtubei/v1/player"
            + "?prettyPrint=false"
            + "&fields=playabilityStatus.liveStreamability.liveStreamabilityRenderer.offlineSlate"
            + ".liveStreamOfflineSlateRenderer.scheduledStartTime"
            + ",microformat.playerMicroformatRenderer.liveBroadcastDetails.startTimestamp"
            + ",videoDetails.title,videoDetails.author,videoDetails.lengthSeconds";
    private static final int TIMEOUT_MILLISECONDS = 10_000;

    /**
     * Live streams have no planned end.
     */
    private static final long DEFAULT_LENGTH_MILLISECONDS = TimeUnit.HOURS.toMillis(1);

    CalendarEvent.Details details() {
        return new CalendarEvent.Details(title, startMillis);
    }

    String description() {
        return channel + "\n" + CalendarEvent.getVideoUrl(videoId);
    }

    /**
     * Must be called off the main thread.
     *
     * @return The stream, or null if the request failed or the video has no planned start.
     */
    @Nullable
    static UpcomingStream fetch(String videoId) {
        Utils.verifyOffMainThread();

        try {
            return parse(videoId, request(videoId));
        } catch (IOException | JSONException ex) {
            Logger.printInfo(() -> "Could not fetch the upcoming stream: " + videoId, ex);
            return null;
        }
    }

    /**
     * Sent as the website and without the account of the user, which is enough to get the planned start.
     */
    private static JSONObject request(String videoId) throws IOException, JSONException {
        Locale locale = Requester.getAppLocale();
        JSONObject client = new JSONObject()
                .put("clientName", "WEB")
                .put("clientVersion", "2.20250101.00.00")
                .put("hl", locale.getLanguage())
                .put("gl", locale.getCountry());
        JSONObject body = new JSONObject()
                .put("context", new JSONObject().put("client", client))
                .put("videoId", videoId);

        HttpURLConnection connection = Requester.openConnection(PLAYER_URL);
        try {
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(TIMEOUT_MILLISECONDS);
            connection.setReadTimeout(TIMEOUT_MILLISECONDS);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setDoOutput(true);
            Requester.writeBody(connection, body.toString().getBytes(StandardCharsets.UTF_8));
            return Requester.parseJSONObject(connection);
        } finally {
            connection.disconnect();
        }
    }

    @Nullable
    static UpcomingStream parse(String videoId, JSONObject response) {
        JSONObject details = response.optJSONObject("videoDetails");
        final long startMillis = getStartMillis(response);
        if (details == null || startMillis == 0) return null;

        // Zero for live streams, and the length of the video for Premieres.
        final long lengthMillis = TimeUnit.SECONDS.toMillis(details.optLong("lengthSeconds"));
        return new UpcomingStream(videoId, details.optString("title"), details.optString("author"),
                startMillis, startMillis + (lengthMillis > 0 ? lengthMillis : DEFAULT_LENGTH_MILLISECONDS));
    }

    private static long getStartMillis(JSONObject response) {
        JSONObject slate = JsonUtils.findObject(response, "playabilityStatus", "liveStreamability",
                "liveStreamabilityRenderer", "offlineSlate", "liveStreamOfflineSlateRenderer");
        final long startSeconds = slate == null ? 0 : slate.optLong("scheduledStartTime");
        if (startSeconds > 0) return TimeUnit.SECONDS.toMillis(startSeconds);

        // Also present if the server asks to sign in to play the video.
        String start = JsonUtils.findString(response, "microformat", "playerMicroformatRenderer",
                "liveBroadcastDetails", "startTimestamp");
        return start == null ? 0 : OffsetDateTime.parse(start).toInstant().toEpochMilli();
    }
}
