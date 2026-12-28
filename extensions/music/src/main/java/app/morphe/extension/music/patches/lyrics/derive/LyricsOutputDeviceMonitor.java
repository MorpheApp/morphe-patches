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
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/** Tracks the active audio output via hot-plug callbacks and sampled routed devices. */
public final class LyricsOutputDeviceMonitor {

    public interface Listener {
        void onOutputDeviceChanged(@Nullable LyricsOutputDevice device);
    }

    private static final Listener EMPTY_LISTENER = device -> {
    };

    private static volatile boolean registered;
    private static volatile Listener listener = EMPTY_LISTENER;
    private static volatile LyricsOutputDevice current = LyricsOutputDevice.UNKNOWN;
    private static volatile boolean enabled = true;

    private static final AudioDeviceCallback DEVICE_CALLBACK = new AudioDeviceCallback() {
        @Override
        public void onAudioDevicesAdded(AudioDeviceInfo[] addedDevices) {
            refreshFromSystem();
        }

        @Override
        public void onAudioDevicesRemoved(AudioDeviceInfo[] removedDevices) {
            refreshFromSystem();
        }
    };

    private LyricsOutputDeviceMonitor() {
    }

    public static void register(Listener newListener) {
        enabled = Settings.LYRICS_ENABLED.get();
        if (!enabled) {
            return;
        }
        listener = newListener == null ? EMPTY_LISTENER : newListener;
        if (registered) {
            refreshFromSystem();
            return;
        }
        Context context = Utils.getContext();
        if (context == null) {
            return;
        }
        try {
            AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) {
                return;
            }
            //noinspection WrongConstant
            am.registerAudioDeviceCallback(DEVICE_CALLBACK, new Handler(Looper.getMainLooper()));
            registered = true;
            refreshFromSystem();
        } catch (Exception ex) {
            Logger.printException(() -> "Could not register audio device callback", ex);
        }
    }

    public static void unregister() {
        enabled = false;
        if (registered) {
            unregisterCallback();
        }
        current = LyricsOutputDevice.UNKNOWN;
    }

    private static void unregisterCallback() {
        registered = false;
        Context context = Utils.getContext();
        if (context == null) {
            return;
        }
        try {
            AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                am.unregisterAudioDeviceCallback(DEVICE_CALLBACK);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "Could not unregister audio device callback", ex);
        }
    }

    @Nullable
    public static LyricsOutputDevice getCurrent() {
        return current;
    }

    /** Called from the ExoPlayer audio write hook. */
    public static void onAudioTrack(@Nullable AudioTrack track) {
        if (!enabled || track == null) {
            return;
        }
        try {
            AudioDeviceInfo routed = track.getRoutedDevice();
            if (routed != null) {
                publish(LyricsOutputDevice.from(routed));
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not read routed audio device", ex);
        }
    }

    public static void refreshFromSystem() {
        if (!enabled) {
            return;
        }
        Context context = Utils.getContext();
        if (context == null) {
            return;
        }
        try {
            AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) {
                return;
            }
            //noinspection WrongConstant
            AudioDeviceInfo[] outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
            LyricsOutputDevice best = null;
            for (AudioDeviceInfo info : outputs) {
                if (info == null || !info.isSink()) {
                    continue;
                }
                int type = info.getType();
                if (type == AudioDeviceInfo.TYPE_UNKNOWN || type == AudioDeviceInfo.TYPE_REMOTE_SUBMIX) {
                    continue;
                }
                LyricsOutputDevice candidate = LyricsOutputDevice.from(info);
                if (candidate == null || candidate.key().isEmpty()) {
                    continue;
                }
                // Prefer external sinks over the built-in speaker.
                if (best == null || isPreferred(info.getType(), best.key())) {
                    best = candidate;
                }
            }
            publish(best);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not resolve active audio output", ex);
        }
    }

    private static boolean isPreferred(int type, String currentKey) {
        return !LyricsOutputDevice.BUILTIN_KEY.equals(currentKey)
                || type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER;
    }

    private static void publish(@Nullable LyricsOutputDevice device) {
        LyricsOutputDevice next = device == null ? LyricsOutputDevice.UNKNOWN : device;
        if (next.key().equals(current.key())) {
            return;
        }
        current = next;
        // getRoutedDevice() is read on the audio write thread; listeners touch lyrics views.
        Utils.runOnMainThreadNowOrLater(() -> {
            try {
                listener.onOutputDeviceChanged(next);
            } catch (Exception ex) {
                Logger.printException(() -> "Output device offset listener failure", ex);
            }
        });
    }
}
