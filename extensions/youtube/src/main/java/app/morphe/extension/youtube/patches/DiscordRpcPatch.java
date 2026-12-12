/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.media.MediaMetadata;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.discordrpc.Track;
import app.morphe.extension.youtube.patches.ghostplay.GhostPlayPatch;

/**
 * Shows the playing video with {@link app.morphe.extension.shared.discordrpc.DiscordRpcPatch}.
 */
@SuppressWarnings("unused")
public final class DiscordRpcPatch {

    // Main thread.
    @Nullable
    private static MediaMetadata currentMetadata;
    private static boolean videoIdObserverAdded;

    private DiscordRpcPatch() {
    }

    /**
     * Injection point.
     */
    public static void onSetMetadata(@Nullable MediaMetadata metadata) {
        try {
            if (metadata == null || !app.morphe.extension.shared.discordrpc.DiscordRpcPatch.isEnabled()) {
                return;
            }
            currentMetadata = metadata;
            if (!videoIdObserverAdded) {
                videoIdObserverAdded = true;
                // The metadata has no video id. The metadata is read again
                // if the video id of the video arrives after it.
                VideoInformation.onVideoIdChange.addObserver(videoId ->
                        Utils.runOnMainThread(DiscordRpcPatch::updateTrack));
            }
            updateTrack();
        } catch (Exception ex) {
            Logger.printException(() -> "onSetMetadata failure", ex);
        }
    }

    /**
     * Re-evaluates the presence after Ghost mode changed, to hide or resume it immediately.
     */
    public static void onGhostModeChanged() {
        Utils.runOnMainThreadNowOrLater(DiscordRpcPatch::updateTrack);
    }

    private static void updateTrack() {
        MediaMetadata metadata = currentMetadata;
        if (metadata == null || !app.morphe.extension.shared.discordrpc.DiscordRpcPatch.isEnabled()) {
            return;
        }

        if (GhostPlayPatch.isCurrentVideoGhost()) {
            app.morphe.extension.shared.discordrpc.DiscordRpcPatch.clearPresence();
            return;
        }

        String title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE);
        String channel = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST);
        if (title == null || channel == null || title.isBlank() || channel.isBlank()) return;

        final String videoId = VideoInformation.getVideoId();
        if (videoId.isEmpty()) return;

        long durationMs = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION);
        if (VideoInformation.isLiveStream()) {
            // Shows only the elapsed time, as a live stream has no end.
            durationMs = 0;
        } else if (durationMs <= 0) {
            durationMs = VideoInformation.getVideoLength();
        }

        app.morphe.extension.shared.discordrpc.DiscordRpcPatch.onTrackChanged(
                new Track(title.trim(), channel.trim(), "", videoId, durationMs));
    }
}
