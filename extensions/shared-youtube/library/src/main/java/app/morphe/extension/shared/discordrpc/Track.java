/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.discordrpc;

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
    final long durationMs;

    public Track(String title, String author, String album, String videoId, long durationMs) {
        this.title = title;
        this.author = author;
        this.album = album;
        this.videoId = videoId;
        this.durationMs = durationMs;
    }

    @Override
    public boolean equals(Object other) {
        if (!(other instanceof Track track)) return false;
        return durationMs == track.durationMs
                && title.equals(track.title)
                && author.equals(track.author)
                && album.equals(track.album)
                && videoId.equals(track.videoId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(title, author, album, videoId, durationMs);
    }
}
