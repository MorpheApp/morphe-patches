/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6697
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.media.AudioDeviceInfo;
import android.media.AudioTrack;

import androidx.annotation.Nullable;

import java.nio.ByteBuffer;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;

/**
 * Sound Studio effects of Smart loudness control: equalizer, bass, reverb, drive, 8D audio and
 * more, applied to the decoded audio that the ExoPlayer audio sink writes to its AudioTrack.
 * <p>
 * While the effects are off, the audio is written as it is.
 */
public final class SoundFxEngine {

    /**
     * Seconds of audio between checks of the output device.
     * The check is slow, so it is not done for every write.
     */
    private static final int DEVICE_CHECK_SECONDS = 2;

    private static final int MIN_SAMPLE_RATE = 8000;
    private static final float SPEED_EPSILON = 0.001f;

    @Nullable
    private static volatile SoundFxProfile activeProfile;
    @Nullable
    private static SoundFxProfile previousProfile;
    private static int generation;
    /**
     * Changes each time the effects stop changing the audio, so the processors clear the old
     * state of their filters when the effects are turned on again.
     */
    private static volatile int resetCount;
    private static volatile double liveEightDAngleRad;

    /**
     * Processor of each AudioTrack. Each processor is only used on the thread that writes to its
     * track, but more than one player can play at the same time, such as when crossfading.
     * Synchronized on itself.
     */
    private static final Map<AudioTrack, SoundFxProcessor> processors = new WeakHashMap<>();
    /** Set after an exception, so playback continues without the effects. */
    private static volatile boolean failed;

    private SoundFxEngine() {
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * @return If the effects can be used. Smart loudness control needs a restart to change.
     */
    public static boolean isAvailable() {
        return AvailableHolder.AVAILABLE;
    }

    private static final class AvailableHolder {
        static final boolean AVAILABLE = isPatchIncluded() && Settings.SMART_LOUDNESS.get();
    }

    private static SoundFxProfile profile() {
        SoundFxProfile profile = activeProfile;
        if (profile != null) return profile;

        synchronized (SoundFxEngine.class) {
            if (activeProfile == null) {
                try {
                    profile = SoundFxProfile.fromJson(Settings.SOUND_FX_CONFIG.get());
                } catch (Exception ex) {
                    Logger.printException(() -> "Could not read the Sound Studio settings", ex);
                    profile = new SoundFxProfile();
                }
                profile.generation = ++generation;
                activeProfile = profile;
            }
            return activeProfile;
        }
    }

    /**
     * @return A copy of the current settings, to change and then apply with {@link #applyAndSave}.
     */
    public static SoundFxProfile getProfile() {
        return profile().copy();
    }

    /**
     * @return Current angle of the 8D rotation, in radians.
     */
    public static double getLiveEightDAngleRad() {
        return liveEightDAngleRad;
    }

    /**
     * Applies and saves settings. Must be called on the main thread.
     */
    public static void applyAndSave(SoundFxProfile profile) {
        apply(profile, true);
    }

    /**
     * Applies the settings from before the last {@link #applyAndSave}. Must be called on the main thread.
     *
     * @return If there was something to undo.
     */
    public static boolean undo() {
        SoundFxProfile restore;
        synchronized (SoundFxEngine.class) {
            restore = previousProfile;
            previousProfile = null;
        }
        if (restore == null) return false;
        apply(restore, false);
        return true;
    }

    private static void apply(SoundFxProfile profile, boolean recordUndo) {
        SoundFxProfile old = profile();
        SoundFxProfile clean = profile.copy().sanitize();
        synchronized (SoundFxEngine.class) {
            if (recordUndo) previousProfile = old;
            clean.generation = ++generation;
            if (old.changesAudio() && !clean.changesAudio()) resetCount++;
            activeProfile = clean;
        }
        if (!clean.enabled || !clean.eightDEnabled) liveEightDAngleRad = 0;

        try {
            Settings.SOUND_FX_CONFIG.save(clean.toJson().toString());
        } catch (Exception ex) {
            Logger.printException(() -> "Could not save the Sound Studio settings", ex);
        }

        // Only change PlaybackSpeedPatch when Sound Studio actually owns a non-default speed,
        // and only reset it to 1.0x if PlaybackSpeedPatch still holds the values we wrote.
        final float oldSpeed = old.effectiveSpeed();
        final boolean oldPitchFollows = old.effectivePitchFollows();
        final float speed = clean.effectiveSpeed();
        final boolean pitchFollows = clean.effectivePitchFollows();
        final boolean oldCustomSpeed = oldSpeed != PlaybackSpeedPatch.DEFAULT_FACTOR;
        final boolean newCustomSpeed = speed != PlaybackSpeedPatch.DEFAULT_FACTOR;
        final boolean newPitchFollows = newCustomSpeed && pitchFollows;
        if (PlaybackSpeedPatch.isPatchIncluded()
                && (newCustomSpeed || oldCustomSpeed)
                && (speed != oldSpeed || newPitchFollows != oldPitchFollows)) {
            final float oldPitch = oldPitchFollows ? oldSpeed : PlaybackSpeedPatch.DEFAULT_FACTOR;
            final boolean stillOwned = Math.abs(Settings.PLAYBACK_SPEED.get() - oldSpeed) < SPEED_EPSILON
                    && Math.abs(Settings.PLAYBACK_PITCH.get() - oldPitch) < SPEED_EPSILON
                    && Settings.PLAYBACK_SPEED_CHANGE_PITCH.get() == oldPitchFollows;
            if (newCustomSpeed || stillOwned) {
                PlaybackSpeedPatch.saveSettings(
                        speed,
                        newPitchFollows ? speed : PlaybackSpeedPatch.DEFAULT_FACTOR,
                        newPitchFollows
                );
            }
        }
    }

    // region Audio.

    private static int classifyDevice(int type) {
        return switch (type) {
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
                 AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE,
                 AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> SoundFxProcessor.DEVICE_SPEAKER;
            case AudioDeviceInfo.TYPE_WIRED_HEADSET,
                 AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                 AudioDeviceInfo.TYPE_USB_HEADSET,
                 AudioDeviceInfo.TYPE_USB_DEVICE,
                 AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                 AudioDeviceInfo.TYPE_BLE_HEADSET,
                 AudioDeviceInfo.TYPE_HEARING_AID,
                 AudioDeviceInfo.TYPE_BLE_HEARING_AID -> SoundFxProcessor.DEVICE_HEADPHONES;
            default -> SoundFxProcessor.DEVICE_EXTERNAL;
        };
    }

    private static void checkOutputDevice(AudioTrack track, SoundFxProcessor processor, int frames) {
        processor.framesSinceDeviceCheck += frames;
        if (processor.framesSinceDeviceCheck < processor.sampleRate * DEVICE_CHECK_SECONDS) return;
        processor.framesSinceDeviceCheck = 0;

        if (track.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) return;
        AudioDeviceInfo device = track.getRoutedDevice();
        if (device != null) processor.setDeviceCategory(classifyDevice(device.getType()));
    }

    /**
     * @return The audio to write instead of the buffer, from its position to its limit,
     *         or the buffer itself if the effects do not change it.
     */
    public static ByteBuffer processAudio(AudioTrack track, ByteBuffer buffer, int sizeInBytes) {
        if (!isAvailable() || failed) return buffer;
        SoundFxProfile profile = activeProfile;
        if (profile == null) {
            // Loaded on the first write after a start.
            profile = profile();
        }
        if (!profile.changesAudio()) return buffer;

        final int encoding = track.getAudioFormat();
        // Other channel counts play as they are.
        if (track.getChannelCount() != 2 || !SoundFxProcessor.isSupportedEncoding(encoding)) return buffer;

        final int size = Math.min(sizeInBytes, buffer.remaining());
        if (size <= 0) return buffer;

        try {
            final int sampleRate = Math.max(MIN_SAMPLE_RATE, track.getSampleRate());
            SoundFxProcessor processor;
            synchronized (processors) {
                processor = processors.get(track);
                if (processor == null || processor.sampleRate != sampleRate) {
                    processor = new SoundFxProcessor(sampleRate);
                    processors.put(track, processor);
                }
            }
            checkOutputDevice(track, processor, size / SoundFxProcessor.bytesPerFrame(encoding));

            ByteBuffer processed = processor.process(buffer, size, encoding, profile, resetCount);
            if (profile.eightDEnabled) liveEightDAngleRad = processor.getAngle();
            return processed;
        } catch (Exception ex) {
            failed = true;
            synchronized (processors) {
                processors.clear();
            }
            Logger.printException(() -> "processAudio failure, playing without Sound Studio effects", ex);
            return buffer;
        }
    }

    /**
     * Called after the audio of {@link #processAudio} is written.
     * Moves the buffer like a write of it would.
     *
     * @param processed What {@link #processAudio} returned.
     * @param written   Bytes written, or a negative error code.
     */
    public static void onAudioWritten(AudioTrack track, ByteBuffer buffer, ByteBuffer processed, int written) {
        if (processed == buffer) return;

        SoundFxProcessor processor;
        synchronized (processors) {
            processor = processors.get(track);
        }
        if (processor != null) {
            processor.onWritten(buffer, written);
        } else if (written > 0) {
            // The processor was cleared after an exception.
            buffer.position(buffer.position() + written);
        }
    }

    /**
     * Writes the audio with the effects.
     * Has the same parameters and return value as {@link AudioTrack#write(ByteBuffer, int, int)}.
     */
    public static int writeAudio(AudioTrack track, ByteBuffer buffer, int sizeInBytes, int writeMode) {
        ByteBuffer processed = processAudio(track, buffer, sizeInBytes);
        if (processed == buffer) {
            return track.write(buffer, sizeInBytes, writeMode);
        }

        final int written = track.write(processed, processed.remaining(), writeMode);
        onAudioWritten(track, buffer, processed, written);
        return written;
    }

    // endregion
}
