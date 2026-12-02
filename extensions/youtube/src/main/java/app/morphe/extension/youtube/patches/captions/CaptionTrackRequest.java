/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5226
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Fetches the caption tracks of a video and the text of a caption track.
 */
public final class CaptionTrackRequest {

    private static final int CONNECT_TIMEOUT_MILLISECONDS = 10_000;
    private static final int READ_TIMEOUT_MILLISECONDS = 15_000;
    private static final int MAX_RESPONSE_BYTES = 16 * 1024 * 1024;
    private static final String PLAYER_URL = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false";
    private static final String CLIENT_VERSION = "20.10.38";
    private static final String USER_AGENT =
            "com.google.android.youtube/" + CLIENT_VERSION + " (Linux; U; Android 11) gzip";
    /**
     * Display time of a caption event without a duration.
     */
    private static final long DEFAULT_EVENT_DURATION_MILLISECONDS = 2_000;

    /**
     * @param url          Timedtext url of the track.
     * @param automatic    If the track is auto-generated.
     * @param translatable If the track can be machine translated with a {@code tlang} parameter.
     */
    public record Track(String url, String languageCode, boolean automatic, boolean translatable) {
        /**
         * @return If the track is an AI enhanced variant of an auto-generated track.
         */
        public boolean gemini() {
            return url.contains("variant=gemini");
        }
    }

    /**
     * @param defaultIndex Index of the default track of the default audio track, or -1 if there is none.
     */
    public record Captions(List<Track> tracks, int defaultIndex) {
        public Captions {
            tracks = List.copyOf(tracks);
        }
    }

    /**
     * A caption event, with the line breaks of its text replaced by spaces.
     */
    public record Line(long startMs, long durationMs, String text) {
    }

    private CaptionTrackRequest() {
    }

    /**
     * Must be called off the main thread.
     */
    public static Captions fetchCaptions(String videoId) throws IOException, JSONException {
        Utils.verifyOffMainThread();

        JSONObject client = new JSONObject()
                .put("clientName", "ANDROID")
                .put("clientVersion", CLIENT_VERSION);
        JSONObject body = new JSONObject()
                .put("context", new JSONObject().put("client", client))
                .put("videoId", videoId);

        HttpURLConnection connection = Requester.openConnection(PLAYER_URL);
        connection.setRequestMethod("POST");
        connection.setConnectTimeout(CONNECT_TIMEOUT_MILLISECONDS);
        connection.setReadTimeout(READ_TIMEOUT_MILLISECONDS);
        connection.setInstanceFollowRedirects(false);
        connection.setRequestProperty("Content-Type", "application/json");
        connection.setRequestProperty("User-Agent", USER_AGENT);
        connection.setRequestProperty("X-YouTube-Client-Name", "3");
        connection.setRequestProperty("X-YouTube-Client-Version", CLIENT_VERSION);
        connection.setDoOutput(true);
        JSONObject renderer;
        try {
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            renderer = readJson(connection).optJSONObject("captions");
        } finally {
            connection.disconnect();
        }
        if (renderer != null) {
            renderer = renderer.optJSONObject("playerCaptionsTracklistRenderer");
        }
        if (renderer == null) {
            return new Captions(List.of(), -1);
        }

        List<Track> tracks = new ArrayList<>();
        JSONArray captionTracks = renderer.optJSONArray("captionTracks");
        if (captionTracks != null) {
            for (int i = 0, length = captionTracks.length(); i < length; i++) {
                JSONObject track = captionTracks.getJSONObject(i);
                tracks.add(new Track(
                        track.getString("baseUrl"),
                        track.getString("languageCode"),
                        "asr".equals(track.optString("kind")),
                        track.optBoolean("isTranslatable")
                ));
            }
        }

        int defaultIndex = -1;
        JSONArray audioTracks = renderer.optJSONArray("audioTracks");
        if (audioTracks != null) {
            JSONObject audioTrack = audioTracks.optJSONObject(renderer.optInt("defaultAudioTrackIndex"));
            if (audioTrack != null && audioTrack.optBoolean("hasDefaultTrack")) {
                defaultIndex = audioTrack.optInt("defaultCaptionTrackIndex", -1);
            }
        }

        return new Captions(tracks, defaultIndex < tracks.size() ? defaultIndex : -1);
    }

    /**
     * Must be called off the main thread.
     *
     * @param trackUrl Url of a {@link Track}, optionally with a {@code tlang} parameter.
     * @return Caption events with text.
     */
    public static List<Line> fetchLines(String trackUrl) throws IOException, JSONException {
        return fetchLines(trackUrl, false);
    }

    /**
     * Must be called off the main thread.
     *
     * @param keepLineBreaks Keep the line breaks of the caption text, instead of replacing them with spaces.
     */
    public static List<Line> fetchLines(String trackUrl, boolean keepLineBreaks) throws IOException, JSONException {
        Utils.verifyOffMainThread();

        HttpURLConnection connection = openTimedText(trackUrl);
        JSONArray events;
        try {
            connection.setRequestProperty("User-Agent", CaptionCookiesPatch.getUserAgent());
            String cookies = CaptionCookiesPatch.getCookies();
            if (Settings.SET_CAPTION_COOKIES.get() && !cookies.isEmpty()) {
                connection.setRequestProperty("Cookie", cookies);
            }
            for (Map.Entry<String, String> header : AuthUtils.getRequestHeader().entrySet()) {
                if (!header.getValue().isEmpty()) {
                    connection.setRequestProperty(header.getKey(), header.getValue());
                }
            }
            events = readJson(connection).optJSONArray("events");
        } finally {
            connection.disconnect();
        }

        return parseLines(events, keepLineBreaks);
    }

    static List<Line> parseLines(@Nullable JSONArray events) {
        return parseLines(events, false);
    }

    static List<Line> parseLines(@Nullable JSONArray events, boolean keepLineBreaks) {
        List<Line> lines = new ArrayList<>();
        if (events == null) {
            return lines;
        }

        for (int i = 0, length = events.length(); i < length; i++) {
            JSONObject event = events.optJSONObject(i);
            if (event == null) continue;

            JSONArray segments = event.optJSONArray("segs");
            final long startMs = event.optLong("tStartMs", -1);
            if (segments == null || startMs < 0) continue;

            StringBuilder text = new StringBuilder();
            for (int j = 0, segmentsLength = segments.length(); j < segmentsLength; j++) {
                JSONObject segment = segments.optJSONObject(j);
                if (segment != null) text.append(segment.optString("utf8"));
            }
            // Auto-generated tracks have append events that only add a line break to scroll
            // the caption window. Append events with text still carry speech.
            String line = keepLineBreaks
                    ? text.toString().replace("\r\n", "\n").replace('\r', '\n')
                    : text.toString().replace("\r\n", " ").replace('\r', ' ').replace('\n', ' ').trim();
            if (line.trim().isEmpty()) continue;

            long durationMs = event.optLong("dDurationMs", DEFAULT_EVENT_DURATION_MILLISECONDS);
            if (durationMs <= 0) durationMs = DEFAULT_EVENT_DURATION_MILLISECONDS;
            lines.add(new Line(startMs, durationMs, line));
        }
        return lines;
    }

    static HttpURLConnection openTimedText(String trackUrl) throws IOException {
        URI uri = AutoTranslateCaptionsPatch.timedTextUri(trackUrl);
        if (uri == null || uri.getRawFragment() != null) throw new IOException("Unverified timed text destination");

        // Keep the signed query bytes intact except for the output format.
        StringBuilder url = new StringBuilder(trackUrl.split("\\?", 2)[0]).append('?');
        String query = uri.getRawQuery();
        if (query != null && !query.isEmpty()) {
            for (String parameter : query.split("&")) {
                if (!parameter.startsWith("fmt=")) url.append(parameter).append('&');
            }
        }
        HttpURLConnection connection = Requester.openConnection(url.append("fmt=json3").toString());
        connection.setConnectTimeout(CONNECT_TIMEOUT_MILLISECONDS);
        connection.setReadTimeout(READ_TIMEOUT_MILLISECONDS);
        connection.setInstanceFollowRedirects(false);
        return connection;
    }

    private static JSONObject readJson(HttpURLConnection connection) throws IOException, JSONException {
        final int status = connection.getResponseCode();
        if (status != Requester.HTTP_STATUS_CODE_SUCCESS) {
            throw new IOException("Caption response code: " + status);
        }
        try (InputStream input = connection.getInputStream();
             ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (bytes.size() + count > MAX_RESPONSE_BYTES) throw new IOException("Caption response too large");
                bytes.write(buffer, 0, count);
            }
            return new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
        }
    }
}
