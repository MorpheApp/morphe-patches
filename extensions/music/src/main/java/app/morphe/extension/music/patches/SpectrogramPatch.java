/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7062
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.media.AudioTimestamp;
import android.media.AudioTrack;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;

/**
 * Reads the audio that was written to the AudioTrack and passes it to the spectrogram,
 * together with the time it will be heard.
 */
public final class SpectrogramPatch {
    private static final long TIMESTAMP_MAX_AGE_NANOS = 1_000_000_000L;
    private static final double MAX_QUEUED_SECONDS = 3;
    private static final double FALLBACK_QUEUED_SECONDS = 0.2;

    private static final class Position {
        long frames;
        long head;
    }

    private static final Map<AudioTrack, Position> positions = new WeakHashMap<>();

    /**
     * Called after audio is written by the shared audio sink hook.
     *
     * @param start   Position of the buffer before the write.
     * @param written Bytes written, or a negative error code.
     */
    public static void onAudioWritten(AudioTrack track, ByteBuffer buffer, int start, int written) {
        try {
            if (written <= 0 || !Settings.SPECTROGRAM.get()) return;

            final int encoding = track.getAudioFormat();
            if (!SoundFxProcessor.isSupportedEncoding(encoding)) return;

            final int channels = track.getChannelCount();
            final int frameSize = SoundFxProcessor.bytesPerFrame(encoding) / 2 * channels;
            final int frames = written / frameSize;
            if (!updatePosition(track, frames)) return;

            ByteBuffer audio = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN);
            final int sampleSize = frameSize / channels;
            final int sampleRate = track.getSampleRate();
            for (int frame = 0; frame < frames; frame++) {
                float sum = 0;
                for (int channel = 0; channel < channels; channel++) {
                    final int offset = start + frame * frameSize + channel * sampleSize;
                    sum += SoundFxProcessor.readSample(audio, offset, encoding);
                }
                SpectrogramAnalyzer.add(sum / channels, sampleRate);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onAudioWritten failure", ex);
        }
    }

    /**
     * Counts the written frames, and while the page is open tells the analyzer when they will be heard.
     *
     * @return If the audio is needed.
     */
    private static boolean updatePosition(AudioTrack track, int frames) {
        final long head = track.getPlaybackHeadPosition() & 0xffffffffL;
        final int sampleRate = track.getSampleRate();
        final long total;
        synchronized (positions) {
            Position position = positions.get(track);
            if (position == null) positions.put(track, position = new Position());
            // The head going back means the track was flushed or stopped, such as for a seek.
            if (head < position.head) {
                position.frames = head;
                SpectrogramAnalyzer.dropUnheard();
            }
            position.head = head;
            // Never behind the head, and never more ahead of it than the buffer holds.
            position.frames = Math.max(head, position.frames) + frames;
            position.frames = Math.min(position.frames, head + track.getBufferSizeInFrames() + frames);
            total = position.frames;
        }
        if (!SpectrogramAnalyzer.enabled) return false;

        final long nanos = System.nanoTime();
        AudioTimestamp timestamp = new AudioTimestamp();
        // A recent timestamp includes the output latency, the head position does not.
        final double heard = track.getTimestamp(timestamp) && nanos - timestamp.nanoTime < TIMESTAMP_MAX_AGE_NANOS
                ? timestamp.framePosition + (nanos - timestamp.nanoTime) * 1e-9 * sampleRate
                : head;
        double queued = (total - heard) / sampleRate;
        if (queued < 0 || queued > MAX_QUEUED_SECONDS) queued = FALLBACK_QUEUED_SECONDS;
        SpectrogramAnalyzer.begin(System.currentTimeMillis() + (queued - (double) frames / sampleRate) * 1000);
        return true;
    }
}
