/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6970
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.livecalendar;

import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.time.OffsetDateTime;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.utils.JsonUtils;
import app.morphe.extension.youtube.patches.utils.requests.ChannelSearchRoutes;

/**
 * An upcoming live stream or Premiere.
 */
record UpcomingStream(String videoId, String title, String channel, long startMillis, long endMillis) {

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
     * Must be called off the main thread. Sent without the account of the user.
     *
     * @return The stream, or null if the request failed or the video has no planned start.
     */
    @Nullable
    static UpcomingStream fetch(String videoId) {
        JSONObject response = ChannelSearchRoutes.fetch(ChannelSearchRoutes.GET_UPCOMING_STREAM,
                ChannelSearchRoutes.createVideoBody(videoId, Requester.getAppLocale()));
        return response == null ? null : parse(videoId, response);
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
