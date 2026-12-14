/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.discordrpc;

import static app.morphe.extension.shared.patches.AppCheckPatch.IS_YOUTUBE_MUSIC;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;

/**
 * Finds the artwork of a track or video as a public image URL, which the media session does not have.
 */
final class TrackArtwork {

    private static final String PLAYER_URL = "https://music.youtube.com/youtubei/v1/player?prettyPrint=false";
    private static final String CLIENT_NAME = "WEB_REMIX";
    private static final String CLIENT_VERSION = "1.20260914.01.00";
    private static final int TIMEOUT_MS = 8_000;

    private TrackArtwork() {
    }

    /**
     * @return On YouTube Music, the largest square thumbnail, which is the album art of songs.
     * Video thumbnail if there is none or the request fails, and on YouTube.
     */
    static String getThumbnailUrl(String videoId) {
        Utils.verifyOffMainThread();
        // Unlike hqdefault this thumbnail has no black bars above and below the video,
        // and unlike maxresdefault it exists for every video.
        if (!IS_YOUTUBE_MUSIC) return "https://i.ytimg.com/vi/" + videoId + "/mqdefault.jpg";

        try {
            HttpURLConnection connection = Requester.openConnection(PLAYER_URL);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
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
            if (status == Requester.HTTP_STATUS_CODE_SUCCESS) {
                // The video does not have to be playable with this client, the details are still there.
                JSONObject details = Requester.parseJSONObjectAndDisconnect(connection)
                        .optJSONObject("videoDetails");
                String url = details == null ? null : getLargestSquareThumbnail(details);
                if (url != null) return url;
            } else {
                Logger.printDebug(() -> "Thumbnail request failed with HTTP " + status);
                connection.disconnect();
            }
        } catch (IOException | JSONException ex) {
            Logger.printDebug(() -> "Thumbnail request failed", ex);
        }

        return "https://i.ytimg.com/vi/" + videoId + "/hqdefault.jpg";
    }

    @Nullable
    private static String getLargestSquareThumbnail(JSONObject videoDetails) throws JSONException {
        JSONObject thumbnail = videoDetails.optJSONObject("thumbnail");
        JSONArray thumbnails = thumbnail == null ? null : thumbnail.optJSONArray("thumbnails");
        if (thumbnails == null) return null;

        String bestUrl = null;
        int bestWidth = 0;
        for (int i = 0, length = thumbnails.length(); i < length; i++) {
            JSONObject candidate = thumbnails.getJSONObject(i);
            final int width = candidate.optInt("width");
            if (width > bestWidth && width == candidate.optInt("height")) {
                bestWidth = width;
                bestUrl = candidate.getString("url");
            }
        }
        return bestUrl;
    }
}
