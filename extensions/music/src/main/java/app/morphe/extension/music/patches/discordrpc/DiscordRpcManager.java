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

import java.util.LinkedHashMap;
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
    private final DiscordGateway gateway = new DiscordGateway(executor, new DiscordGateway.Listener() {
        @Override
        public void onReady() {
            onGatewayReady();
        }

        @Override
        public void onAuthenticationFailed() {
            onGatewayAuthenticationFailed();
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
    private final Map<String, String> artworkAssets = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > MAX_CACHED_ARTWORK;
        }
    };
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
     * Shows the current state again, such as after the token changed.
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
            gateway.disconnect();
        });
    }

    private void publish() {
        active = true;
        state = new State(track, playing, startTimeMs);
        executor.execute(this::requestUpdate);
    }

    // region Executor

    private void onGatewayReady() {
        refreshedAfterRefusal = false;
        // A new session starts without a presence and with its own rate limit.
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
            // Refreshing the token blocks the executor, which happens about once a week.
            final String token = DiscordAuth.getAccessToken();
            if (token == null) return;
            gateway.connect(DiscordApi.authorization(token));
            // Once connected, the gateway calls onGatewayReady which updates again.
            if (!gateway.isReady()) return;

            State current = state;
            Track currentTrack = current.track;
            final String payload;
            if (currentTrack == null || (!current.playing && Settings.DISCORD_RPC_HIDE_WHEN_PAUSED.get())) {
                payload = DiscordPresence.clear();
            } else {
                String asset = artworkAssets.get(currentTrack.videoId);
                if (asset == null && !currentTrack.videoId.equals(failedArtworkVideoId)) {
                    // Updates again when the artwork is found.
                    lookUpArtwork(currentTrack, token);
                    return;
                }
                payload = DiscordPresence.listening(currentTrack, current.playing,
                        current.startTimeMs, asset);
            }

            if (payload.equals(lastPayload)) return;
            if (gateway.send(payload)) {
                lastPayload = payload;
                lastUpdateAtMs = System.currentTimeMillis();
                Logger.printDebug(() -> "Discord presence updated");
            }
        } catch (JSONException ex) {
            Logger.printException(() -> "Could not create Discord presence", ex);
        }
    }

    private void lookUpArtwork(Track track, String token) {
        // Only one lookup at a time. The update after it looks up the artwork of the newest track.
        if (artworkLookupVideoId != null) return;
        final String videoId = track.videoId;
        artworkLookupVideoId = videoId;

        Utils.runOnBackgroundThread(() -> {
            String asset = null;
            try {
                // The media session has the artwork only as a bitmap.
                asset = DiscordApi.fetchExternalAsset(token, TrackArtwork.getThumbnailUrl(videoId));
            } catch (Exception ex) {
                Logger.printException(() -> "Could not look up the artwork", ex);
            }

            final String result = asset;
            executor.execute(() -> {
                artworkLookupVideoId = null;
                if (result != null) {
                    artworkAssets.put(videoId, result);
                } else {
                    // Shown without an image, instead of looking it up again with every update.
                    failedArtworkVideoId = videoId;
                }
                requestUpdate();
            });
        });
    }

    // endregion
}
