/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.discordrpc;

import android.media.MediaMetadata;
import android.media.session.PlaybackState;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;

/**
 * Coordinates YouTube Music playback state with Discord Rich Presence,
 * modeled after Metrolist's DiscordRpcManager and DiscordPresenceSender.
 */
public final class DiscordRpcManager {
    private static final long MIN_UPDATE_INTERVAL_MS = 5000L;
    private static DiscordRpcManager instance;

    public static final class TokenValidation {
        public boolean valid;
        public String username;
        public String message;
    }

    public static synchronized DiscordRpcManager getInstance() {
        if (instance == null) {
            instance = new DiscordRpcManager();
        }
        return instance;
    }

    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();
    private final DiscordGateway gateway;

    private volatile MediaMetadata currentMetadata;
    private volatile String currentTitle;
    private volatile String currentArtist;
    private volatile String currentAlbum;
    private volatile String currentSongId;
    private volatile String currentArtworkUrl;
    private volatile long currentDurationMs;
    private volatile long currentPositionMs;
    private volatile boolean isPlaying;

    private final Map<String, String> squareThumbCache = new ConcurrentHashMap<>();

    private volatile long lastSentAtMs;
    private volatile ScheduledFuture<?> pendingSendFuture;

    private DiscordRpcManager() {
        this.gateway = new DiscordGateway(
                DiscordPresenceBuilder.DISCORD_APP_ID,
                new DiscordGateway.TokenProvider() {
                    @Override
                    public String getToken() {
                        return Settings.DISCORD_RPC_TOKEN.get().trim();
                    }

                    @Override
                    public boolean isConnectionAllowed() {
                        return isEnabledAndConfigured();
                    }
                },
                new DiscordGateway.Callback() {
                    @Override
                    public void onReady() {
                        Logger.printDebug(() -> "DiscordRpcManager: gateway ready, pushing presence");
                        schedulePresenceSync(true);
                    }

                    @Override
                    public void onFatalAuthError(int code) {
                        Logger.printDebug(() -> "DiscordRpcManager: fatal auth close code " + code);
                    }

                    @Override
                    public void onDisconnected() {
                        Logger.printDebug(() -> "DiscordRpcManager: gateway disconnected");
                    }
                }
        );

        VideoInformation.addVideoIdListener(videoId -> Utils.runOnMainThread(() -> {
            if (!Objects.equals(videoId, currentSongId) && !videoId.isEmpty()) {
                currentSongId = videoId;
                if (isEnabledAndConfigured()) {
                    schedulePresenceSync(false);
                }
            }
        }));
    }

    public static boolean isEnabledAndConfigured() {
        return Settings.DISCORD_RPC_ENABLED.get() && !Settings.DISCORD_RPC_TOKEN.get().isBlank();
    }

    public static TokenValidation validateToken(String rawToken) throws Exception {
        Utils.verifyOffMainThread();
        TokenValidation result = new TokenValidation();
        if (rawToken == null || rawToken.isBlank()) {
            result.valid = false;
            result.message = "Token is empty";
            return result;
        }
        String token = rawToken.trim();
        HttpURLConnection conn = Requester.openConnection("https://discord.com/api/v10/users/@me");
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(10000);
        conn.setRequestProperty("Authorization", token);
        conn.setRequestProperty("User-Agent", DiscordSuperProperties.USER_AGENT);

        int code = conn.getResponseCode();
        if (code == Requester.HTTP_STATUS_CODE_SUCCESS) {
            String body = Requester.parseString(conn);
            JSONObject json = new JSONObject(body);
            String username = json.optString("global_name", "");
            if (username.isBlank()) {
                username = json.optString("username", "Discord User");
            }
            result.valid = true;
            result.username = username;
            return result;
        }

        result.valid = false;
        result.message = "HTTP " + code;
        return result;
    }

    public void onSetMetadata(MediaMetadata metadata) {
        if (metadata == null) return;
        currentMetadata = metadata;

        String title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE);
        String artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST);
        String album = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM);
        String mediaId = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID);
        long durationMs = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION);

        if (Settings.DISCORD_RPC_METADATA_CLEANUP.get()) {
            title = cleanTitle(title);
            artist = cleanArtist(artist);
            album = cleanAlbum(album);
        }

        if (title == null || title.isBlank() || artist == null || artist.isBlank()) {
            return;
        }

        String videoId = VideoInformation.getVideoId();
        if (mediaId != null && !mediaId.isBlank()) {
            videoId = mediaId;
        }
        if (durationMs <= 0) {
            durationMs = VideoInformation.getVideoLength();
        }

        String artworkUrl = extractArtworkUrl(metadata);

        boolean changed = !Objects.equals(title, currentTitle)
                || !Objects.equals(artist, currentArtist)
                || !Objects.equals(album, currentAlbum)
                || !Objects.equals(videoId, currentSongId)
                || !Objects.equals(artworkUrl, currentArtworkUrl)
                || durationMs != currentDurationMs;

        currentTitle = title;
        currentArtist = artist;
        currentAlbum = album;
        currentSongId = videoId;
        currentArtworkUrl = artworkUrl;
        currentDurationMs = durationMs;

        if (changed && isEnabledAndConfigured()) {
            gateway.connect();
            schedulePresenceSync(false);
        }
    }

    public void onSetPlaybackState(PlaybackState state) {
        if (state == null) return;
        int pbState = state.getState();
        boolean playingNow = pbState == PlaybackState.STATE_PLAYING
                || pbState == PlaybackState.STATE_BUFFERING;
        long pos = Math.max(0L, state.getPosition());

        boolean stateChanged = playingNow != isPlaying || Math.abs(pos - currentPositionMs) > 3000L;
        isPlaying = playingNow;
        currentPositionMs = pos;

        if (!isEnabledAndConfigured()) {
            gateway.disconnect(DiscordPresenceBuilder.buildClearPresence());
            return;
        }

        if (stateChanged) {
            gateway.connect();
            schedulePresenceSync(false);
        }
    }

    public void onSettingsChanged() {
        if (!isEnabledAndConfigured()) {
            cancelPendingSend();
            executor.execute(() -> gateway.disconnect(DiscordPresenceBuilder.buildClearPresence()));
        } else {
            executor.execute(() -> {
                gateway.resetSession();
                gateway.disconnect(null);
                gateway.connect();
                schedulePresenceSync(true);
            });
        }
    }

    private synchronized void schedulePresenceSync(boolean immediate) {
        cancelPendingSend();
        long now = System.currentTimeMillis();
        long elapsed = now - lastSentAtMs;
        long delay = immediate || elapsed >= MIN_UPDATE_INTERVAL_MS
                ? 0L
                : (MIN_UPDATE_INTERVAL_MS - elapsed);

        pendingSendFuture = executor.schedule(this::sendPresenceNow, delay, TimeUnit.MILLISECONDS);
    }

    private void sendPresenceNow() {
        if (!isEnabledAndConfigured()) {
            gateway.disconnect(DiscordPresenceBuilder.buildClearPresence());
            return;
        }

        if (!gateway.isReady()) {
            gateway.connect();
            return;
        }

        if (!isPlaying && Settings.DISCORD_RPC_HIDE_WHEN_PAUSED.get()) {
            if (gateway.sendFrame(DiscordPresenceBuilder.buildClearPresence())) {
                lastSentAtMs = System.currentTimeMillis();
            }
            return;
        }

        String title = currentTitle;
        String artist = currentArtist;
        if (title == null || title.isBlank() || artist == null || artist.isBlank()) {
            return;
        }

        String songId = currentSongId;
        String largeImage = null;
        String thumbUrl = currentArtworkUrl;
        if (thumbUrl == null && songId != null && !songId.isBlank()) {
            thumbUrl = resolveSquareThumbUrl(songId);
        }
        if (thumbUrl != null && !thumbUrl.isBlank()) {
            largeImage = DiscordExternalAssets.peekCache(thumbUrl);
            if (largeImage == null) {
                largeImage = DiscordExternalAssets.resolve(
                        thumbUrl,
                        DiscordPresenceBuilder.DISCORD_APP_ID,
                        Settings.DISCORD_RPC_TOKEN.get().trim()
                );
            }
        }

        Long startMs = null;
        Long endMs = null;
        if (isPlaying && Settings.DISCORD_RPC_SHOW_TIMESTAMPS.get()) {
            long now = System.currentTimeMillis();
            long pos = Math.max(0L, currentPositionMs);
            startMs = now - pos;
            if (currentDurationMs > 0 && currentDurationMs >= pos) {
                endMs = startMs + currentDurationMs;
            }
        }

        String frame = DiscordPresenceBuilder.buildListeningPresence(
                title,
                artist,
                currentAlbum,
                songId,
                largeImage,
                startMs,
                endMs,
                Settings.DISCORD_RPC_DETAILS_TEMPLATE.get(),
                Settings.DISCORD_RPC_STATE_TEMPLATE.get(),
                Settings.DISCORD_RPC_SHOW_ALBUM.get(),
                Settings.DISCORD_RPC_SHOW_BUTTONS.get(),
                Settings.DISCORD_RPC_BUTTON_LABEL.get()
        );

        if (gateway.sendFrame(frame)) {
            lastSentAtMs = System.currentTimeMillis();
            Logger.printDebug(() -> "DiscordRpcManager: sent presence for " + title);
        }
    }

    private static String extractArtworkUrl(MediaMetadata metadata) {
        for (String key : new String[]{
                MediaMetadata.METADATA_KEY_ALBUM_ART_URI,
                MediaMetadata.METADATA_KEY_ART_URI,
                MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI
        }) {
            String uri = metadata.getString(key);
            if (uri != null && uri.startsWith("http")) {
                return uri;
            }
        }
        return null;
    }

    private String resolveSquareThumbUrl(String songId) {
        String cached = squareThumbCache.get(songId);
        if (cached != null) return cached;

        String resolved = null;
        try {
            HttpURLConnection conn = Requester.openConnection("https://music.youtube.com/youtubei/v1/player?prettyPrint=false");
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("User-Agent", "Mozilla/5.0");

            JSONObject client = new JSONObject();
            client.put("clientName", "WEB_REMIX");
            client.put("clientVersion", "1.20240101.01.00");
            JSONObject context = new JSONObject();
            context.put("client", client);
            JSONObject body = new JSONObject();
            body.put("videoId", songId);
            body.put("context", context);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }

            if (conn.getResponseCode() == Requester.HTTP_STATUS_CODE_SUCCESS) {
                JSONObject root = new JSONObject(Requester.parseString(conn));
                JSONObject videoDetails = root.optJSONObject("videoDetails");
                if (videoDetails != null) {
                    JSONObject thumbObj = videoDetails.optJSONObject("thumbnail");
                    JSONArray thumbs = thumbObj != null ? thumbObj.optJSONArray("thumbnails") : null;
                    if (thumbs != null && thumbs.length() > 0) {
                        int bestSquareWidth = -1;
                        String bestSquareUrl = null;
                        String lastUrl = null;
                        for (int i = 0; i < thumbs.length(); i++) {
                            JSONObject t = thumbs.optJSONObject(i);
                            if (t == null) continue;
                            String u = t.optString("url", "");
                            if (u.isBlank()) continue;
                            lastUrl = u;
                            int w = t.optInt("width", 0);
                            int h = t.optInt("height", 0);
                            if (w > 0 && w == h && w > bestSquareWidth) {
                                bestSquareWidth = w;
                                bestSquareUrl = u;
                            }
                        }
                        resolved = bestSquareUrl != null ? bestSquareUrl : lastUrl;
                    }
                }
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "resolveSquareThumbUrl failed for " + songId + ": " + ex.getMessage());
        }

        if (resolved == null || resolved.isBlank()) {
            resolved = "https://i.ytimg.com/vi/" + songId + "/maxresdefault.jpg";
        }
        squareThumbCache.put(songId, resolved);
        return resolved;
    }

    private void cancelPendingSend() {
        ScheduledFuture<?> f = pendingSendFuture;
        pendingSendFuture = null;
        if (f != null) f.cancel(false);
    }

    private static String cleanTitle(String title) {
        if (title == null) return null;
        String clean = title;
        clean = clean.replaceAll("(?i)\\s*[（(\\[](official\\s+)?(video|audio|music\\s+video|lyric\\s+video|visualizer)[）)\\]]", "");
        clean = clean.replaceAll("(?i)\\s*[（(\\[](\\d{4}\\s+)?remaster(ed)?(\\s+\\d{4})?[）)\\]]", "");
        clean = clean.replaceAll("(?i)\\s*[（(\\[]live(\\s+at\\s+.*|\\s+\\d{4})?[）)\\]]", "");
        clean = clean.replaceAll("(?i)\\s*[（(\\[](mono|stereo|hq|hd)[）)\\]]", "");
        return clean.replaceAll("\\s+", " ").trim();
    }

    private static String cleanArtist(String artist) {
        if (artist == null) return null;
        return artist.replaceAll("(?i)\\s*-\\s*topic$", "").replaceAll("\\s+", " ").trim();
    }

    private static String cleanAlbum(String album) {
        if (album == null) return null;
        return album.replaceAll("(?i)\\s*[（(\\[](\\d{4}\\s+)?remaster(ed)?(\\s+\\d{4})?[）)\\]]", "")
                .replaceAll("\\s+", " ").trim();
    }
}
