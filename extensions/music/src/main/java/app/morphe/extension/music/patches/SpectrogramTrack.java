/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7062
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.media.AudioTimestamp;
import android.media.AudioTrack;

import androidx.annotation.Nullable;

import java.nio.ByteBuffer;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

import app.morphe.extension.shared.Logger;

/**
 * The audio written to one AudioTrack, turned into columns of the picture.
 * The app makes a new AudioTrack for each seek, and Crossfade plays two at once.
 */
class SpectrogramTrack {
    /** Columns in the length of a window. More make the picture sharper in time. */
    private static final int COLUMNS_PER_WINDOW = 8;
    private static final int MIN_SAMPLES_PER_COLUMN = 256;

    private static final double NANOS_PER_SECOND = 1_000_000_000;
    /** An older timestamp is from before a pause. */
    private static final double MAX_TIMESTAMP_AGE_SECONDS = 1;
    /** Bluetooth can take a few hundred milliseconds. A timestamp further behind is wrong. */
    private static final double MAX_OUTPUT_LATENCY_SECONDS = 1;

    /**
     * How loud each pitch is at one moment.
     *
     * @param time     When it is heard, in seconds from the start of the track.
     * @param hzPerBin Difference in pitch between two levels.
     * @param levels   See {@link SpectrogramAnalyzer#analyze}.
     */
    record Column(double time, float hzPerBin, byte[] levels) {
        Column withTime(double newTime) {
            return new Column(newTime, hzPerBin, levels);
        }
    }

    final AudioTrack audioTrack;
    final int sampleRate;

    /** Added to by the playback thread, and taken from by the main thread. */
    final Queue<Column> columns = new ConcurrentLinkedQueue<>();

    // Used only by the playback thread.
    private long framesWritten;
    @Nullable
    private SpectrogramAnalyzer analyzer;
    private float[] samples;
    private int nextSample;
    private int framesUntilColumn;

    // Used only by the main thread.
    private final AudioTimestamp timestamp = new AudioTimestamp();
    /** When the track was last seen not playing. A timestamp from before that is out of date. */
    private long notPlayingNanos = Long.MIN_VALUE;
    /** Seconds the audio output was behind the head position, at the last usable timestamp. */
    private double outputLatency;

    SpectrogramTrack(AudioTrack audioTrack, int sampleRate) {
        this.audioTrack = audioTrack;
        this.sampleRate = sampleRate;
    }

    /**
     * Called on the playback thread with all audio of the track, since the position of the audio
     * is known only by counting it.
     *
     * @param audio      Little endian audio, from the position to the limit of the buffer.
     * @param windowSize Samples to analyze for each column, or 0 if no picture is shown.
     */
    void onAudioWritten(ByteBuffer audio, int encoding, int channels, int windowSize) {
        final int sampleBytes = SoundFxProcessor.bytesPerFrame(encoding) / 2;
        final int frames = audio.remaining() / (sampleBytes * channels);

        if (windowSize == 0) {
            framesWritten += frames;
            analyzer = null;
            columns.clear();
            return;
        }
        if (analyzer == null || analyzer.size != windowSize) {
            analyzer = new SpectrogramAnalyzer(windowSize);
            samples = new float[windowSize];
            nextSample = 0;
            // A window that is not full starts with a click that is not in the audio.
            framesUntilColumn = windowSize;
        }

        int offset = audio.position();
        for (int frame = 0; frame < frames; frame++) {
            float sum = 0;
            for (int channel = 0; channel < channels; channel++) {
                sum += SoundFxProcessor.readSample(audio, offset, encoding);
                offset += sampleBytes;
            }
            samples[nextSample] = sum / channels;
            nextSample = (nextSample + 1) & (windowSize - 1);
            framesWritten++;

            if (--framesUntilColumn == 0) {
                framesUntilColumn = Math.max(MIN_SAMPLES_PER_COLUMN, windowSize / COLUMNS_PER_WINDOW);
                // A column shows the middle of its window.
                final double time = (framesWritten - windowSize / 2.0) / sampleRate;
                columns.add(new Column(time, (float) sampleRate / windowSize, analyzer.analyze(samples, nextSample)));
            }
        }
    }

    boolean isPlaying() {
        return audioTrack.getPlayState() == AudioTrack.PLAYSTATE_PLAYING;
    }

    boolean isReleased() {
        return audioTrack.getState() == AudioTrack.STATE_UNINITIALIZED;
    }

    /**
     * @return Seconds from the start of the track to the audio that is heard now,
     *         or a negative value if that is not known, such as while paused.
     */
    double getHeardTime() {
        try {
            if (!isPlaying()) {
                notPlayingNanos = System.nanoTime();
                return -1;
            }

            final double head = (double) (audioTrack.getPlaybackHeadPosition() & 0xFFFFFFFFL) / sampleRate;
            // Without a usable timestamp, such as just after a pause, the output is assumed to be
            // as far behind as before. The head position alone would make the picture jump ahead.
            final double estimate = Math.max(0, head - outputLatency);
            if (!audioTrack.getTimestamp(timestamp) || timestamp.nanoTime <= notPlayingNanos) return estimate;

            // Unlike the head position, the timestamp has the delay of the audio output.
            final double age = (System.nanoTime() - timestamp.nanoTime) / NANOS_PER_SECOND;
            if (age > MAX_TIMESTAMP_AGE_SECONDS) return estimate;

            final double heard = (double) timestamp.framePosition / sampleRate
                    + age * audioTrack.getPlaybackParams().getSpeed();
            final double result = Math.max(head - MAX_OUTPUT_LATENCY_SECONDS, Math.min(head, heard));
            outputLatency = head - result;
            return result;
        } catch (IllegalStateException ex) {
            // The app releases the track on another thread after a seek.
            Logger.printDebug(() -> "Track was released", ex);
            return -1;
        }
    }
}
