/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.discordrpc;

import static app.morphe.extension.shared.patches.AppCheckPatch.IS_YOUTUBE_MUSIC;

import android.media.session.PlaybackState;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.discordrpc.DiscordRpcPatch.AnimatedArtworkSource;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;

/**
 * Shows the playing track or video as the Discord presence.
 * <p>
 * Playback changes arrive on the main thread. The presence is sent from a single
 * executor thread, which also runs the gateway.
 */
final class DiscordRpcManager {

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
    /**
     * Longest time a new track waits for the other half of its metadata.
     */
    private static final long INCOMPLETE_TRACK_DELAY_MS = 2_000;
    /**
     * Time before the channel of a track is checked again, if the check failed.
     */
    private static final long EXCLUDED_RETRY_MS = 30_000;
    private static final int MAX_CACHED_ARTWORK = 64;
    /**
     * Longest time the previous track stays on the profile while the artwork is looked up.
     */
    private static final long MAX_ARTWORK_WAIT_MS = 3_000;
    /**
     * Creating the animated artwork takes a few seconds, so it is not done for skipped tracks.
     */
    private static final long ANIMATED_ARTWORK_DELAY_MS = 5_000;

    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();
    /**
     * Used when the Discord app is installed and there is no login, since it needs none.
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
     * Used with the Discord login, even if the Discord app is installed.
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
    private Track track;
    /**
     * New track that waits for the other half of its metadata, or null.
     */
    @Nullable
    private Track incompleteTrack;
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
    /**
     * Covers of local files for the gateway. These have no URL, so the image itself is uploaded.
     */
    private final Map<String, UploadedImage> localCovers
            = Utils.createSizeRestrictedMap(MAX_CACHED_ARTWORK, true);
    @Nullable
    private String artworkLookupId;
    /**
     * If the running lookup takes too long, and the track is shown without artwork meanwhile.
     */
    private boolean artworkLookupSlow;
    @Nullable
    private String failedArtworkId;
    /**
     * Animated artwork of the tracks for the gateway, shown instead of the still artwork.
     */
    private final Map<String, UploadedImage> animatedArtwork
            = Utils.createSizeRestrictedMap(MAX_CACHED_ARTWORK, true);
    /**
     * Animated previews of the videos for the gateway, shown if there is no animated artwork.
     */
    private final Map<String, UploadedImage> animatedPreviews
            = Utils.createSizeRestrictedMap(MAX_CACHED_ARTWORK, true);
    /**
     * Null if the track has no animated artwork, or it is not found yet.
     */
    @Nullable
    private AnimatedArtworkSource animatedArtworkSource;
    @Nullable
    private String animatedArtworkSourceVideoId;
    /**
     * Creates the animated artwork or preview. Kept after it is done,
     * so an image that failed is not created again with every update.
     */
    @Nullable
    private Future<?> animatedArtworkTask;
    @Nullable
    private String animatedArtworkTaskVideoId;
    /**
     * If the token was already refreshed after Discord refused it,
     * so a refused new token does not refresh again and again.
     */
    private boolean refreshedAfterRefusal;
    /**
     * Video id and excluded channels of the last check, or null if there is none.
     */
    @Nullable
    private String excludedCheck;
    /**
     * Result of the last check, or null while it runs.
     */
    @Nullable
    private Boolean excludedCheckResult;

    /**
     * The app sets the title and the video id of a new track one after the other. Until both have
     * changed, the track has the link, artwork and channel of another track and is not shown.
     */
    void onTrackChanged(Track newTrack) {
        Utils.verifyOnMainThread();
        if (newTrack.equals(incompleteTrack)) return;
        incompleteTrack = null;
        if (newTrack.equals(track)) return;

        if (track != null && track.videoId.equals(newTrack.videoId) != track.hasSameTitle(newTrack)) {
            incompleteTrack = newTrack;
            // Also shown if nothing else changes, such as for the next local file, which has no video id.
            Utils.runOnMainThreadDelayed(() -> {
                if (newTrack == incompleteTrack) {
                    setTrack(newTrack);
                }
            }, INCOMPLETE_TRACK_DELAY_MS);
        } else {
            setTrack(newTrack);
        }
    }

    private void setTrack(Track newTrack) {
        incompleteTrack = null;
        track = newTrack;
        publish();
    }

    void setAnimatedArtwork(String videoId, @Nullable AnimatedArtworkSource source) {
        Utils.verifyOnMainThread();
        executor.execute(() -> {
            final boolean sourceChanged = (source == null) != (animatedArtworkSource == null);
            if (!sourceChanged && videoId.equals(animatedArtworkSourceVideoId)) return;

            animatedArtworkSource = source;
            animatedArtworkSourceVideoId = videoId;
            // The update starts it again with the new source, if the track is shown.
            cancelAnimatedArtworkTask();
            requestUpdate();
        });
    }

    void clearPresence() {
        Utils.verifyOnMainThread();
        incompleteTrack = null;
        if (track != null) {
            track = null;
            executor.execute(this::cancelAnimatedArtworkTask);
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
        incompleteTrack = null;
        if (!active) return;
        active = false;
        executor.execute(() -> {
            excludedCheck = null;
            cancelPendingUpdate();
            cancelAnimatedArtworkTask();
            lastPayload = null;
            appClient.disconnect();
            gateway.disconnect();
        });
    }

    private void publish() {
        active = true;
        // The new track is shown soon, and an update now would delay it because of the rate limit.
        if (incompleteTrack != null) return;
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

    private void cancelAnimatedArtworkTask() {
        if (animatedArtworkTask != null) {
            animatedArtworkTask.cancel(true);
            animatedArtworkTask = null;
        }
    }

    private void update() {
        pendingUpdate = null;
        try {
            // A login is used even with the Discord app installed, since the user chose to log in.
            final boolean useApp = !DiscordAuth.isLoggedIn() && appClient.isUsable();
            @Nullable String token;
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
                // The Discord app may still be connected from before logging in.
                if (appClient.isConnected()) {
                    appClient.disconnect();
                }
                // Refreshing the token blocks the executor, which happens about once a week.
                token = DiscordAuth.getAccessToken();
                if (token == null) {
                    // Logged out, so the presence of the previous login is removed.
                    if (gateway.isConnected()) {
                        Logger.printDebug(() -> "Discord gateway closed after logging out");
                        gateway.disconnect();
                        lastPayload = null;
                    }
                    // The authorization was removed, so the Discord app shows the presence instead.
                    // Not while still logged in, where only the token refresh failed.
                    if (!DiscordAuth.isLoggedIn() && appClient.isUsable()) {
                        requestUpdate();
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
            if (currentTrack != null && (current.playing
                    || SharedYouTubeSettings.DISCORD_RPC_FREEZE_WHEN_PAUSED.get()
                    || !SharedYouTubeSettings.DISCORD_RPC_HIDE_WHEN_PAUSED.get())) {
                Boolean excluded = isExcluded(currentTrack);
                // Updates again when the check is done.
                if (excluded == null) return;
                if (excluded) currentTrack = null;
            } else {
                currentTrack = null;
            }
            if (currentTrack != null) {
                String artworkId = currentTrack.getArtworkId();
                // Only a login can upload the animated artwork, and the cover of a local file.
                String image = token == null ? null : getAnimatedArtwork(currentTrack.videoId, token);
                if (image == null) {
                    // The Discord app takes the artwork URL, the gateway an asset key of it.
                    image = currentTrack.localFile != null
                            ? getUsableAsset(localCovers, artworkId)
                            : (useApp ? artworkUrls : artworkAssets).get(artworkId);
                }
                final boolean canLookUp = !artworkId.isEmpty()
                        && (token != null || currentTrack.localFile == null);
                if (image == null && canLookUp && !artworkId.equals(failedArtworkId)) {
                    // Updates again when the artwork is found.
                    lookUpArtwork(currentTrack, token);
                    if (!artworkLookupSlow) return;
                }
                activity = DiscordPresence.activity(currentTrack, current.playing,
                        current.startTimeMs, image, useApp);
            }

            String payload = useApp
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
     * @return If the artist or channel of the track is excluded, or null if it is not known yet
     *         and the presence updates again when it is.
     */
    @Nullable
    private Boolean isExcluded(Track track) {
        String excludedAuthors = SharedYouTubeSettings.DISCORD_RPC_EXCLUDED_AUTHORS.get();
        if (ExcludedAuthors.isNameExcluded(excludedAuthors, track.author, IS_YOUTUBE_MUSIC)) {
            return true;
        }
        Set<String> channels = ExcludedAuthors.parseChannels(excludedAuthors);
        // A local file has no channel.
        if (channels.isEmpty() || track.videoId.isEmpty()) return false;

        String check = track.videoId + channels;
        if (!check.equals(excludedCheck)) {
            excludedCheck = check;
            excludedCheckResult = null;
            Utils.runOnBackgroundThread(() -> {
                Boolean result = null;
                try {
                    result = ExcludedAuthors.isVideoExcluded(track.videoId, channels);
                } catch (IOException ex) {
                    Logger.printInfo(() -> "Could not check the channel of: " + track.videoId, ex);
                } catch (Exception ex) {
                    Logger.printException(() -> "Could not check the channel of: " + track.videoId, ex);
                }
                Boolean excluded = result;
                executor.execute(() -> onExcludedChecked(check, excluded));
            });
        }
        return excludedCheckResult;
    }

    /**
     * @param excluded Null if the check failed.
     */
    private void onExcludedChecked(String check, @Nullable Boolean excluded) {
        // The track changed, or the presence was disconnected.
        if (!check.equals(excludedCheck)) return;

        // Not shown if the check failed, since the channel can be an excluded one.
        excludedCheckResult = excluded == null || excluded;
        requestUpdate();

        if (excluded == null) {
            executor.schedule(() -> {
                if (check.equals(excludedCheck)) {
                    excludedCheck = null;
                    requestUpdate();
                }
            }, EXCLUDED_RETRY_MS, TimeUnit.MILLISECONDS);
        }
    }

    /**
     * @param token Access token to also look up the asset key for the gateway,
     *              or null to only look up the URL for the Discord app. Never null for a local file.
     */
    private void lookUpArtwork(Track track, @Nullable String token) {
        // Only one lookup at a time. The update after it looks up the artwork of the newest track.
        if (artworkLookupId != null) return;
        String artworkId = track.getArtworkId();
        artworkLookupId = artworkId;
        artworkLookupSlow = false;
        executor.schedule(() -> {
            if (artworkId.equals(artworkLookupId)) {
                artworkLookupSlow = true;
                requestUpdate();
            }
        }, MAX_ARTWORK_WAIT_MS, TimeUnit.MILLISECONDS);

        Utils.runOnBackgroundThread(() -> {
            String url = null;
            String asset = null;
            UploadedImage cover = null;
            try {
                if (track.localFile != null) {
                    byte[] image = TrackArtwork.readCover(track.localFile);
                    cover = image == null ? null : DiscordApi.uploadImage(token, image);
                } else {
                    // The media session has the artwork only as a bitmap.
                    url = TrackArtwork.getThumbnailUrl(track.videoId);
                    if (token != null) {
                        asset = DiscordApi.fetchExternalAsset(token, url);
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "Could not look up the artwork", ex);
            }

            String foundUrl = url;
            String foundAsset = asset;
            UploadedImage foundCover = cover;
            executor.execute(() -> {
                artworkLookupId = null;
                artworkLookupSlow = false;
                if (foundUrl != null) {
                    artworkUrls.put(artworkId, foundUrl);
                }
                if (foundAsset != null) {
                    artworkAssets.put(artworkId, foundAsset);
                }
                if (foundCover != null) {
                    localCovers.put(artworkId, foundCover);
                }
                final boolean found = track.localFile != null
                        ? foundCover != null
                        : foundUrl != null && (token == null || foundAsset != null);
                if (!found) {
                    // Shown without an image, instead of looking it up again with every update.
                    failedArtworkId = artworkId;
                }
                requestUpdate();
            });
        });
    }

    /**
     * @return Asset key of the animated artwork, or of the animated preview of the video if there is
     *         no artwork. Null if there is neither or it is not created yet, and the presence
     *         updates again when it is.
     */
    @Nullable
    private String getAnimatedArtwork(String videoId, String token) {
        // A track without a video id, such as a local file, has no animated artwork.
        if (videoId.isEmpty() || !SharedYouTubeSettings.DISCORD_RPC_ANIMATED_ARTWORK.get()) return null;

        String artwork = getUsableAsset(animatedArtwork, videoId);
        if (artwork != null) return artwork;

        String preview = getUsableAsset(animatedPreviews, videoId);
        AnimatedArtworkSource source = videoId.equals(animatedArtworkSourceVideoId)
                ? animatedArtworkSource
                : null;
        if (!videoId.equals(animatedArtworkTaskVideoId)) {
            cancelAnimatedArtworkTask();
        }
        if (animatedArtworkTask == null && (source != null || preview == null)) {
            animatedArtworkTaskVideoId = videoId;
            animatedArtworkTask = executor.schedule(() -> createAnimatedArtwork(videoId, source, token),
                    ANIMATED_ARTWORK_DELAY_MS, TimeUnit.MILLISECONDS);
        }
        return preview;
    }

    @Nullable
    private static String getUsableAsset(Map<String, UploadedImage> images, String videoId) {
        UploadedImage image = images.get(videoId);
        return image != null && image.isUsable(System.currentTimeMillis()) ? image.assetKey : null;
    }

    /**
     * @param source Animated artwork, or null to use the animated preview of the video.
     */
    private void createAnimatedArtwork(String videoId, @Nullable AnimatedArtworkSource source, String token) {
        Track current = state.track;
        if (current == null || !videoId.equals(current.videoId)) {
            // Skipped, and the update that shows the new track is still waiting for the rate limit.
            animatedArtworkTask = null;
            return;
        }

        animatedArtworkTask = Utils.submitOnBackgroundThread(() -> {
            try {
                byte[] content = source != null
                        ? source.createImage()
                        : TrackArtwork.fetchAnimatedPreview(videoId);
                UploadedImage image = content == null ? null : DiscordApi.uploadImage(token, content);
                if (image != null) {
                    executor.execute(() -> {
                        (source != null ? animatedArtwork : animatedPreviews).put(videoId, image);
                        requestUpdate();
                    });
                }
            } catch (IOException | JSONException ex) {
                // Also if it was interrupted because the track changed.
                Logger.printDebug(() -> "Did not create the animated artwork of: " + videoId, ex);
            } catch (Exception ex) {
                Logger.printException(() -> "Could not create the animated artwork", ex);
            }
            return null;
        });
    }

    // endregion
}
