/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3883
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils.requests;

import android.net.Uri;

import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.net.HttpURLConnection;
import java.security.SecureRandom;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.shared.requests.Requester;

/**
 * Adds a video to the watch history of the account, as if it was watched to the end or to a given position,
 * the same way as the {@code --mark-watched} option of yt-dlp.
 */
public final class MarkWatchedRequest {

    /**
     * Characters of the client playback nonce, which identifies a playback in the reports.
     */
    private static final String CPN_ALPHABET =
            "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_";

    private static final int CPN_LENGTH = 16;

    private static final int CONNECTION_TIMEOUT_MILLISECONDS = 10 * 1000;

    /**
     * Length used if neither the report url nor the player response has one.
     */
    private static final double FALLBACK_LENGTH_SECONDS = 1.5;

    private static final SecureRandom random = new SecureRandom();

    private MarkWatchedRequest() {
    }

    public static void markWatched(String videoId) {
        markWatched(videoId, -1L, null);
    }

    /**
     * @param onResult Called on the main thread with whether the video was added to the watch history,
     *                 or not at all if no account is signed in.
     */
    public static void markWatched(String videoId, @Nullable Consumer<Boolean> onResult) {
        markWatched(videoId, -1L, onResult);
    }

    /**
     * Adds a video to the watch history of the account at the given playback position.
     *
     * @param positionMillis Playback position in milliseconds, or negative to report the video as watched to the end.
     * @param onResult       Called on the main thread with whether the video was added to the watch history,
     *                       or not at all if no account is signed in.
     */
    public static void markWatched(String videoId, long positionMillis, @Nullable Consumer<Boolean> onResult) {
        markWatched(videoId, positionMillis, onResult, false);
    }

    /** Reports offline playback and always completes the callback, including when signed out. */
    public static void markOfflinePlaybackWatched(String videoId, long positionMillis, Consumer<Boolean> onResult) {
        markWatched(videoId, positionMillis, Objects.requireNonNull(onResult), true);
    }

    private static void markWatched(String videoId, long positionMillis,
                                    @Nullable Consumer<Boolean> onResult, boolean notifySignedOut) {
        Objects.requireNonNull(videoId);
        if (AuthUtils.isNotLoggedIn() || (notifySignedOut && AuthUtils.isIncognito())) {
            Logger.printDebug(() -> "Not signed in or incognito, not marking as watched: " + videoId);
            if (notifySignedOut && onResult != null) {
                Utils.runOnMainThread(() -> onResult.accept(false));
            }
            return;
        }
        // The headers of the account that is signed in now, not when the request runs.
        Map<String, String> authHeaders = AuthUtils.getRequestHeader();
        Object requestAccountEpoch = AuthUtils.getAccountEpoch();
        Utils.runOnBackgroundThread(() -> {
            // A queued offline report must never be sent after changing account or
            // entering incognito, even if it was accepted before the transition.
            final boolean marked = notifySignedOut
                    && (AuthUtils.isIncognito() || requestAccountEpoch != AuthUtils.getAccountEpoch())
                    ? false : sendRequest(videoId, positionMillis, authHeaders);
            if (onResult != null) {
                Utils.runOnMainThread(() -> onResult.accept(marked));
            }
        });
    }

    /**
     * @return If the video was added to the watch history.
     */
    private static boolean sendRequest(String videoId, long positionMillis, Map<String, String> authHeaders) {
        Utils.verifyOffMainThread();

        try {
            JSONObject player = PlaylistRoutes.sendOrThrow(PlaylistRoutes.GET_PLAYBACK_TRACKING,
                    PlaylistRoutes.videoBody(videoId), authHeaders, "Playback tracking");
            if (player == null) {
                return false;
            }

            JSONObject playbackTracking = player.optJSONObject("playbackTracking");
            if (playbackTracking == null) {
                Logger.printInfo(() -> "No playback tracking: " + videoId);
                return false;
            }

            // The report urls carry no length ('len'), so the reports use the length of the video.
            JSONObject videoDetails = player.optJSONObject("videoDetails");
            final double videoLength = videoDetails == null ? 0 : videoDetails.optDouble("lengthSeconds", 0);
            // Both reports belong to the same playback.
            String cpn = createCpn();

            // The playback report starts the playback, the watch time report adds it to the watch history.
            if (sendReport(getBaseUrl(playbackTracking, "videostatsPlaybackUrl"), false, cpn, videoLength, positionMillis, authHeaders)
                    && sendReport(getBaseUrl(playbackTracking, "videostatsWatchtimeUrl"), true, cpn, videoLength, positionMillis, authHeaders)) {
                Logger.printDebug(() -> "Marked as watched: " + videoId);
                return true;
            }
        } catch (Exception ex) {
            Logger.printInfo(() -> "Mark as watched failed: " + videoId, ex);
        }
        return false;
    }

    /**
     * @param videoLengthSeconds The length of the video, or 0 if unknown.
     * @param positionMillis     Playback position, or negative for right before the end of the video.
     * @return The playback position to report in seconds, within the length of the video.
     */
    static double resolveReportPositionSeconds(double videoLengthSeconds, long positionMillis) {
        double length = videoLengthSeconds > 0 ? videoLengthSeconds : FALLBACK_LENGTH_SECONDS;
        double maxPosition = Math.max(0.0, length - 1.0);
        if (positionMillis < 0L) {
            return maxPosition;
        }
        double requested = positionMillis / 1000.0;
        if (videoLengthSeconds <= 0) {
            return Math.max(FALLBACK_LENGTH_SECONDS, requested);
        }
        double minPosition = Math.min(FALLBACK_LENGTH_SECONDS, maxPosition);
        return Math.max(minPosition, Math.min(requested, maxPosition));
    }

    @Nullable
    private static String getBaseUrl(JSONObject playbackTracking, String key) {
        JSONObject url = playbackTracking.optJSONObject(key);
        return url == null || !url.has("baseUrl") ? null : url.optString("baseUrl");
    }

    /**
     * @param isWatchTime    If the report is the watch time report, which needs the watched range.
     * @param cpn            The playback nonce, the same for both reports.
     * @param videoLength    The length of the video in seconds from the player response, or 0 if unknown.
     * @param positionMillis Playback position in milliseconds, or negative to report right before the end.
     * @return If the report was sent.
     */
    private static boolean sendReport(@Nullable String baseUrl, boolean isWatchTime, String cpn,
                                      double videoLength, long positionMillis,
                                      Map<String, String> authHeaders) throws Exception {
        if (baseUrl == null || baseUrl.isEmpty()) {
            Logger.printInfo(() -> "No report url, watch time: " + isWatchTime);
            return false;
        }

        Uri uri = Uri.parse(baseUrl);
        Map<String, String> parameters = new LinkedHashMap<>();
        for (String name : uri.getQueryParameterNames()) {
            parameters.put(name, uri.getQueryParameter(name));
        }

        double length = videoLength;
        try {
            String lengthParameter = parameters.get("len");
            if (lengthParameter != null) {
                double parsed = Double.parseDouble(lengthParameter);
                if (parsed > 0) {
                    length = parsed;
                }
            }
        } catch (NumberFormatException ex) {
            Logger.printDebug(() -> "sendReport failure", ex);
        }
        String position = String.valueOf(resolveReportPositionSeconds(length, positionMillis));

        parameters.put("ver", "2");
        parameters.put("cpn", cpn);
        parameters.put("cmt", position);
        // Otherwise the playback is reported as a Short.
        parameters.put("el", "detailpage");
        if (isWatchTime) {
            parameters.put("st", "0");
            parameters.put("et", position);
        }

        Uri.Builder builder = uri.buildUpon().clearQuery();
        for (Map.Entry<String, String> parameter : parameters.entrySet()) {
            builder.appendQueryParameter(parameter.getKey(), parameter.getValue());
        }

        HttpURLConnection connection = Requester.openConnection(builder.build().toString());
        try {
            connection.setRequestProperty("User-Agent", PlaylistRoutes.getUserAgent());
            Requester.setHeaders(connection, authHeaders);
            connection.setUseCaches(false);
            connection.setConnectTimeout(CONNECTION_TIMEOUT_MILLISECONDS);
            connection.setReadTimeout(CONNECTION_TIMEOUT_MILLISECONDS);

            final int responseCode = connection.getResponseCode();
            if (responseCode / 100 != 2) {
                Logger.printInfo(() -> "Report failed with code: " + responseCode + ", watch time: " + isWatchTime);
                return false;
            }
            return true;
        } finally {
            connection.disconnect();
        }
    }

    private static String createCpn() {
        StringBuilder cpn = new StringBuilder(CPN_LENGTH);
        for (int i = 0; i < CPN_LENGTH; i++) {
            cpn.append(CPN_ALPHABET.charAt(random.nextInt(256) & 63));
        }
        return cpn.toString();
    }
}


