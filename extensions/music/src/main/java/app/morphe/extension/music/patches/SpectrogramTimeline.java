/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7062
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.music.patches.SpectrogramTrack.Column;

/**
 * Puts the audio of all tracks on one time axis, in seconds of heard audio. The axis stands still
 * while nothing plays, and goes on with the next track after a seek or at the end of a song.
 * Used only by the main thread.
 */
final class SpectrogramTimeline {
    /** Columns to collect before the old ones are removed, so it is not done for each new column. */
    private static final int MIN_COLUMNS_TO_REMOVE = 500;

    private final double historySeconds;

    /** Ordered by time. The last ones are of audio that is written, but not heard yet. */
    private final List<Column> columns = new ArrayList<>();
    @Nullable
    private SpectrogramTrack followed;
    /** Time of the axis at the start of the followed track. */
    private double trackStart;
    private double now;
    private int trackChanges;

    /**
     * @param historySeconds Seconds of heard audio to keep.
     */
    SpectrogramTimeline(double historySeconds) {
        this.historySeconds = historySeconds;
    }

    /**
     * @param tracks All tracks, from oldest to newest.
     */
    void update(List<SpectrogramTrack> tracks) {
        followNewestPlaying(tracks);
        if (followed == null) return;

        final double heard = followed.getHeardTime();
        // The position can go back a little when playback resumes. The picture waits for it.
        if (heard >= 0) now = Math.max(now, trackStart + heard);

        Column column;
        while ((column = followed.columns.poll()) != null) {
            columns.add(column.withTime(trackStart + column.time()));
        }
        removeOldColumns();
    }

    private void followNewestPlaying(List<SpectrogramTrack> tracks) {
        for (int i = tracks.size() - 1; i >= 0; i--) {
            SpectrogramTrack track = tracks.get(i);
            if (track == followed && !track.isReleased()) {
                // An older track that still plays is fading out.
                while (--i >= 0) tracks.get(i).columns.clear();
                return;
            }
            if (track != followed && track.isPlaying()) {
                follow(track);
                return;
            }
        }
    }

    private void follow(SpectrogramTrack track) {
        final double heard = Math.max(0, track.getHeardTime());
        followed = track;
        trackStart = now - heard;
        trackChanges++;

        // What was written to the previous track and not heard yet will not be heard.
        columns.subList(indexAfter(now), columns.size()).clear();
        Column column;
        while ((column = track.columns.peek()) != null && column.time() < heard) {
            track.columns.poll();
        }
    }

    private void removeOldColumns() {
        final int old = indexAfter(now - historySeconds);
        if (old >= MIN_COLUMNS_TO_REMOVE) columns.subList(0, old).clear();
    }

    /**
     * @return Time of the audio that is heard now.
     */
    double getNow() {
        return now;
    }

    /**
     * @return Number of times another track was followed, which can remove columns that are not heard yet.
     */
    int getTrackChanges() {
        return trackChanges;
    }

    boolean isEmpty() {
        return columns.isEmpty();
    }

    /**
     * @return Time of the last column, or negative infinity if there is none.
     */
    double getEnd() {
        return columns.isEmpty() ? Double.NEGATIVE_INFINITY : columns.get(columns.size() - 1).time();
    }

    /**
     * @return The last column that is not after the time, or null if there is none.
     */
    @Nullable
    Column getColumn(double time) {
        final int index = indexAfter(time) - 1;
        return index < 0 ? null : columns.get(index);
    }

    /**
     * @return Index of the first column after the time, or the number of columns if there is none.
     */
    private int indexAfter(double time) {
        int low = 0;
        int high = columns.size();
        while (low < high) {
            final int middle = (low + high) >>> 1;
            if (columns.get(middle).time() > time) {
                high = middle;
            } else {
                low = middle + 1;
            }
        }
        return low;
    }
}
