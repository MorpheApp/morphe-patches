/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.audio;

import android.media.AudioTrack;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.youtube.settings.Settings;

import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Intercepts decoded PCM audio written to ExoPlayer's {@link AudioTrack} to isolate speech and
 * attenuate background music using UL-UNAS plus stereo coherence separation.
 * <p>
 * When disabled (the default), this class performs no allocations, does not load model weights,
 * and delegates directly to {@link AudioTrack#write(ByteBuffer, int, int)}.
 */
@SuppressWarnings("unused")
public final class ReduceBackgroundMusicPatch {
    private static final String WEIGHTS_RESOURCE_NAME = "morphe_ulunas_weights";
    private static final int MAX_VOLUME_PERCENT = 100;

    private static final Object LOCK = new Object();

    private static volatile boolean processorActive;

    @Nullable
    private static UlunasModel model;
    private static boolean modelLoadFailed;

    @Nullable
    private static BackgroundMusicAudioProcessor processor;
    @Nullable
    private static ByteBuffer pendingOutput;
    @Nullable
    private static WeakReference<AudioTrack> lastTrackRef;
    @Nullable
    private static WeakReference<ByteBuffer> lastInputBufferRef;
    private static int lastInputLimit;
    private static int expectedInputPosition;
    private static int pendingBytesRemaining;

    private ReduceBackgroundMusicPatch() {
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    static int musicVolumePercent() {
        return SeekBarPreference.clampToRange(Settings.BACKGROUND_MUSIC_VOLUME);
    }

    /**
     * Injection point. Replaces {@link AudioTrack#write(ByteBuffer, int, int)} in ExoPlayer's
     * audio sink.
     */
    public static int writeAudio(AudioTrack track, @Nullable ByteBuffer buffer,
                                 int sizeInBytes, int writeMode) {
        if (!Settings.REDUCE_BACKGROUND_MUSIC.get()) {
            if (processorActive) {
                resetOnDisable();
            }
            return track.write(buffer, sizeInBytes, writeMode);
        }

        final int volumePercent = musicVolumePercent();
        if (volumePercent >= MAX_VOLUME_PERCENT) {
            if (processorActive) {
                resetOnDisable();
            }
            return track.write(buffer, sizeInBytes, writeMode);
        }

        if (buffer == null || sizeInBytes <= 0 || sizeInBytes > buffer.remaining()) {
            return track.write(buffer, sizeInBytes, writeMode);
        }

        boolean wroteToTrack = false;
        try {
            synchronized (LOCK) {
                final int sampleRate = track.getSampleRate();
                final int channelCount = track.getChannelCount();
                final int encoding = track.getAudioFormat();
                if (!BackgroundMusicAudioProcessor.isSupportedFormat(sampleRate, channelCount, encoding)) {
                    clearPendingBuffer();
                    return track.write(buffer, sizeInBytes, writeMode);
                }

                BackgroundMusicAudioProcessor proc = getOrLoadProcessor();
                if (proc == null) {
                    return track.write(buffer, sizeInBytes, writeMode);
                }

                final int inputPos = buffer.position();
                final int inputLimit = buffer.limit();
                AudioTrack previousTrack = lastTrackRef != null ? lastTrackRef.get() : null;
                ByteBuffer previousBuffer = lastInputBufferRef != null ? lastInputBufferRef.get() : null;

                final boolean isContinuation = track == previousTrack
                        && buffer == previousBuffer
                        && pendingBytesRemaining > 0
                        && inputPos == expectedInputPosition
                        && inputLimit == lastInputLimit
                        && sizeInBytes <= pendingBytesRemaining
                        && pendingOutput != null
                        && pendingOutput.remaining() >= sizeInBytes;

                if (!isContinuation) {
                    if (track != previousTrack) {
                        proc.reset();
                        lastTrackRef = new WeakReference<>(track);
                    }
                    proc.configure(sampleRate, channelCount, encoding);
                    ByteBuffer out = ensureOutputBuffer(sizeInBytes);
                    proc.process(buffer, inputPos, sizeInBytes, out, volumePercent / (float) MAX_VOLUME_PERCENT);
                    lastInputBufferRef = new WeakReference<>(buffer);
                    lastInputLimit = inputLimit;
                    expectedInputPosition = inputPos;
                    pendingBytesRemaining = sizeInBytes;
                    processorActive = true;
                }

                wroteToTrack = true;
                final int written = track.write(pendingOutput, sizeInBytes, writeMode);
                if (written > 0) {
                    buffer.position(inputPos + written);
                    expectedInputPosition = inputPos + written;
                    pendingBytesRemaining -= written;
                    if (pendingBytesRemaining <= 0) {
                        clearPendingBuffer();
                    }
                } else if (written < 0) {
                    clearPendingBuffer();
                }
                return written;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "writeAudio failure", ex);
            synchronized (LOCK) {
                clearPendingBuffer();
            }
            if (!wroteToTrack) {
                return track.write(buffer, sizeInBytes, writeMode);
            }
            return 0;
        }
    }

    /**
     * Injection point. Replaces {@link AudioTrack#flush()} so seek/flush immediately clears
     * overlap-add and RNN state.
     */
    public static void flushAudio(AudioTrack track) {
        if (processorActive) {
            try {
                synchronized (LOCK) {
                    AudioTrack previousTrack = lastTrackRef != null ? lastTrackRef.get() : null;
                    if (previousTrack == null || previousTrack == track) {
                        clearPendingBuffer();
                        if (processor != null) {
                            processor.reset();
                        }
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "flushAudio failure", ex);
            }
        }
        track.flush();
    }

    private static void resetOnDisable() {
        try {
            synchronized (LOCK) {
                clearPendingBuffer();
                if (processor != null) {
                    processor.reset();
                }
                lastTrackRef = null;
                processorActive = false;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "resetOnDisable failure", ex);
        }
    }

    private static void clearPendingBuffer() {
        lastInputBufferRef = null;
        lastInputLimit = 0;
        expectedInputPosition = 0;
        pendingBytesRemaining = 0;
    }

    private static ByteBuffer ensureOutputBuffer(int minCapacity) {
        if (pendingOutput == null || pendingOutput.capacity() < minCapacity) {
            pendingOutput = ByteBuffer.allocateDirect(minCapacity).order(ByteOrder.LITTLE_ENDIAN);
        }
        return pendingOutput;
    }

    @Nullable
    private static BackgroundMusicAudioProcessor getOrLoadProcessor() {
        if (processor != null) {
            return processor;
        }
        if (modelLoadFailed) {
            return null;
        }

        UlunasModel loaded = model;
        if (loaded == null) {
            final int resId = ResourceUtils.getIdentifier(ResourceType.RAW, WEIGHTS_RESOURCE_NAME);
            if (resId == 0) {
                Logger.printException(() -> "UL-UNAS weights raw resource not found: " + WEIGHTS_RESOURCE_NAME);
                modelLoadFailed = true;
                return null;
            }
            try (InputStream stream = Utils.getContext().getResources().openRawResource(resId)) {
                loaded = UlunasModel.load(stream);
            } catch (Exception ex) {
                Logger.printException(() -> "Failed to load UL-UNAS weights", ex);
                modelLoadFailed = true;
                return null;
            }
            if (loaded == null) {
                Logger.printException(() -> "UL-UNAS weights resource invalid or truncated");
                modelLoadFailed = true;
                return null;
            }
            model = loaded;
        }

        processor = new BackgroundMusicAudioProcessor(loaded);
        return processor;
    }
}
