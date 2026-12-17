/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.discordrpc;

import android.media.MediaMetadata;

import androidx.annotation.Nullable;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.TrackMetadataCleanup;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.discordrpc.Track;

/**
 * Shows the playing song with {@link app.morphe.extension.shared.discordrpc.DiscordRpcPatch}.
 */
@SuppressWarnings("unused")
public final class DiscordRpcPatch {

    // Main thread.
    @Nullable
    private static MediaMetadata currentMetadata;
    private static boolean videoIdListenerAdded;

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
            if (!videoIdListenerAdded) {
                videoIdListenerAdded = true;
                // The metadata has no media id. The metadata is read again
                // if the video id of the track arrives after it.
                VideoInformation.addVideoIdListener(videoId ->
                        Utils.runOnMainThread(DiscordRpcPatch::updateTrack));
            }
            updateTrack();
        } catch (Exception ex) {
            Logger.printException(() -> "onSetMetadata failure", ex);
        }
    }

    private static void updateTrack() {
        MediaMetadata metadata = currentMetadata;
        if (metadata == null || !app.morphe.extension.shared.discordrpc.DiscordRpcPatch.isEnabled()) {
            return;
        }

        final String mediaUri = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_URI);
        final boolean isLocal = mediaUri != null
                && (mediaUri.startsWith("file:") || mediaUri.startsWith("content:"));

        String title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE);
        String artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST);
        if (artist == null) artist = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
        // The app also sets metadata without an artist while a track plays. That is not a new track.
        if (title == null || artist == null) {
            if (isLocal) clearPresence();
            return;
        }
        String album = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM);
        if (album == null) album = "";

        if (Settings.DISCORD_RPC_METADATA_CLEANUP.get()) {
            title = TrackMetadataCleanup.normalizeWhitespace(TrackMetadataCleanup.removeTitleClutter(title));
            artist = TrackMetadataCleanup.normalizeWhitespace(TrackMetadataCleanup.removeArtistClutter(artist));
            album = TrackMetadataCleanup.normalizeWhitespace(TrackMetadataCleanup.removeAlbumClutter(album));
        }
        if (title.isBlank() || artist.isBlank()) {
            if (isLocal) clearPresence();
            return;
        }

        // Local files have no video id, and the video id of the previous stream may still be set.
        final String videoId = isLocal ? "" : VideoInformation.getVideoId();
        if (!isLocal && videoId.isEmpty()) return;

        long durationMs = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION);
        if (durationMs <= 0 && !isLocal) {
            durationMs = VideoInformation.getVideoLength();
        }

        app.morphe.extension.shared.discordrpc.DiscordRpcPatch.onTrackChanged(
                new Track(title, artist, album, videoId, durationMs));
    }

    private static void clearPresence() {
        app.morphe.extension.shared.discordrpc.DiscordRpcPatch.clearPresence();
    }
}
