/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import androidx.annotation.Nullable;

/** maps song frames to player frames while the track holds the song at its own speed and the player counts changed frames */
final class SpeedMarks {
    private static final int HISTORY = 256;
    // what the player's processor holds back
    private static final int MOST_OFF = 12_000;

    private final long[] song = new long[HISTORY], player = new long[HISTORY];
    private final float[] speeds = new float[HISTORY], pitches = new float[HISTORY];
    private int next, size;

    synchronized void clear() {
        size = 0;
    }

    synchronized void add(long songFrame, long playerFrame, float speed, float pitch) {
        if (size > 0) {
            int last = Math.floorMod(next - 1, HISTORY);
            if (speeds[last] == speed && pitches[last] == pitch
                    && Math.abs(from(last, songFrame) - playerFrame) <= MOST_OFF) return;
        }
        song[next] = songFrame;
        player[next] = playerFrame;
        speeds[next] = speed;
        pitches[next] = pitch;
        next = (next + 1) % HISTORY;
        size = Math.min(HISTORY, size + 1);
    }

    synchronized long playerFrame(long songFrame, long songWritten, long playerWritten) {
        if (size == 0) return songFrame;
        if (songFrame >= songWritten) return playerWritten;
        long most = playerWritten;
        int k = 0;
        for (int i = 0; i < size; i++) {
            k = Math.floorMod(next - 1 - i, HISTORY);
            if (song[k] <= songFrame) return Math.min(most, from(k, songFrame));
            most = player[k];
        }
        return Math.max(0, player[k] - (song[k] - songFrame));
    }

    private long from(int mark, long songFrame) {
        return player[mark] + Math.round((songFrame - song[mark]) / (double) speeds[mark]);
    }

    @Nullable
    synchronized float[] at(long songFrame) {
        int k = -1;
        for (int i = 0; i < size; i++) {
            k = Math.floorMod(next - 1 - i, HISTORY);
            if (song[k] <= songFrame) break;
        }
        return k < 0 ? null : new float[]{speeds[k], pitches[k]};
    }
}
