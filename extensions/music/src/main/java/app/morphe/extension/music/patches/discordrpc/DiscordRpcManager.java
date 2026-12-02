/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.discordrpc;

import android.media.MediaMetadata;
import android.media.session.PlaybackState;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.TrackMetadataCleanup;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Shows the playing track as the Discord presence.
 * <p>
 * Playback changes arrive on the main thread. The presence is sent from a single
 * executor thread, which also runs the gateway.
 */
final class DiscordRpcManager {

    static final class Track {
        final String title;
        final String artist;
        final String album;
        final String videoId;
        final long durationMs;

        Track(String title, String artist, String album, String videoId, long durationMs) {
            this.title = title;
            this.artist = artist;
            this.album = album;
            this.videoId = videoId;
            this.durationMs = durationMs;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Track track)) return false;
            return durationMs == track.durationMs
                    && title.equals(track.title)
                    && artist.equals(track.artist)
                    && album.equals(track.album)
                    && videoId.equals(track.videoId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(title, artist, album, videoId, durationMs);
        }
    }

    /**
     * What the presence shows. Written on the main thread, read on the executor.
     */
    private static final class State {
        @Nullable
        final Track track;
        final boolean playing;
        final long startTimeMs;

        State(@Nullable Track track, boolean playing, long startTimeMs) {
            this.track = track;
            this.playing = playing;
            this.startTimeMs = startTimeMs;
        }
    }

    /**
     * Discord allows 5 presence updates per 20 seconds.
     */
    private static final long MIN_UPDATE_INTERVAL_MS = 5_000;
    /**
     * A playback position that differs more than this from the expected one is a seek.
     */
    private static final long SEEK_TOLERANCE_MS = 2_000;
    private static final int MAX_CACHED_ARTWORK = 64;

    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();
    /**
     * Used when the Discord app is installed, since it needs no login.
     */
    private final DiscordAppClient appClient = new DiscordAppClient(executor, new DiscordAppClient.Listener() {
        @Override
        public void onReady() {
            onConnectionReady();
        }

        @Override
        public void onRefused() {
            // Shows the presence with the login instead, if there is one.
            requestUpdate();
        }
    });
    /**
     * Used with the Discord login, if the Discord app is not installed or refused.
     */
    private final DiscordGateway gateway = new DiscordGateway(executor, new DiscordGateway.Listener() {
        @Override
        public void onReady() {
            refreshedAfterRefusal = false;
            onConnectionReady();
        }

        @Override
        public void onAuthenticationFailed() {
            onGatewayAuthenticationFailed();
        }

        @Override
        public void onStatusChanged() {
            requestUpdate();
        }
    });

    // Main thread.
    @Nullable
    private MediaMetadata currentMetadata;
    @Nullable
    private Track track;
    private boolean playing;
    private long startTimeMs;
    /**
     * If the presence is shown or about to be. False after {@link #disconnect()}.
     */
    private boolean active;

    private volatile State state = new State(null, false, 0);

    // Executor.
    @Nullable
    private ScheduledFuture<?> pendingUpdate;
    private long lastUpdateAtMs;
    @Nullable
    private String lastPayload;
    /**
     * Artwork URLs of the tracks, for the Discord app.
     */
    private final Map<String, String> artworkUrls
            = Utils.createSizeRestrictedMap(MAX_CACHED_ARTWORK, true);
    /**
     * Artwork asset keys of the tracks, for the gateway.
     */
    private final Map<String, String> artworkAssets
            = Utils.createSizeRestrictedMap(MAX_CACHED_ARTWORK, true);
    @Nullable
    private String artworkLookupVideoId;
    @Nullable
    private String failedArtworkVideoId;
    /**
     * If the token was already refreshed after Discord refused it,
     * so a refused new token does not refresh again and again.
     */
    private boolean refreshedAfterRefusal;

    DiscordRpcManager() {
        VideoInformation.addVideoIdListener(videoId -> Utils.runOnMainThread(() -> {
            MediaMetadata metadata = currentMetadata;
            if (active && metadata != null) {
                onSetMetadata(metadata);
            }
        }));
    }

    void onSetMetadata(MediaMetadata metadata) {
        Utils.verifyOnMainThread();
        currentMetadata = metadata;

        String title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE);
        String artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST);
        // The app also sets metadata without an artist while a track plays. That is not a new track.
        if (title == null || artist == null) return;
        String album = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM);
        if (album == null) album = "";

        if (Settings.DISCORD_RPC_METADATA_CLEANUP.get()) {
            title = TrackMetadataCleanup.normalizeWhitespace(TrackMetadataCleanup.removeTitleClutter(title));
            artist = TrackMetadataCleanup.normalizeWhitespace(TrackMetadataCleanup.removeArtistClutter(artist));
            album = TrackMetadataCleanup.normalizeWhitespace(TrackMetadataCleanup.removeAlbumClutter(album));
        }
        if (title.isBlank() || artist.isBlank()) return;

        // The metadata has no media id. The video id listener reads the metadata again
        // if the video id of the track arrives after it.
        final String videoId = VideoInformation.getVideoId();
        if (videoId.isEmpty()) return;

        long durationMs = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION);
        if (durationMs <= 0) {
            durationMs = VideoInformation.getVideoLength();
        }

        Track newTrack = new Track(title, artist, album, videoId, durationMs);
        if (!newTrack.equals(track)) {
            track = newTrack;
            publish();
        }
    }

    void onSetPlaybackState(PlaybackState playbackState) {
        Utils.verifyOnMainThread();
        final int stateCode = playbackState.getState();
        // Buffering happens both while playing and while paused, so it keeps the last state.
        final boolean nowPlaying = stateCode == PlaybackState.STATE_BUFFERING
                ? playing
                : stateCode == PlaybackState.STATE_PLAYING;

        long positionMs = playbackState.getPosition();
        final long positionUpdatedAt = playbackState.getLastPositionUpdateTime();
        if (stateCode == PlaybackState.STATE_PLAYING && positionUpdatedAt > 0) {
            positionMs += (long) ((SystemClock.elapsedRealtime() - positionUpdatedAt)
                    * playbackState.getPlaybackSpeed());
        }
        final long newStartTimeMs = System.currentTimeMillis() - Math.max(0, positionMs);

        if (nowPlaying != playing || (nowPlaying
                && Math.abs(newStartTimeMs - startTimeMs) > SEEK_TOLERANCE_MS)) {
            playing = nowPlaying;
            startTimeMs = newStartTimeMs;
            publish();
        }
    }

    /**
     * Shows the current state again, such as after logging in.
     */
    void refresh() {
        Utils.verifyOnMainThread();
        publish();
    }

    /**
     * Removes the presence and closes the connection.
     * Any later playback change connects again.
     */
    void disconnect() {
        Utils.verifyOnMainThread();
        if (!active) return;
        active = false;
        executor.execute(() -> {
            cancelPendingUpdate();
            lastPayload = null;
            appClient.disconnect();
            gateway.disconnect();
        });
    }

    private void publish() {
        active = true;
        state = new State(track, playing, startTimeMs);
        executor.execute(this::requestUpdate);
    }

    // region Executor

    private void onConnectionReady() {
        // A new connection starts without a presence and with its own rate limit.
        cancelPendingUpdate();
        lastPayload = null;
        lastUpdateAtMs = 0;
        requestUpdate();
    }

    private void onGatewayAuthenticationFailed() {
        if (refreshedAfterRefusal) {
            Logger.printInfo(() -> "Discord refused the refreshed access token");
            return;
        }
        refreshedAfterRefusal = true;
        DiscordAuth.invalidateAccessToken();
        requestUpdate();
    }

    /**
     * Updates the presence once the rate limit allows it. The update uses the state at that time.
     */
    private void requestUpdate() {
        if (pendingUpdate != null) return;
        final long delayMs = Math.max(0,
                lastUpdateAtMs + MIN_UPDATE_INTERVAL_MS - System.currentTimeMillis());
        pendingUpdate = executor.schedule(this::update, delayMs, TimeUnit.MILLISECONDS);
    }

    private void cancelPendingUpdate() {
        if (pendingUpdate != null) {
            pendingUpdate.cancel(false);
            pendingUpdate = null;
        }
    }

    private void update() {
        pendingUpdate = null;
        try {
            final boolean useApp = appClient.isUsable();
            @Nullable final String token;
            if (useApp) {
                token = null;
                // The gateway may still be connected from before the Discord app was usable.
                if (gateway.isConnected()) {
                    gateway.disconnect();
                }
                appClient.connect();
                // Once connected, the client calls onConnectionReady which updates again.
                if (!appClient.isReady()) return;
            } else {
                // Refreshing the token blocks the executor, which happens about once a week.
                token = DiscordAuth.getAccessToken();
                if (token == null) {
                    // Logged out, so the presence of the previous login is removed.
                    if (gateway.isConnected()) {
                        Logger.printDebug(() -> "Discord gateway closed after logging out");
                        gateway.disconnect();
                        lastPayload = null;
                    }
                    return;
                }
                gateway.connect(DiscordApi.authorization(token));
                // Once connected, the gateway calls onConnectionReady which updates again.
                if (!gateway.isReady()) return;
            }

            State current = state;
            Track currentTrack = current.track;
            JSONObject activity = null;
            if (currentTrack != null && (current.playing || !Settings.DISCORD_RPC_HIDE_WHEN_PAUSED.get())) {
                final String videoId = currentTrack.videoId;
                // The Discord app takes the artwork URL, the gateway an asset key of it.
                String image = (useApp ? artworkUrls : artworkAssets).get(videoId);
                if (image == null && !videoId.equals(failedArtworkVideoId)) {
                    // Updates again when the artwork is found.
                    lookUpArtwork(currentTrack, token);
                    return;
                }
                activity = DiscordPresence.listening(currentTrack, current.playing,
                        current.startTimeMs, image, useApp);
            }

            final String payload = useApp
                    ? String.valueOf(activity)
                    : DiscordPresence.gatewayPresenceUpdate(activity, gateway.getStatus());
            if (payload.equals(lastPayload)) return;
            if (useApp ? appClient.send(activity) : gateway.send(payload)) {
                lastPayload = payload;
                lastUpdateAtMs = System.currentTimeMillis();
                Logger.printDebug(() -> "Discord presence updated" + (useApp ? " with the Discord app" : ""));
            }
        } catch (JSONException ex) {
            Logger.printException(() -> "Could not create Discord presence", ex);
        }
    }

    /**
     * @param token Access token to also look up the asset key for the gateway,
     *              or null to only look up the URL for the Discord app.
     */
    private void lookUpArtwork(Track track, @Nullable String token) {
        // Only one lookup at a time. The update after it looks up the artwork of the newest track.
        if (artworkLookupVideoId != null) return;
        final String videoId = track.videoId;
        artworkLookupVideoId = videoId;

        Utils.runOnBackgroundThread(() -> {
            String url = null;
            String asset = null;
            try {
                // The media session has the artwork only as a bitmap.
                url = TrackArtwork.getThumbnailUrl(videoId);
                if (token != null) {
                    asset = DiscordApi.fetchExternalAsset(token, url);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "Could not look up the artwork", ex);
            }

            final String foundUrl = url;
            final String foundAsset = asset;
            executor.execute(() -> {
                artworkLookupVideoId = null;
                if (foundUrl != null) {
                    artworkUrls.put(videoId, foundUrl);
                }
                if (foundAsset != null) {
                    artworkAssets.put(videoId, foundAsset);
                }
                if (foundUrl == null || (token != null && foundAsset == null)) {
                    // Shown without an image, instead of looking it up again with every update.
                    failedArtworkVideoId = videoId;
                }
                requestUpdate();
            });
        });
    }

    // endregion
}
