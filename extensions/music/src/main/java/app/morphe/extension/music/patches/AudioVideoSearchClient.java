/*
 * Copyright 2026 Morphe.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.os.Build;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.MalformedJsonException;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.Reader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.charset.CharacterCodingException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.music.patches.album.PlayAlbumSongsPatch;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.spoof.requests.StreamingDataRequest;
import app.morphe.extension.shared.spoof.requests.StreamingDataRequest.MusicPlayerHeaders;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.music.settings.Settings;

import static app.morphe.extension.music.patches.AudioVideoSearch.*;
import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.AUDIO_TYPE;
import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.INNERTUBE_KEY_QUERY;
import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.INNERTUBE_URL;
import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.SEARCH_URL;

/** Bounded metadata requests. Always asks YouTube Music for playback eligibility. */
final class AudioVideoSearchClient implements AudioVideoSearch.Catalog {
    private static final String WEB_SEARCH = "https://www.youtube.com/youtubei/v1/search?prettyPrint=false";
    private static final String SONGS_FILTER = "EgWKAQIIAWoKEAkQBRAKEAMQBA==";
    private static final String APP_VERSION = "7.27.52";
    private static final String APP_AGENT = "com.google.android.apps.youtube.music/" + APP_VERSION
            + " (Linux; U; Android 14)";
    private static final int MAX_MUSIC_RESULTS = 12;
    private static final String MUSIC_LIST_MODEL = "musicListItemWrapperModel";
    private static final int MAX_BODY_BYTES = 1_048_576;
    // Limit bytes processed, independently of the small projection retained in memory.
    static final int MAX_MORPHE_SCAN_BYTES = 8 * MAX_BODY_BYTES;
    private static final int MAX_MORPHE_DEPTH = 32;
    private static final int MAX_MORPHE_JSON_DEPTH = 96;
    private static final int MAX_PROJECTED_NODES = 2_000;
    private static final int MAX_TOKEN_CHARS = 2_048;
    private static final int MAX_RETAINED_CHARS = 48 * 1_024;
    private static final Set<String> MORPHE_FIELDS = Set.of(
            "flexColumns", "fixedColumns", "musicResponsiveListItemFlexColumnRenderer",
            "musicResponsiveListItemFixedColumnRenderer", "text", "simpleText", "runs", "navigationEndpoint",
            "watchEndpoint", "playlistItemData", "videoId", "overlay", "musicItemThumbnailOverlayRenderer",
            "content", "musicPlayButtonRenderer", "playNavigationEndpoint", "title", "subtitle", "onTap",
            "thumbnailOverlay", "browseEndpoint", "browseId", "browseEndpointContextSupportedConfigs",
            "browseEndpointContextMusicConfig", "pageType", "watchEndpointMusicSupportedConfigs",
            "watchEndpointMusicConfig", "musicVideoType", "musicListItemData", "innertubeCommand");
    private static final int MAX_REQUESTS = 8;
    private static final int MAX_DEPTH = 22;
    private static final int CONNECT_TIMEOUT_MS = 1_500;
    private static final int READ_TIMEOUT_MS = 2_000;
    static final long SEARCH_TIMEOUT_MS = 13_000;
    private static final long DISCOVERY_TIMEOUT_MS = 8_000;
    private static final long SOURCE_TIMEOUT_MS = 3_000;
    private static final long RESERVED_DISCOVERY_MS = 1_000;
    private static final long REQUEST_TIMEOUT_MS = 2_000;

    private enum Client { ANDROID_MUSIC, WEB_REMIX, WEB }

    private final EnableAudioVideoSwitchPatch.Condition current;
    private final long startedNanos = System.nanoTime();
    private final long operation;
    private final long deadlineNanos = startedNanos + TimeUnit.MILLISECONDS.toNanos(SEARCH_TIMEOUT_MS);
    private final long discoveryDeadline = startedNanos + TimeUnit.MILLISECONDS.toNanos(DISCOVERY_TIMEOUT_MS);
    private final Locale locale = Requester.getAppLocale();
    private final String date;
    private int requests;
    private int verificationRequests;

    @Override
    public int verificationSlots() {
        return Math.min(4, MAX_REQUESTS - requests + verificationRequests);
    }

    AudioVideoSearchClient(EnableAudioVideoSwitchPatch.Condition current, long operation) {
        this.current = current;
        this.operation = operation;
        SimpleDateFormat format = new SimpleDateFormat("yyyyMMdd", Locale.ROOT);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        date = format.format(new Date(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)));
    }

    @Override
    public Native nativeInfo(String videoId) throws IOException, JSONException {
        JSONObject response = request(INNERTUBE_URL + "next" + INNERTUBE_KEY_QUERY, Client.WEB_REMIX,
                new JSONObject().put("videoId", videoId).put("isAudioOnly", true), "NEXT", true);
        return parseNative(response, videoId);
    }

    static Native parseNative(JSONObject response, String videoId) {
        List<JSONObject> rows = new ArrayList<>();
        collect(response.opt("contents"), "playlistPanelVideoRenderer", rows, 45, 0);
        Recording track = null;
        for (JSONObject row : rows) {
            if (videoId.equals(row.optString("videoId"))) {
                track = panelVideo(row);
                break;
            }
        }
        List<Recording> counterparts = new ArrayList<>();
        List<JSONObject> wrappers = new ArrayList<>();
        collect(response.opt("contents"), "playlistPanelVideoWrapperRenderer", wrappers, 24, 0);
        for (JSONObject wrapper : wrappers) {
            JSONObject primary = child(child(wrapper, "primaryRenderer"), "playlistPanelVideoRenderer");
            JSONArray counterpart = wrapper.optJSONArray("counterpart");
            if (counterpart == null) continue;
            List<JSONObject> group = new ArrayList<>();
            group.add(primary);
            for (int i = 0; i < Math.min(counterpart.length(), 4); i++) {
                group.add(child(child(counterpart.optJSONObject(i), "counterpartRenderer"), "playlistPanelVideoRenderer"));
            }
            if (group.stream().noneMatch(row -> row != null && videoId.equals(row.optString("videoId")))) continue;
            for (JSONObject row : group) {
                if (row == null) continue;
                if (videoId.equals(row.optString("videoId"))) {
                    if (track == null) track = panelVideo(row);
                } else {
                    counterparts.add(panelVideo(row));
                }
            }
            break;
        }

        // Only decode song IDs from an official album endpoint, the same ABI used by PlayAlbumSongs.
        JSONObject watch = child(child(response, "currentVideoEndpoint"), "watchEndpoint");
        if (watch != null && track != null && videoId.equals(watch.optString("videoId"))
                && watch.optString("playlistId").startsWith(PlayAlbumSongsPatch.YOUTUBE_MUSIC_ALBUM_PREFIX)) {
            String id = PlayAlbumSongsPatch.songVideoIdOfParams(watch.optString("params"));
            if (VideoInformation.isVideoId(id)) {
                counterparts.add(new Recording(id, track.title(), track.artists(), track.album(),
                        track.albumId(), "", "", false, AUDIO_TYPE, 0, true));
            }
        }
        return new Native(track, counterparts);
    }

    @Override
    public List<Recording> search(Source source, String query, Direction direction) throws IOException, JSONException {
        if (query.trim().isEmpty()) return List.of();
        JSONObject payload = new JSONObject().put("query", query);
        var client = switch (source) {
            case MORPHE -> Client.ANDROID_MUSIC;
            case MUSIC -> Client.WEB_REMIX;
            case YOUTUBE -> Client.WEB;
        };
        if (source == Source.MUSIC && direction == Direction.AUDIO) payload.put("params", SONGS_FILTER);
        JSONObject response = request(source == Source.YOUTUBE ? WEB_SEARCH : SEARCH_URL, client, payload, source.name(), true);
        return parseSearch(response, source);
    }

    static List<Recording> parseSearch(JSONObject response, Source source) {
        List<Recording> results = new ArrayList<>();
        List<JSONObject> rows = new ArrayList<>();
        Object contents = response.opt("contents");
        if (source == Source.YOUTUBE) {
            collect(contents, "videoRenderer", rows, MAX_MUSIC_RESULTS, 0);
            for (JSONObject row : rows) results.add(youtubeVideo(row));
        } else {
            collect(contents, "musicResponsiveListItemRenderer", rows, MAX_MUSIC_RESULTS, 0);
            for (JSONObject row : rows) results.add(musicSearchRow(row));
            rows.clear();
            collect(contents, MUSIC_LIST_MODEL, rows, MAX_MUSIC_RESULTS - results.size(), 0);
            for (JSONObject row : rows) {
                Recording decoded = musicModelRow(row);
                if (decoded != null) results.add(decoded);
            }
            rows.clear();
            collect(contents, "musicCardShelfRenderer", rows, 2, 0);
            for (JSONObject card : rows) {
                JSONObject endpoint = child(child(card, "onTap"), "watchEndpoint");
                if (endpoint == null) endpoint = overlayEndpoint(card.optJSONObject("thumbnailOverlay"));
                if (endpoint != null) {
                    results.add(withByline(endpoint.optString("videoId"), text(card.optJSONObject("title")),
                            card.optJSONObject("subtitle"), "", endpoint));
                }
            }
        }
        return results;
    }

    @Override
    public Playback playback(String videoId, boolean source) throws IOException, JSONException {
        return requestPlayback(videoId, source ? "SOURCE_PLAYER" : "PLAYER");
    }

    @Override
    public Playback cachedPlayback(String videoId) throws IOException, JSONException {
        return requestPlayback(videoId, "CACHE_PLAYER");
    }

    // A nearby unmodified request from the native Music client supplies the same-origin session.
    // A newer signed-out request clears it. Nothing is persisted or forwarded to discovery.
    private static final long SESSION_MAX_AGE_MS = 120_000;
    private static final String GOOGLE_PLAYER = "https://youtubei.googleapis.com/youtubei/v1/player";
    private static final String WATCH_PATH = "/youtubei/v1/get_watch";
    @Nullable private static volatile NativeRoute nativeRoute;

    record PlayerSession(String endpoint, String authorization, String visitor, String page, long capturedAt) {
        boolean fresh(long now) {
            return isRecent(capturedAt, now);
        }

        @Override public String toString() {
            return "Native Music player session";
        }
    }

    private record NativeRoute(String endpoint, long observedAt, @Nullable PlayerSession session, String observation) {}

    private static boolean isRecent(long from, long now) {
        return now >= from && now - from < SESSION_MAX_AGE_MS;
    }

    static void capturePlayerSession(String url, Map<String, String> headers) {
        if (!Settings.ENABLE_AUDIO_VIDEO_SWITCH.get()) {
            nativeRoute = null;
            return;
        }
        String endpoint = verificationEndpoint(url);
        if (endpoint == null) return;
        long now = SystemClock.elapsedRealtime();
        if (isWatchEndpoint(endpoint)) {
            // Observe routing only. get_watch credentials are already owned by Spoof video streams.
            nativeRoute = new NativeRoute(endpoint, now, null, "get_watch");
            return;
        }
        PlayerSession session = sessionFor(endpoint, headers, now);
        String observation = session != null ? "player_session"
                : headers == null || header(headers, "Authorization").isEmpty() ? "player_no_bearer"
                : "player_credentials_not_accepted";
        nativeRoute = new NativeRoute(endpoint, now, session, observation);
    }

    @Nullable
    static String verificationEndpoint(String url) {
        if (url == null || url.length() > 4096
                || !url.contains("/youtubei/v1/player") && !url.contains(WATCH_PATH)) return null;
        try {
            URI uri = URI.create(url);
            String host = uri.getHost();
            String path = uri.getRawPath();
            if (!"https".equals(uri.getScheme()) || uri.getUserInfo() != null || uri.getPort() != -1
                    || uri.getRawFragment() != null) return null;
            if (!"/youtubei/v1/player".equals(path) && !WATCH_PATH.equals(path)) return null;
            if ("music.youtube.com".equals(host)) return "https://music.youtube.com" + path + INNERTUBE_KEY_QUERY;
            if ("youtubei.googleapis.com".equals(host)) return "https://youtubei.googleapis.com" + path;
        } catch (IllegalArgumentException ignored) {
            // Ignore unrecognized native request URLs.
        }
        return null;
    }

    private static boolean isWatchEndpoint(String url) {
        return url.endsWith(WATCH_PATH) || url.contains(WATCH_PATH + "?");
    }

    @Nullable
    static PlayerSession sessionFor(String endpoint, @Nullable Map<String, String> headers, long now) {
        if (headers == null) return null;
        String auth = header(headers, "Authorization");
        String clientName = header(headers, "X-YouTube-Client-Name");
        if (!auth.startsWith("Bearer ") || auth.length() <= 7
                || !clientName.isEmpty() && !"21".equals(clientName)) return null;
        return new PlayerSession(endpoint, auth, header(headers, "X-Goog-Visitor-Id"),
                header(headers, "X-Goog-PageId"), now);
    }

    private static String header(Map<String, String> headers, String name) {
        String value = headers.get(name);
        if (value == null) {
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                if (name.equalsIgnoreCase(entry.getKey())) {
                    value = entry.getValue();
                    break;
                }
            }
        }
        return value == null || value.length() > 4096 || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0
                ? "" : value;
    }

    private Playback requestPlayback(String videoId, String stage) throws IOException, JSONException {
        NativeRoute observed = nativeRoute;
        boolean fresh = observed != null && isRecent(observed.observedAt(), SystemClock.elapsedRealtime());
        String endpoint = fresh ? observed.endpoint() : GOOGLE_PLAYER;
        JSONObject player = new JSONObject().put("videoId", videoId);
        JSONObject payload = isWatchEndpoint(endpoint) ? new JSONObject().put("playerRequest", player) : player;
        JSONObject response = request(endpoint, Client.ANDROID_MUSIC, payload, stage,
                "SOURCE_PLAYER".equals(stage), fresh ? observed : null,
                fresh ? observed.observation() : observed == null ? "not_observed" : "expired");
        return parsePlayback(response, videoId, operation);
    }

    static Playback parsePlayback(JSONObject response, String videoId, long operation) throws RequestFailure {
        JSONObject status = response.optJSONObject("playabilityStatus");
        String value = status == null ? "" : status.optString("status", "");
        String code = switch (value) {
            case "OK", "ERROR", "UNPLAYABLE", "LOGIN_REQUIRED", "AGE_CHECK_REQUIRED",
                    "CONTENT_CHECK_REQUIRED", "LIVE_STREAM_OFFLINE" -> value;
            default -> "UNKNOWN";
        };
        String reason = playbackReason(status);
        EnableAudioVideoSwitchPatch.debug(operation, () -> "PLAYER id=" + videoId
                + " playabilityStatus=" + code + " reason=" + reason);
        switch (code) {
            case "OK" -> { }
            case "LOGIN_REQUIRED" -> throw new RequestFailure("client_challenge".equals(reason)
                    ? Status.CLIENT_ERROR : Status.AUTH_REQUIRED);
            case "AGE_CHECK_REQUIRED", "CONTENT_CHECK_REQUIRED", "LIVE_STREAM_OFFLINE", "UNPLAYABLE" -> {
                if ("client_unsupported".equals(reason) || "embedding_denied".equals(reason)
                        || "client_challenge".equals(reason)) {
                    throw new RequestFailure(Status.CLIENT_ERROR);
                }
                return new Playback(false, null);
            }
            case "ERROR" -> throw new RequestFailure("unavailable".equals(reason)
                    || "private".equals(reason) || "region_denied".equals(reason)
                    ? Status.UNPLAYABLE : Status.CLIENT_ERROR);
            default -> throw new RequestFailure(Status.SCHEMA_ERROR);
        }

        JSONObject details = response.optJSONObject("videoDetails");
        if (details == null || details.optString("videoId").isEmpty()) {
            throw new RequestFailure(Status.METADATA_MISSING);
        }
        if (!videoId.equals(details.optString("videoId"))) throw new RequestFailure(Status.SCHEMA_ERROR);
        if (!EnableAudioVideoSwitchPatch.isPlayableResponse(videoId, response)) return new Playback(false, null);
        JSONObject micro = child(child(response, "microformat"), "playerMicroformatRenderer");
        Recording recording = new Recording(videoId, details.optString("title"), List.of(), "", "",
                details.optString("author"), details.optString("channelId"), false,
                knownType(details.optString("musicVideoType")), playbackDuration(response, details.optLong("lengthSeconds", 0)),
                micro != null && "Music".equalsIgnoreCase(micro.optString("category")));
        return new Playback(true, recording);
    }

    // Categorize the reason without ever writing arbitrary server text or URLs to Logcat.
    private static String playbackReason(@Nullable JSONObject status) {
        if (status == null) return "missing";
        JSONObject screen = child(child(status, "errorScreen"), "playerErrorMessageRenderer");
        String reason = (status.optString("reason") + " " + text(child(screen, "reason"))
                + " " + text(child(screen, "subreason"))).toLowerCase(Locale.ROOT);
        if (reason.contains("not a bot") || reason.contains("page needs to be reloaded")
                || reason.contains("reload the page") || reason.contains("cần tải lại trang")
                || reason.contains("trang cần được tải lại")) return "client_challenge";
        if (reason.contains("latest version") || reason.contains("not available on this app")
                || reason.contains("not supported on this app") || reason.contains("watch on youtube")) {
            return "client_unsupported";
        }
        if (reason.contains("embedded") || reason.contains("embedding")) return "embedding_denied";
        if (reason.contains("country") || reason.contains("region")) return "region_denied";
        if (reason.contains("private")) return "private";
        if (reason.contains("sign in") || reason.contains("log in")) return "sign_in_required";
        if (reason.contains("age-restricted") || reason.contains("confirm your age")) return "age_restricted";
        if (reason.contains("video unavailable") || reason.contains("video is unavailable")
                || reason.contains("removed")) return "unavailable";
        return reason.trim().isEmpty() ? "missing" : "other";
    }

    private JSONObject request(String url, Client client, JSONObject payload, String stage, boolean discovery)
            throws IOException, JSONException {
        return request(url, client, payload, stage, discovery, null, "not_applicable");
    }

    private JSONObject request(String url, Client client, JSONObject payload, String stage, boolean discovery,
                               @Nullable NativeRoute route, String observation) throws IOException, JSONException {
        PlayerSession session = route == null ? null : route.session();
        if (requests >= MAX_REQUESTS || Thread.currentThread().isInterrupted()) {
            throw new RequestFailure(Status.BUDGET_EXHAUSTED);
        }
        long start = System.nanoTime();
        long phaseDeadline = switch (stage) {
            case "NEXT", "SOURCE_PLAYER" -> startedNanos + TimeUnit.MILLISECONDS.toNanos(SOURCE_TIMEOUT_MS);
            case "MORPHE" -> discoveryDeadline - TimeUnit.MILLISECONDS.toNanos(2 * RESERVED_DISCOVERY_MS);
            case "MUSIC" -> discoveryDeadline - TimeUnit.MILLISECONDS.toNanos(RESERVED_DISCOVERY_MS);
            default -> discovery ? discoveryDeadline : deadlineNanos;
        };
        if (start >= phaseDeadline) throw new RequestFailure(Status.BUDGET_EXHAUSTED);
        long requestLimit = "CACHE_PLAYER".equals(stage) ? 650 : REQUEST_TIMEOUT_MS;
        long requestDeadline = Math.min(phaseDeadline, start + TimeUnit.MILLISECONDS.toNanos(requestLimit));
        int timeout = remainingMillis(requestDeadline, phaseDeadline);
        requests++;
        if (!discovery) verificationRequests++;
        boolean player = stage.endsWith("PLAYER");
        String appVersion = player ? Utils.getAppVersionName() : APP_VERSION;
        String version = switch (client) {
            case ANDROID_MUSIC -> appVersion != null && appVersion.matches("[0-9]+(?:\\.[0-9]+){1,3}") ? appVersion : APP_VERSION;
            case WEB_REMIX -> webVersion("1");
            case WEB -> webVersion("2");
        };
        JSONObject context = new JSONObject()
                .put("clientName", client.name())
                .put("clientVersion", version)
                .put("hl", locale.getLanguage().isEmpty() ? "en" : locale.getLanguage())
                .put("gl", locale.getCountry().isEmpty() ? "US" : locale.getCountry());
        if (client == Client.ANDROID_MUSIC) context.put("androidSdkVersion", player ? Build.VERSION.SDK_INT : 34);
        if (player) {
            context.put("osName", "Android").put("osVersion", Build.VERSION.RELEASE)
                    .put("deviceMake", Build.MANUFACTURER).put("deviceModel", Build.MODEL);
        }
        if (session != null && !session.visitor().isEmpty()) context.put("visitorData", session.visitor());
        byte[] body = payload.put("context", new JSONObject().put("client", context))
                .toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection connection = null;
        int http = 0;
        String error = "";
        String contentType = "unknown";
        int[] bytesRead = {0};
        ProjectionStats projection = new ProjectionStats();
        boolean watch = player && isWatchEndpoint(url);
        String sessionSource = "none";
        String sharedSession = "not_used";
        try {
            connection = Requester.openConnection(url);
            connection.setConnectTimeout(Math.min(CONNECT_TIMEOUT_MS, timeout));
            connection.setReadTimeout(Math.min(READ_TIMEOUT_MS, timeout));
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(body.length);
            String agent = player ? "com.google.android.apps.youtube.music/" + version
                    + " (Linux; U; Android " + Build.VERSION.RELEASE + ")" : APP_AGENT;
            connection.setRequestProperty("User-Agent", client == Client.ANDROID_MUSIC ? agent : "Mozilla/5.0");
            if (session != null) {
                if (route != nativeRoute || !session.fresh(SystemClock.elapsedRealtime())) {
                    throw new RequestFailure(Status.CANCELLED);
                }
                connection.setRequestProperty("Authorization", session.authorization());
                if (!session.visitor().isEmpty()) connection.setRequestProperty("X-Goog-Visitor-Id", session.visitor());
                if (!session.page().isEmpty()) connection.setRequestProperty("X-Goog-PageId", session.page());
                sessionSource = "player_hook";
            } else if (player) {
                MusicPlayerHeaders applied = StreamingDataRequest.applyNativeMusicPlayerHeaders(connection);
                sharedSession = applied.name().toLowerCase(Locale.ROOT);
                if (applied == MusicPlayerHeaders.APPLIED) sessionSource = "spoof_snapshot";
            }
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            if (player) {
                connection.setUseCaches(false);
                connection.setRequestProperty("X-YouTube-Client-Name", "21");
                connection.setRequestProperty("X-YouTube-Client-Version", version);
            }
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body);
            }
            connection.setReadTimeout(Math.min(READ_TIMEOUT_MS, remainingMillis(requestDeadline, phaseDeadline)));
            http = connection.getResponseCode();
            contentType = safeContentType(connection.getContentType());
            if (http != HttpURLConnection.HTTP_OK) throw new RequestFailure(Status.HTTP_ERROR);
            HttpURLConnection activeConnection = connection;
            try (InputStream input = connection.getInputStream()) {
                return readResponse(input, stage, bytesRead,
                        () -> connectionReadDeadline(activeConnection, requestDeadline, phaseDeadline), projection, watch);
            }
        } catch (IOException ex) {
            error = ex instanceof RequestFailure failure ? failure.status.name() : ex.getClass().getSimpleName();
            throw ex;
        } finally {
            if (connection != null) connection.disconnect();
            int status = http;
            String failure = error;
            String mime = contentType;
            String authSource = sessionSource;
            String spoofSnapshotStatus = sharedSession;
            EnableAudioVideoSwitchPatch.debug(operation, () -> stage + " client=" + client + " version=" + version
                    + " http=" + status + " contentType=" + mime + " bytesRead=" + bytesRead[0]
                    + " error=" + (failure.isEmpty() ? "none" : failure)
                    + (player ? " endpoint=" + (watch ? "get_watch" : "player") + " nativeRoute=" + observation
                            + " nativeSession=" + !"none".equals(authSource) + " sessionSource=" + authSource
                            + " spoofSnapshot=" + spoofSnapshotStatus
                            : projection.description())
                    + " elapsedMs=" + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
                    + " requestsRemaining=" + (MAX_REQUESTS - requests)
                    + " timeRemainingMs=" + Math.max(0, TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime())));
        }
    }

    private void connectionReadDeadline(HttpURLConnection connection, long requestDeadline, long phaseDeadline)
            throws IOException {
        connection.setReadTimeout(Math.min(READ_TIMEOUT_MS, remainingMillis(requestDeadline, phaseDeadline)));
    }

    @FunctionalInterface
    interface ReadDeadline {
        void check() throws IOException;
    }

    static JSONObject readResponse(InputStream input, String stage, int[] bytesRead, ReadDeadline deadline)
            throws IOException {
        return readResponse(input, stage, bytesRead, deadline, new ProjectionStats(), false);
    }

    static JSONObject readResponse(InputStream input, String stage, int[] bytesRead, ReadDeadline deadline,
                                   ProjectionStats stats) throws IOException {
        return readResponse(input, stage, bytesRead, deadline, stats, false);
    }

    static JSONObject readWatchResponse(InputStream input, int[] bytesRead, ReadDeadline deadline) throws IOException {
        return readResponse(input, "PLAYER", bytesRead, deadline, new ProjectionStats(), true);
    }

    private static JSONObject readResponse(InputStream input, String stage, int[] bytesRead, ReadDeadline deadline,
                                           ProjectionStats stats, boolean watch) throws IOException {
        if (Source.MORPHE.name().equals(stage)) return new MorpheProjection(input, bytesRead, deadline, stats).read();
        boolean player = stage.endsWith("PLAYER");
        int limit = MAX_BODY_BYTES;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(8192);
        byte[] chunk = new byte[8192];
        while (true) {
            deadline.check();
            int count = input.read(chunk, 0, Math.min(chunk.length, limit + 1 - bytesRead[0]));
            if (count == -1) break;
            bytesRead[0] += count;
            if (bytesRead[0] > limit) throw new RequestFailure(Status.RESPONSE_TOO_LARGE);
            buffer.write(chunk, 0, count);
        }
        deadline.check();

        Object parsed;
        try {
            String body = buffer.toString(StandardCharsets.UTF_8.name());
            JSONTokener json = new JSONTokener(body);
            char first = json.nextClean();
            if (first != '{' && first != '[' && first != '"'
                    && !body.trim().matches("true|false|null|-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?")) {
                throw new RequestFailure(Status.INVALID_JSON);
            }
            json.back();
            parsed = json.nextValue();
            if (json.nextClean() != 0) throw new RequestFailure(Status.INVALID_JSON);
        } catch (JSONException ex) {
            throw new RequestFailure(Status.INVALID_JSON);
        }
        if (watch) parsed = watchPlayerResponse(parsed);
        if (!(parsed instanceof JSONObject response)) throw new RequestFailure(Status.SCHEMA_ERROR);
        if (player) {
            JSONObject playability = response.optJSONObject("playabilityStatus");
            if (playability == null || playability.optString("status").isEmpty()) {
                throw new RequestFailure(Status.SCHEMA_ERROR);
            }
        } else if (!(response.opt("contents") instanceof JSONObject)
                && !(response.opt("contents") instanceof JSONArray)) {
            throw new RequestFailure(Status.SCHEMA_ERROR);
        }
        deadline.check();
        return response;
    }

    @Nullable
    private static JSONObject watchPlayerResponse(Object parsed) throws RequestFailure {
        if (!(parsed instanceof JSONArray segments) || segments.length() > 8) {
            throw new RequestFailure(Status.SCHEMA_ERROR);
        }
        JSONObject response = null;
        for (int i = 0; i < segments.length(); i++) {
            JSONObject segment = segments.optJSONObject(i);
            JSONObject player = child(segment, "playerResponse");
            if (player == null) continue;
            if (response != null) throw new RequestFailure(Status.SCHEMA_ERROR);
            response = player;
        }
        return response;
    }

    static final class ProjectionStats {
        int oversizedTokens;
        int skippedDepth;
        int skippedNodes;
        int skippedCharacters;
        boolean wireLimit;

        String description() {
            return " limits={wire:" + wireLimit + ",token:" + oversizedTokens + ",depth:" + skippedDepth
                    + ",nodes:" + skippedNodes + ",retainedChars:" + skippedCharacters + "}";
        }
    }

    /** Project only music rows and the fields consumed by the existing search decoder. */
    private static final class MorpheProjection {
        private final JsonReader json;
        private final ReadDeadline deadline;
        private final ProjectionStats stats;
        private final JSONArray rows = new JSONArray();
        private int listCount;
        private int cardCount;
        private int retainedNodes;
        private int retainedChars;

        MorpheProjection(InputStream input, int[] bytesRead, ReadDeadline deadline, ProjectionStats stats) {
            InputStream bounded = new FilterInputStream(input) {
                @Override
                public int read(byte[] buffer, int offset, int length) throws IOException {
                    deadline.check();
                    int count = in.read(buffer, offset, Math.min(length, MAX_MORPHE_SCAN_BYTES + 1 - bytesRead[0]));
                    if (count > 0 && (bytesRead[0] += count) > MAX_MORPHE_SCAN_BYTES) {
                        stats.wireLimit = true;
                        throw new RequestFailure(Status.RESPONSE_TOO_LARGE);
                    }
                    return count;
                }
            };
            Reader characters = new ProjectionReader(new InputStreamReader(bounded, StandardCharsets.UTF_8.newDecoder()), stats);
            this.json = new JsonReader(characters);
            this.json.setStrictness(Strictness.STRICT);
            this.json.setNestingLimit(MAX_MORPHE_JSON_DEPTH);
            this.deadline = deadline;
            this.stats = stats;
        }

        JSONObject read() throws IOException {
            try {
                if (json.peek() != JsonToken.BEGIN_OBJECT) throw new RequestFailure(Status.SCHEMA_ERROR);
                json.beginObject();
                boolean contents = false;
                while (json.hasNext()) {
                    String name = json.nextName();
                    if ("contents".equals(name) && (json.peek() == JsonToken.BEGIN_OBJECT
                            || json.peek() == JsonToken.BEGIN_ARRAY)) {
                        contents = true;
                        scan(1);
                    } else {
                        json.skipValue();
                    }
                }
                json.endObject();
                if (json.peek() != JsonToken.END_DOCUMENT) throw new RequestFailure(Status.INVALID_JSON);
                if (!contents) throw new RequestFailure(Status.SCHEMA_ERROR);
                deadline.check();
                return new JSONObject().put("contents", rows);
            } catch (MalformedJsonException ex) {
                if (ex.getMessage() != null && ex.getMessage().startsWith("Nesting limit")) {
                    stats.skippedDepth++;
                    throw new RequestFailure(Status.RESPONSE_TOO_LARGE);
                }
                throw new RequestFailure(Status.INVALID_JSON);
            } catch (EOFException | CharacterCodingException | JSONException ex) {
                throw new RequestFailure(Status.INVALID_JSON);
            }
        }

        private void scan(int depth) throws IOException, JSONException {
            if (depth > MAX_MORPHE_DEPTH) {
                stats.skippedDepth++;
                json.skipValue();
                return;
            }
            if (listCount >= MAX_MUSIC_RESULTS && cardCount >= 2) {
                json.skipValue();
                return;
            }
            switch (json.peek()) {
                case BEGIN_OBJECT -> {
                    json.beginObject();
                    while (json.hasNext()) {
                        String field = json.nextName();
                        boolean list = ("musicResponsiveListItemRenderer".equals(field) || MUSIC_LIST_MODEL.equals(field))
                                && listCount < MAX_MUSIC_RESULTS;
                        boolean card = "musicCardShelfRenderer".equals(field) && cardCount < 2;
                        if ((list || card) && json.peek() == JsonToken.BEGIN_OBJECT) {
                            int nodes = retainedNodes;
                            int characters = retainedChars;
                            JSONObject row = (JSONObject) project(depth + 1,
                                    Math.min(MAX_PROJECTED_NODES, nodes + MAX_PROJECTED_NODES / 4),
                                    Math.min(MAX_RETAINED_CHARS, characters + MAX_RETAINED_CHARS / 4));
                            if (row != null && hasCandidateId(row, field, card)) {
                                rows.put(new JSONObject().put(field, row));
                                if (list) listCount++;
                                else cardCount++;
                            } else {
                                retainedNodes = nodes;
                                retainedChars = characters;
                            }
                        } else if (field.isEmpty()) {
                            // Overlong field names cannot be known result containers.
                            json.skipValue();
                        } else {
                            scan(depth + 1);
                        }
                    }
                    json.endObject();
                }
                case BEGIN_ARRAY -> {
                    json.beginArray();
                    while (json.hasNext()) scan(depth + 1);
                    json.endArray();
                }
                default -> json.skipValue();
            }
        }

        private static boolean hasCandidateId(JSONObject row, String renderer, boolean card) {
            if (MUSIC_LIST_MODEL.equals(renderer)) return musicModelRow(row) != null;
            if (!card) return VideoInformation.isVideoId(musicSearchRow(row).id());
            JSONObject endpoint = child(child(row, "onTap"), "watchEndpoint");
            if (endpoint == null) endpoint = overlayEndpoint(row.optJSONObject("thumbnailOverlay"));
            return endpoint != null && VideoInformation.isVideoId(endpoint.optString("videoId"));
        }

        @Nullable
        private Object project(int depth, int nodeLimit, int charLimit) throws IOException, JSONException {
            if (depth > MAX_MORPHE_DEPTH || retainedNodes >= nodeLimit) {
                if (depth > MAX_MORPHE_DEPTH) stats.skippedDepth++;
                else stats.skippedNodes++;
                json.skipValue();
                return null;
            }
            retainedNodes++;
            return switch (json.peek()) {
                case BEGIN_OBJECT -> {
                    JSONObject object = new JSONObject();
                    json.beginObject();
                    while (json.hasNext()) {
                        String field = json.nextName();
                        if (MORPHE_FIELDS.contains(field)) {
                            Object value = project(depth + 1, nodeLimit, charLimit);
                            if (value != null) object.put(field, value);
                        } else json.skipValue();
                    }
                    json.endObject();
                    yield object;
                }
                case BEGIN_ARRAY -> {
                    JSONArray array = new JSONArray();
                    json.beginArray();
                    while (json.hasNext()) {
                        if (array.length() < 25 && retainedNodes < nodeLimit) {
                            Object value = project(depth + 1, nodeLimit, charLimit);
                            array.put(value == null ? JSONObject.NULL : value);
                        } else {
                            if (retainedNodes >= nodeLimit) stats.skippedNodes++;
                            json.skipValue();
                        }
                    }
                    json.endArray();
                    yield array;
                }
                case STRING -> {
                    String value = json.nextString();
                    if (value.length() > charLimit - retainedChars) {
                        stats.skippedCharacters++;
                        yield null;
                    }
                    retainedChars += value.length();
                    yield value.isEmpty() ? null : value;
                }
                default -> {
                    json.skipValue();
                    yield null;
                }
            };
        }
    }

    /**
     * Bounds every quoted token before Gson can allocate it. An oversized token is consumed once
     * and replaced with an empty JSON string, including when it is an object key. The discarded
     * text still has its quotes, escapes and control characters validated.
     */
    private static final class ProjectionReader extends Reader {
        private final Reader input;
        private final ProjectionStats stats;
        private final char[] source = new char[4096];
        private final char[] token = new char[MAX_TOKEN_CHARS * 6 + 2];
        private int sourceIndex, sourceLength, tokenIndex, tokenLength;

        ProjectionReader(Reader input, ProjectionStats stats) {
            this.input = input;
            this.stats = stats;
        }

        private int next() throws IOException {
            if (sourceIndex == sourceLength) {
                sourceLength = input.read(source);
                sourceIndex = 0;
            }
            return sourceLength < 0 ? -1 : source[sourceIndex++];
        }

        @Override
        public int read(char[] buffer, int offset, int length) throws IOException {
            int written = 0;
            while (written < length) {
                if (tokenIndex < tokenLength) {
                    int copy = Math.min(tokenLength - tokenIndex, length - written);
                    System.arraycopy(token, tokenIndex, buffer, offset + written, copy);
                    tokenIndex += copy;
                    written += copy;
                    continue;
                }
                int ch = next();
                if (ch < 0) break;
                if (ch == '"') readToken();
                else buffer[offset + written++] = (char) ch;
            }
            return written == 0 && length != 0 ? -1 : written;
        }

        private void readToken() throws IOException {
            tokenIndex = 0;
            tokenLength = 1;
            token[0] = '"';
            int characters = 0;
            for (int ch; (ch = next()) != '"';) {
                if (ch < 0x20) throw new MalformedJsonException("Malformed string");
                boolean keep = ++characters <= MAX_TOKEN_CHARS;
                if (keep) token[tokenLength++] = (char) ch;
                if (ch != '\\') continue;
                int escape = next();
                if (escape < 0 || "\"\\/bfnrtu".indexOf(escape) < 0) throw new MalformedJsonException("Malformed escape");
                if (keep) token[tokenLength++] = (char) escape;
                if (escape != 'u') continue;
                for (int i = 0; i < 4; i++) {
                    int digit = next();
                    if (digit < 0 || "0123456789abcdefABCDEF".indexOf(digit) < 0) {
                        throw new MalformedJsonException("Malformed Unicode escape");
                    }
                    if (keep) token[tokenLength++] = (char) digit;
                }
            }
            if (characters > MAX_TOKEN_CHARS) {
                stats.oversizedTokens++;
                tokenLength = 1;
            }
            token[tokenLength++] = '"';
        }

        @Override
        public void close() throws IOException {
            input.close();
        }
    }

    static String safeContentType(@Nullable String header) {
        if (header == null) return "unknown";
        int separator = header.indexOf(';');
        String mime = (separator < 0 ? header : header.substring(0, separator)).trim().toLowerCase(Locale.ROOT);
        return mime.matches("[a-z0-9!#$&^_.+-]{1,50}/[a-z0-9!#$&^_.+-]{1,75}") ? mime : "unknown";
    }

    private String webVersion(String major) {
        String usableDate = date.compareTo("20260914") < 0 ? "20260914" : date;
        return major + "." + usableDate + ".01.00";
    }

    private int remainingMillis(long requestDeadline, long phaseDeadline) throws IOException {
        long now = System.nanoTime();
        if (!current.ok()) throw new RequestFailure(Status.CANCELLED);
        if (now >= phaseDeadline) throw new RequestFailure(Status.BUDGET_EXHAUSTED);
        if (now >= requestDeadline) throw new SocketTimeoutException("Audio/video request timed out");
        return (int) Math.max(1, TimeUnit.NANOSECONDS.toMillis(requestDeadline - now));
    }

    private static Recording panelVideo(JSONObject row) {
        JSONObject endpoint = child(child(row, "navigationEndpoint"), "watchEndpoint");
        return withByline(row.optString("videoId"), text(row.optJSONObject("title")),
                row.optJSONObject("longBylineText"), text(row.optJSONObject("lengthText")), endpoint);
    }

    /** The current Android Music search may return a list item model instead of the legacy renderer. */
    @Nullable
    private static Recording musicModelRow(JSONObject wrapper) {
        JSONObject data = wrapper.optJSONObject("musicListItemData");
        JSONObject endpoint = child(child(child(data, "onTap"), "innertubeCommand"), "watchEndpoint");
        if (data == null || endpoint == null) return null;
        String id = endpoint.optString("videoId");
        if (!VideoInformation.isVideoId(id)) return null;
        String subtitle = data.optString("subtitle");
        String[] segments = subtitle.split("\\s*•\\s*", 4);
        long duration = segments.length > 2 ? parseDuration(segments[segments.length - 1]) : 0;
        String publisher = segments.length > 1 ? segments[1] : "";
        // This subtitle supplies only a display name. PLAYER still has to establish the artist link.
        return new Recording(id, data.optString("title"), List.of(), "", "", publisher, "", false,
                knownType(EnableAudioVideoSwitchPatch.musicVideoType(endpoint)), duration, false);
    }

    private static Recording musicSearchRow(JSONObject row) {
        JSONArray columns = row.optJSONArray("flexColumns");
        JSONObject title = column(columns, 0, "musicResponsiveListItemFlexColumnRenderer");
        JSONObject byline = column(columns, 1, "musicResponsiveListItemFlexColumnRenderer");
        JSONArray titleRuns = title == null ? null : title.optJSONArray("runs");
        JSONObject endpoint = titleRuns == null ? null
                : child(child(titleRuns.optJSONObject(0), "navigationEndpoint"), "watchEndpoint");
        if (endpoint == null) endpoint = child(child(row, "navigationEndpoint"), "watchEndpoint");
        if (endpoint == null) endpoint = overlayEndpoint(row.optJSONObject("overlay"));
        JSONObject item = row.optJSONObject("playlistItemData");
        String id = endpoint == null ? (item == null ? "" : item.optString("videoId"))
                : endpoint.optString("videoId");
        String length = text(column(row.optJSONArray("fixedColumns"), 0, "musicResponsiveListItemFixedColumnRenderer"));
        return withByline(id, text(title), byline, length, endpoint);
    }

    @Nullable
    private static JSONObject overlayEndpoint(@Nullable JSONObject root) {
        JSONObject overlay = child(root, "musicItemThumbnailOverlayRenderer");
        JSONObject button = child(child(overlay, "content"), "musicPlayButtonRenderer");
        return child(child(button, "playNavigationEndpoint"), "watchEndpoint");
    }

    private static Recording withByline(String id, String title, @Nullable JSONObject byline, String length,
                                        @Nullable JSONObject endpoint) {
        JSONArray runs = byline == null ? null : byline.optJSONArray("runs");
        List<Artist> artists = new ArrayList<>();
        String album = "";
        String albumId = "";
        String channel = "";
        String channelId = "";
        long duration = parseDuration(length);
        for (int i = 0; runs != null && i < Math.min(runs.length(), 25); i++) {
            JSONObject run = runs.optJSONObject(i);
            if (run == null) continue;
            String value = run.optString("text");
            JSONObject browse = child(child(run, "navigationEndpoint"), "browseEndpoint");
            JSONObject config = child(child(browse, "browseEndpointContextSupportedConfigs"), "browseEndpointContextMusicConfig");
            String pageType = config == null ? "" : config.optString("pageType");
            String browseId = browse == null ? "" : browse.optString("browseId");
            if ("MUSIC_PAGE_TYPE_ARTIST".equals(pageType)) {
                artists.add(new Artist(value, browseId));
            } else if (channelId.isEmpty() && ("MUSIC_PAGE_TYPE_USER_CHANNEL".equals(pageType)
                    || pageType.isEmpty() && browseId.startsWith("UC"))) {
                channel = value;
                channelId = browseId;
            } else if ("MUSIC_PAGE_TYPE_ALBUM".equals(pageType) || pageType.isEmpty() && browseId.startsWith("MPREb")) {
                album = value;
                albumId = browseId;
            } else if (duration == 0) {
                duration = parseDuration(value);
            }
        }
        String type = endpoint == null ? "" : knownType(EnableAudioVideoSwitchPatch.musicVideoType(endpoint));
        return new Recording(id, title, List.copyOf(artists), album, albumId, channel, channelId, false,
                type, duration, AudioVideoSearch.isMusicType(type));
    }

    private static Recording youtubeVideo(JSONObject row) {
        JSONObject owner = row.optJSONObject("ownerText");
        JSONArray runs = owner == null ? null : owner.optJSONArray("runs");
        JSONObject browse = runs == null ? null : child(child(runs.optJSONObject(0), "navigationEndpoint"), "browseEndpoint");
        boolean verified = false;
        JSONArray badges = row.optJSONArray("ownerBadges");
        for (int i = 0; badges != null && i < Math.min(badges.length(), 8); i++) {
            JSONObject badge = child(badges.optJSONObject(i), "metadataBadgeRenderer");
            if (badge != null) {
                String style = badge.optString("style");
                verified |= "BADGE_STYLE_TYPE_VERIFIED_ARTIST".equals(style);
            }
        }
        return new Recording(row.optString("videoId"), text(row.optJSONObject("title")), List.of(), "", "",
                text(owner), browse == null ? "" : browse.optString("browseId"), verified, "",
                parseDuration(text(row.optJSONObject("lengthText"))), false);
    }

    private static String knownType(String type) {
        return "MUSIC_VIDEO_TYPE_UNKNOWN".equals(type) ? "" : type;
    }

    @Nullable
    private static JSONObject column(@Nullable JSONArray columns, int index, String renderer) {
        return columns == null ? null : child(child(columns.optJSONObject(index), renderer), "text");
    }

    @Nullable
    private static JSONObject child(@Nullable JSONObject object, String name) {
        return object == null ? null : object.optJSONObject(name);
    }

    private static String text(@Nullable JSONObject object) {
        if (object == null) return "";
        String simple = object.optString("simpleText");
        if (!simple.isEmpty()) return simple;
        JSONArray runs = object.optJSONArray("runs");
        StringBuilder output = new StringBuilder();
        for (int i = 0; runs != null && i < Math.min(runs.length(), 25); i++) {
            JSONObject run = runs.optJSONObject(i);
            if (run != null) output.append(run.optString("text"));
        }
        return output.toString();
    }

    private static long parseDuration(String text) {
        String[] segments = text.trim().split(":", -1);
        if (segments.length < 2 || segments.length > 3) return 0;
        long total = 0;
        for (int i = 0; i < segments.length; i++) {
            if (!segments[i].matches("\\p{Nd}{1,3}")) return 0;
            int value = Integer.parseInt(segments[i]);
            if (i > 0 && value >= 60) return 0;
            total = total * 60 + value;
        }
        return toMilliseconds(total);
    }

    private static long toMilliseconds(long seconds) {
        return seconds > 0 && seconds < 86_400 ? seconds * 1_000 : 0;
    }

    private static long playbackDuration(JSONObject response, long seconds) {
        JSONObject streaming = response.optJSONObject("streamingData");
        JSONArray formats = streaming == null ? null : streaming.optJSONArray("adaptiveFormats");
        long basicDuration = toMilliseconds(seconds);
        for (int i = 0; formats != null && i < Math.min(formats.length(), 80); i++) {
            JSONObject format = formats.optJSONObject(i);
            if (format == null || !format.optString("mimeType").startsWith("audio/")) continue;
            long precise = format.optLong("approxDurationMs", 0);
            if (precise > 0 && precise < 86_400_000
                    && (basicDuration == 0 || Math.abs(basicDuration - precise) <= 1_000)) return precise;
        }
        return basicDuration;
    }

    private static void collect(@Nullable Object node, String key, List<JSONObject> output, int limit, int depth) {
        if (depth > MAX_DEPTH || output.size() >= limit) return;
        if (node instanceof JSONObject object) {
            JSONObject renderer = object.optJSONObject(key);
            if (renderer != null) {
                output.add(renderer);
                return;
            }
            for (Iterator<String> names = object.keys(); names.hasNext() && output.size() < limit; ) {
                collect(object.opt(names.next()), key, output, limit, depth + 1);
            }
        } else if (node instanceof JSONArray array) {
            for (int i = 0; i < array.length() && output.size() < limit; i++) {
                collect(array.opt(i), key, output, limit, depth + 1);
            }
        }
    }
}
