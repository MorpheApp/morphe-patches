/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7173
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.derive;

import android.content.Context;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.util.Objects;

import app.morphe.extension.music.patches.casting.CastingPatch;
import app.morphe.extension.music.patches.lyrics.LyricsManager;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Knows the audio output that the music plays on. While music plays that is what Android says about
 * the playing track, otherwise it is the most likely one of the connected outputs.
 */
public final class LyricsOutputDeviceMonitor {

    /** Audio is written many times per second, but the output rarely changes. */
    private static final long CHECK_INTERVAL_MS = 1000;

    private static volatile boolean enabled;
    /** Null if the output is not known, or not one of the phone. */
    @Nullable
    private static volatile LyricsOutputDevice current;
    private static volatile long lastAudioMs;
    private static volatile long lastCheckMs;

    /** Android also calls this for all connected devices when it is registered. */
    private static final AudioDeviceCallback DEVICE_CALLBACK = new AudioDeviceCallback() {
        @Override
        public void onAudioDevicesAdded(AudioDeviceInfo[] addedDevices) {
            onDevicesChanged();
        }

        @Override
        public void onAudioDevicesRemoved(AudioDeviceInfo[] removedDevices) {
            onDevicesChanged();
        }
    };

    private LyricsOutputDeviceMonitor() {
    }

    public static void setEnabled(boolean enable) {
        Utils.runOnMainThread(() -> {
            try {
                AudioManager audioManager = audioManager();
                if (audioManager == null || enabled == enable) {
                    return;
                }
                enabled = enable;
                if (enable) {
                    audioManager.registerAudioDeviceCallback(DEVICE_CALLBACK, null);
                } else {
                    audioManager.unregisterAudioDeviceCallback(DEVICE_CALLBACK);
                    setCurrent(null);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "setEnabled failure", ex);
            }
        });
    }

    @Nullable
    private static AudioManager audioManager() {
        Context context = Utils.getContext();
        return context == null ? null : (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
    }

    @Nullable
    public static LyricsOutputDevice getCurrent() {
        return current;
    }

    /** Called on the audio thread for every buffer that is written. */
    public static void onAudioWrite(AudioTrack track) {
        if (!enabled) {
            return;
        }
        final long now = SystemClock.uptimeMillis();
        lastAudioMs = now;
        if (now - lastCheckMs < CHECK_INTERVAL_MS) {
            return;
        }
        try {
            // Null until the track plays.
            AudioDeviceInfo routed = track.getRoutedDevice();
            if (routed != null) {
                lastCheckMs = now;
                setCurrent(LyricsOutputDevice.from(routed));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onAudioWrite failure", ex);
        }
    }

    private static void onDevicesChanged() {
        lastCheckMs = 0;
        // Playback can stop because of this, such as when headphones are unplugged.
        Utils.runOnMainThreadDelayed(LyricsOutputDeviceMonitor::checkIfNotPlaying, CHECK_INTERVAL_MS);
    }

    private static void checkIfNotPlaying() {
        try {
            AudioManager audioManager = audioManager();
            if (!enabled || audioManager == null
                    || SystemClock.uptimeMillis() - lastAudioMs < CHECK_INTERVAL_MS) {
                return;
            }
            setCurrent(LyricsOutputDevice.mostLikely(
                    audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)));
        } catch (Exception ex) {
            Logger.printException(() -> "checkIfNotPlaying failure", ex);
        }
    }

    private static void setCurrent(@Nullable LyricsOutputDevice device) {
        // The phone is muted while its audio is streamed to a speaker.
        LyricsOutputDevice next = CastingPatch.isStreamingToSpeaker() ? null : device;
        if (Objects.equals(next, current)) {
            return;
        }
        current = next;
        Utils.runOnMainThread(() -> LyricsManager.getInstance().onOutputDeviceChanged());
    }
}
