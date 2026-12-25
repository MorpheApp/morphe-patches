/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2269
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.model;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Locale;
import java.util.Objects;

/**
 * Normalized track metadata used to look lyrics up.
 *
 * @param durationSeconds Track duration in seconds, or 0 if unknown.
 */
public record TrackInfo(String title, String artist, String album, int durationSeconds) {

    /** Whether both are known, which most providers need for a search. */
    public boolean hasTitleAndArtist() {
        return title != null && !title.isEmpty() && artist != null && !artist.isEmpty();
    }

    /** Cache key. Duration left out so correcting it alone still hits the cache. */
    public String cacheKey() {
        return artist.toLowerCase(Locale.ROOT) + " " + title.toLowerCase(Locale.ROOT);
    }

    /**
     * Identity is title and artist only: the app reports the other two late, so filling
     * them in must not read as a track change.
     */
    @Override
    public boolean equals(@Nullable Object other) {
        if (this == other) return true;
        if (!(other instanceof TrackInfo that)) return false;
        return title.equals(that.title) && artist.equals(that.artist);
    }

    @Override
    public int hashCode() {
        return Objects.hash(title, artist);
    }

    @NonNull
    @Override
    public String toString() {
        return artist + " - " + title + " (" + durationSeconds + "s)";
    }
}
