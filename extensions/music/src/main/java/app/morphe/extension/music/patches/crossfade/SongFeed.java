/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import androidx.annotation.Nullable;

import java.util.ArrayDeque;
import java.util.Arrays;

/** song at its own speed on its way from the deck to the player's track */
final class SongFeed {
    static final class Chunk {
        final float[] pcm;
        final int frames;
        final float speed, pitch;
        int taken;
        // user effects are on it, tried again when the track is full
        boolean processed;

        Chunk(float[] pcm, int frames, float speed, float pitch) {
            this.pcm = pcm;
            this.frames = frames;
            this.speed = speed;
            this.pitch = pitch;
        }
    }

    private final ArrayDeque<Chunk> chunks = new ArrayDeque<>();

    synchronized void add(float[] pcm, int frames, int channels, float speed, float pitch) {
        chunks.addLast(new Chunk(Arrays.copyOf(pcm, frames * channels), frames, speed, pitch));
    }

    @Nullable
    synchronized Chunk peek() {
        return chunks.peekFirst();
    }

    synchronized void remove() {
        chunks.pollFirst();
    }

    synchronized int frames() {
        int n = 0;
        for (Chunk c : chunks) n += c.frames - c.taken;
        return n;
    }

    synchronized void clear() {
        chunks.clear();
    }
}
