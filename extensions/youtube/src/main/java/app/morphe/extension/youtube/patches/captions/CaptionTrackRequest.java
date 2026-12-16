/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5226
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.CaptionLanguage.getLanguageKey;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;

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
        public Track(String url, String languageCode, boolean automatic) {
            this(url, languageCode, automatic, false);
        }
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
    public record Captions(List<Track> tracks, int defaultIndex, List<String> translationLanguages) {
        public Captions(List<Track> tracks, int defaultIndex) {
            this(tracks, defaultIndex, List.of());
        }

        public Captions {
            tracks = List.copyOf(tracks);
            translationLanguages = List.copyOf(translationLanguages);
        }

        /**
         * The track the transcript panel opens with, which YouTube picks on its servers:
         * an uploaded track of the app language, otherwise the default track.
         * Auto-generated tracks of the app language are skipped, because AI dubbed videos have
         * one for every dubbed language while the panel shows the original language.
         * <p>
         * A language selected in the panel menu is not followed. The panel then requests the
         * transcript with only a server token, so the language is not known here.
         *
         * @return The track, or null if there are no tracks.
         */
        @Nullable
        public Track transcriptTrack(Locale appLocale) {
            if (tracks.isEmpty()) return null;

            String appLanguage = getLanguageKey(appLocale.toLanguageTag());
            for (Track track : tracks) {
                if (!track.automatic() && appLanguage.equals(getLanguageKey(track.languageCode()))) {
                    return track;
                }
            }
            return tracks.get(Math.max(defaultIndex, 0));
        }
    }

    /**
     * A caption event. The clipboard path flattens line breaks.
     */
    public record Line(long startMs, long durationMs, String text) {
    }

    /**
     * Thread-safe cancellation handle for both {@code /player} and {@code timedtext} requests.
     */
    public static final class CancelToken {
        private final AtomicBoolean cancelled = new AtomicBoolean();
        private final AtomicReference<HttpURLConnection> activeConnection = new AtomicReference<>();

        public boolean isCancelled() {
            return cancelled.get();
        }

        void checkNotCancelled() throws IOException {
            if (cancelled.get()) {
                throw new IOException("Caption request cancelled");
            }
        }

        void attach(HttpURLConnection connection) throws IOException {
            activeConnection.set(connection);
            if (cancelled.get()) {
                activeConnection.compareAndSet(connection, null);
                connection.disconnect();
                throw new IOException("Caption request cancelled");
            }
        }

        void detach(HttpURLConnection connection) {
            activeConnection.compareAndSet(connection, null);
        }

        @Nullable
        public HttpURLConnection cancel() {
            cancelled.set(true);
            return activeConnection.getAndSet(null);
        }
    }

    private CaptionTrackRequest() {
    }

    /**
     * Must be called off the main thread.
     */
    public static Captions fetchCaptions(String videoId) throws IOException, JSONException {
        return fetchCaptions(videoId, false, null);
    }

    public static Captions fetchCaptions(String videoId, @Nullable CancelToken cancelToken)
            throws IOException, JSONException {
        return fetchCaptions(videoId, false, cancelToken);
    }

    static Captions fetchCaptions(String videoId, boolean export) throws IOException, JSONException {
        return fetchCaptions(videoId, export, null);
    }

    private static Captions fetchCaptions(String videoId, boolean export, @Nullable CancelToken cancelToken)
            throws IOException, JSONException {
        Utils.verifyOffMainThread();
        return fetchCaptionsUnchecked(videoId, export, cancelToken);
    }

    static Captions fetchCaptionsUnchecked(String videoId, @Nullable CancelToken cancelToken)
            throws IOException, JSONException {
        return fetchCaptionsUnchecked(videoId, false, cancelToken);
    }

    private static Captions fetchCaptionsUnchecked(String videoId, boolean export, @Nullable CancelToken cancelToken)
            throws IOException, JSONException {
        if (cancelToken != null) cancelToken.checkNotCancelled();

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
            if (cancelToken != null) cancelToken.attach(connection);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            renderer = new JSONObject(readJson(connection, export, cancelToken));
        } finally {
            if (cancelToken != null) cancelToken.detach(connection);
            connection.disconnect();
        }
        return parseCaptions(renderer);
    }

    static Captions parseCaptions(JSONObject playerResponse) throws JSONException {
        JSONObject renderer = playerResponse.optJSONObject("captions");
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
            } else if (audioTrack != null) {
                JSONArray indices = audioTrack.optJSONArray("captionTrackIndices");
                if (indices != null) defaultIndex = indices.optInt(0, -1);
            }
        }

        List<String> languages = new ArrayList<>();
        JSONArray translations = renderer.optJSONArray("translationLanguages");
        if (translations != null) {
            for (int i = 0; i < translations.length(); i++) {
                JSONObject language = translations.optJSONObject(i);
                if (language != null && language.opt("languageCode") instanceof String code) languages.add(code);
            }
        }
        return new Captions(tracks, defaultIndex < tracks.size() ? defaultIndex : -1, languages);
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

    public static List<Line> fetchLines(String trackUrl, boolean preserveSource) throws IOException, JSONException {
        Utils.verifyOffMainThread();
        return fetchLines(openTimedText(trackUrl), preserveSource);
    }

    static List<Line> fetchLines(HttpURLConnection connection, boolean preserveSource)
            throws IOException, JSONException {
        String response;
        try {
            // The signed URL comes from an independent, unauthenticated player request.
            // Headers captured from the native player cannot establish its account context.
            connection.setRequestProperty("User-Agent", USER_AGENT);
            response = readJson(connection, preserveSource, null);
        } finally {
            connection.disconnect();
        }

        return preserveSource ? parseExport(response) : parseLines(new JSONObject(response).optJSONArray("events"));
    }

    /** Release each JSON3 event after extracting its text. A full event tree can exceed the player heap. */
    static List<Line> parseExport(String response) throws JSONException {
        JSONTokener input = new JSONTokener(response);
        List<Line> lines = new ArrayList<>();
        boolean seen = false;
        if (input.nextClean() != '{') throw new JSONException("Expected caption document");
        char token = input.nextClean();
        if (token == '}' && input.nextClean() == 0) return lines;
        if (token == '}') throw new JSONException("Trailing caption data");
        input.back();
        do {
            Object key = input.nextValue();
            if (!(key instanceof String) || input.nextClean() != ':') throw new JSONException("Invalid caption field");
            if ("events".equals(key)) {
                if (seen || input.nextClean() != '[') throw new JSONException("Invalid caption events");
                seen = true;
                if (input.nextClean() != ']') {
                    input.back();
                    do {
                        Object event = input.nextValue();
                        if (event != JSONObject.NULL && (!(event instanceof JSONObject row) || !appendLine(row, true, lines)))
                            throw new JSONException("Malformed caption text");
                    } while ((token = input.nextClean()) == ',');
                    if (token != ']') throw new JSONException("Truncated caption events");
                }
            } else {
                input.nextValue();
            }
        } while ((token = input.nextClean()) == ',');
        if (token != '}' || input.nextClean() != 0) throw new JSONException("Invalid caption document");
        return lines;
    }

    static List<Line> parseLines(@Nullable JSONArray events) {
        List<Line> lines = new ArrayList<>();
        if (events == null) {
            return lines;
        }

        for (int i = 0; i < events.length(); i++) appendLine(events.optJSONObject(i), false, lines);
        return lines;
    }

    /** Null placeholders and window instructions are valid. A damaged text row must fail the whole export. */
    private static boolean appendLine(@Nullable JSONObject event, boolean preserveSource, List<Line> lines) {
        if (event == null) return true;
        JSONArray segments = event.optJSONArray("segs");
        if (segments == null) return !preserveSource || event.isNull("segs");
        final long startMs = readMilliseconds(event, "tStartMs", -1);
        if (!preserveSource && startMs < 0) return true;

        String text = "";
        StringBuilder combined = null;
        for (int j = 0, segmentsLength = segments.length(); j < segmentsLength; j++) {
            JSONObject segment = segments.optJSONObject(j);
            if (segment == null) {
                if (preserveSource && !segments.isNull(j)) return false;
                continue;
            }
            if (!(segment.opt("utf8") instanceof String value)) {
                if (preserveSource && !segment.isNull("utf8")) return false;
                continue;
            }
            if (value.isEmpty()) continue;
            if (combined != null) {
                combined.append(value);
            } else if (text.isEmpty()) {
                text = value;
            } else {
                combined = new StringBuilder(text).append(value);
            }
        }
        if (combined != null) text = combined.toString();
        // Blank ASR append events scroll the window. An append with text still carries speech.
        String line = preserveSource ? text : text.replace("\r\n", " ").replace('\r', ' ').replace('\n', ' ').trim();
        long duration = readMilliseconds(event, "dDurationMs",
                preserveSource ? 0 : DEFAULT_EVENT_DURATION_MILLISECONDS);
        if (duration <= 0 || (preserveSource && startMs > Long.MAX_VALUE - duration)) {
            duration = preserveSource ? 0 : DEFAULT_EVENT_DURATION_MILLISECONDS;
        }
        if (!line.trim().isEmpty() && startMs <= Long.MAX_VALUE - duration) {
            lines.add(new Line(startMs, duration, line));
        }
        return true;
    }

    static long readMilliseconds(JSONObject event, String key, long fallback) {
        Object value = event.opt(key);
        if (value instanceof Integer number) return number;
        if (value instanceof Long number) return number;
        if (!(value instanceof Number) && !(value instanceof String)) return fallback;
        try {
            return Long.parseLong(value.toString());
        } catch (NumberFormatException ex) {
            Logger.printDebug(() -> "Invalid caption event time: " + key + "", ex);
            return fallback;
        }
    }

    @Nullable
    public static JSONArray fetchTimedTextEvents(String trackUrl, @Nullable CancelToken cancelToken)
            throws IOException, JSONException {
        Utils.verifyOffMainThread();
        return fetchTimedTextEventsUnchecked(trackUrl, cancelToken);
    }

    @Nullable
    static JSONArray fetchTimedTextEventsUnchecked(String trackUrl, @Nullable CancelToken cancelToken)
            throws IOException, JSONException {
        if (cancelToken != null) cancelToken.checkNotCancelled();

        String cookies = trackUrl.contains("tlang=") && Utils.getContext() != null
                ? CaptionCookiesPatch.getCookiesForRequest(trackUrl)
                : null;
        HttpURLConnection connection = openTimedText(trackUrl);
        try {
            if (cookies != null && !cookies.isEmpty()) {
                connection.setRequestProperty("User-Agent", CaptionCookiesPatch.getUserAgent());
                connection.setRequestProperty("Cookie", cookies);
            } else {
                connection.setRequestProperty("User-Agent", USER_AGENT);
            }
            if (cancelToken != null) cancelToken.attach(connection);
            return new JSONObject(readJson(connection, false, cancelToken)).optJSONArray("events");
        } finally {
            if (cancelToken != null) cancelToken.detach(connection);
            connection.disconnect();
        }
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

    private static String readJson(
            HttpURLConnection connection,
            boolean export,
            @Nullable CancelToken cancelToken
    ) throws IOException, JSONException {
        if (cancelToken != null) cancelToken.checkNotCancelled();
        final int status = connection.getResponseCode();
        if (status != Requester.HTTP_STATUS_CODE_SUCCESS) {
            try (InputStream error = connection.getErrorStream()) {
                throw new IOException("Caption response code: " + status);
            }
        }
        try (InputStream input = connection.getInputStream();
             ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = input.read(buffer)) != -1) {
                if (cancelToken != null) cancelToken.checkNotCancelled();
                if (bytes.size() + count > MAX_RESPONSE_BYTES) throw new IOException("Caption response too large");
                bytes.write(buffer, 0, count);
            }
            if (cancelToken != null) cancelToken.checkNotCancelled();
            String text = bytes.toString(StandardCharsets.UTF_8.name());
            // Only pay for a second, reporting decode when a literal replacement character
            // and malformed input are indistinguishable. Other clients keep tolerant decoding.
            if (export && text.indexOf('\uFFFD') >= 0) {
                StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray()));
            }
            return text;
        }
    }
}
