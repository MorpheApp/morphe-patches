/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 * https://github.com/MorpheApp/morphe-patches/pull/7060
 * https://github.com/MorpheApp/morphe-patches/pull/7182
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.discordrpc;

import android.media.MediaMetadata;
import android.media.MediaMetadataRetriever;
import android.net.Uri;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.IOException;

import app.morphe.extension.music.patches.animatedartwork.AnimatedArtworkPatch;
import app.morphe.extension.music.patches.animatedartwork.AnimatedArtworkPatch.ArtworkFileListener;
import app.morphe.extension.music.patches.lyrics.requests.LocalLyricsFetcher;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.music.shared.metadata.MetadataRules;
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
    private static boolean listenersAdded;
    /**
     * The animated artwork patch only keeps a weak reference.
     */
    private static final ArtworkFileListener artworkFileListener = DiscordRpcPatch::updateAnimatedArtwork;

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
            if (!listenersAdded) {
                listenersAdded = true;
                AnimatedArtworkPatch.addArtworkFileListener(artworkFileListener);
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

        if (VideoInformation.isLocalFile()) {
            Utils.runOnBackgroundThread(() -> updateLocalTrack(metadata));
            return;
        }
        Track track = createTrack(metadata, false, null);
        if (track != null) {
            showTrack(track);
        }
    }

    private static void showTrack(Track track) {
        app.morphe.extension.shared.discordrpc.DiscordRpcPatch.onTrackChanged(track);
        // The artwork can be found before the video id of the track is known.
        updateAnimatedArtwork(AnimatedArtworkPatch.currentArtworkFile());
    }

    /**
     * Finds the file of a local track, since the metadata has no link to it.
     */
    private static void updateLocalTrack(MediaMetadata metadata) {
        try {
            Uri file = findLocalFile(metadata);
            Track track = createTrack(metadata, true, file);
            Utils.runOnMainThread(() -> {
                // The track can change while the file is looked up.
                if (metadata != currentMetadata || !VideoInformation.isLocalFile()) return;

                if (track != null) {
                    showTrack(track);
                } else {
                    // A local file can have no title or artist tags.
                    // Shows nothing instead of keeping the previous track.
                    app.morphe.extension.shared.discordrpc.DiscordRpcPatch.clearPresence();
                }
            });
        } catch (Exception ex) {
            Logger.printException(() -> "updateLocalTrack failure", ex);
        }
    }

    @Nullable
    private static Uri findLocalFile(MediaMetadata metadata) {
        String title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE);
        String artist = getArtist(metadata, true);
        final int durationSeconds = (int) (metadata.getLong(MediaMetadata.METADATA_KEY_DURATION) / 1000);
        return LocalLyricsFetcher.resolveMediaStoreUri(title, artist, durationSeconds, title, artist);
    }

    /**
     * @return The album tag of the file, or null if it has none.
     */
    @Nullable
    private static String readAlbum(Uri file) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(Utils.getContext(), file);
            return retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM);
        } catch (RuntimeException ex) {
            // The file can not be read, and is shown without the album.
            Logger.printInfo(() -> "Could not read the album of: " + file, ex);
            return null;
        } finally {
            try {
                retriever.release();
            } catch (IOException ex) {
                Logger.printInfo(() -> "Could not close: " + file, ex);
            }
        }
    }

    @Nullable
    private static String getArtist(MediaMetadata metadata, boolean localFile) {
        String artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST);
        return artist == null && localFile
                ? metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                : artist;
    }

    private static void updateAnimatedArtwork(@Nullable File artwork) {
        String videoId = VideoInformation.getVideoId();
        // A local file is shown with its cover.
        final boolean hasArtwork = artwork != null && !videoId.isEmpty() && !VideoInformation.isLocalFile();
        app.morphe.extension.shared.discordrpc.DiscordRpcPatch.setAnimatedArtwork(videoId,
                hasArtwork ? () -> AnimatedArtworkPatch.createAnimatedImage(artwork) : null);
    }

    /**
     * @param file The file of a local track, or null if it is not found.
     * @return Null if the metadata has no title or artist, or the video id is not known yet.
     */
    @Nullable
    private static Track createTrack(MediaMetadata metadata, boolean localFile, @Nullable Uri file) {
        String title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE);
        String artist = getArtist(metadata, localFile);
        // The app also sets metadata without an artist while a track plays. That is not a new track.
        if (title == null || artist == null) return null;
        // The metadata of a local file often has no album, or the name of its folder.
        String album = file != null
                ? readAlbum(file)
                : metadata.getString(MediaMetadata.METADATA_KEY_ALBUM);
        if (album == null) album = "";

        if (Settings.DISCORD_RPC_METADATA_CLEANUP.get()) {
            title = MetadataRules.collapseWhitespace(MetadataRules.removeTitleClutter(title));
            artist = MetadataRules.collapseWhitespace(MetadataRules.removeArtistClutter(artist));
            album = MetadataRules.collapseWhitespace(MetadataRules.removeAlbumClutter(album));
        }
        if (title.isBlank() || artist.isBlank()) return null;

        long durationMs = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION);
        if (localFile) {
            // The video length can still be of the previously streamed track.
            return new Track(title, artist, album, file, durationMs);
        }

        String videoId = VideoInformation.getVideoId();
        if (videoId.isEmpty()) return null;
        if (durationMs <= 0) {
            durationMs = VideoInformation.getVideoLength();
        }
        return new Track(title, artist, album, videoId, durationMs);
    }
}
