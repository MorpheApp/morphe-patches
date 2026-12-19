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
import app.morphe.extension.music.shared.LocalMedia;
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

        final boolean localFile = LocalMedia.isLocalFile(metadata);
        Track track = createTrack(metadata, localFile);
        if (track != null) {
            app.morphe.extension.shared.discordrpc.DiscordRpcPatch.onTrackChanged(track);
        } else if (localFile) {
            // A local file can have no title or artist tags.
            // Shows nothing instead of keeping the previous track.
            app.morphe.extension.shared.discordrpc.DiscordRpcPatch.clearPresence();
        }
    }

    /**
     * @return Null if the metadata has no title or artist, or the video id is not known yet.
     */
    @Nullable
    private static Track createTrack(MediaMetadata metadata, boolean localFile) {
        String title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE);
        String artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST);
        if (artist == null && localFile) {
            artist = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
        }
        // The app also sets metadata without an artist while a track plays. That is not a new track.
        if (title == null || artist == null) return null;
        String album = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM);
        if (album == null) album = "";

        if (Settings.DISCORD_RPC_METADATA_CLEANUP.get()) {
            title = TrackMetadataCleanup.normalizeWhitespace(TrackMetadataCleanup.removeTitleClutter(title));
            artist = TrackMetadataCleanup.normalizeWhitespace(TrackMetadataCleanup.removeArtistClutter(artist));
            album = TrackMetadataCleanup.normalizeWhitespace(TrackMetadataCleanup.removeAlbumClutter(album));
        }
        if (title.isBlank() || artist.isBlank()) return null;

        long durationMs = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION);
        if (localFile) {
            // The video id and length are still those of the previously streamed track.
            return new Track(title, artist, album, "", durationMs);
        }

        final String videoId = VideoInformation.getVideoId();
        if (videoId.isEmpty()) return null;
        if (durationMs <= 0) {
            durationMs = VideoInformation.getVideoLength();
        }
        return new Track(title, artist, album, videoId, durationMs);
    }
}
