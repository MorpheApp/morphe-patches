/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.discordrpc;

import android.net.Uri;

import androidx.annotation.Nullable;

import java.util.Objects;

/**
 * The song or video the presence shows.
 */
public final class Track {
    final String title;
    /**
     * Artist of the song, or channel of the video.
     */
    final String author;
    /**
     * Album of the song, or empty.
     */
    final String album;
    /**
     * Video id of the track, or empty if it has none, such as a local file.
     */
    final String videoId;
    /**
     * The local file that has the cover of the track, or null if it is not a local file or not found.
     */
    @Nullable
    final Uri localFile;
    final long durationMs;

    public Track(String title, String author, String album, String videoId, long durationMs) {
        this(title, author, album, videoId, null, durationMs);
    }

    /**
     * A track that is a local file.
     */
    public Track(String title, String author, String album, @Nullable Uri localFile, long durationMs) {
        this(title, author, album, "", localFile, durationMs);
    }

    private Track(String title, String author, String album, String videoId,
                  @Nullable Uri localFile, long durationMs) {
        this.title = title;
        this.author = author;
        this.album = album;
        this.videoId = videoId;
        this.localFile = localFile;
        this.durationMs = durationMs;
    }

    /**
     * @return Identifies the artwork: the video id, or the URI of the local file.
     *         Empty if the track has no artwork to look up.
     */
    String getArtworkId() {
        return localFile == null ? videoId : localFile.toString();
    }

    boolean hasSameTitle(Track other) {
        return title.equals(other.title) && author.equals(other.author);
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof Track track)) return false;
        return durationMs == track.durationMs
                && title.equals(track.title)
                && author.equals(track.author)
                && album.equals(track.album)
                && videoId.equals(track.videoId)
                && Objects.equals(localFile, track.localFile);
    }

    @Override
    public int hashCode() {
        return Objects.hash(title, author, album, videoId, localFile, durationMs);
    }
}
