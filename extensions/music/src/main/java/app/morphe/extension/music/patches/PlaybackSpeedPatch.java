/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3295
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches;

import android.content.SharedPreferences;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.ExoPlayerInterface;
import app.morphe.extension.shared.settings.Setting;

@SuppressWarnings("unused")
public final class PlaybackSpeedPatch {
    private static final float DEFAULT_FACTOR = 1f;

    /**
     * Crossfade and Audio/Video Switch can keep multiple players alive.
     * Synchronize on the map and keep no strong references to players.
     */
    private static final Map<ExoPlayerInterface, PlayerState> players = new WeakHashMap<>();

    // Only set on the main thread when the sheet saves its values together.
    private static boolean savingPlaybackSettings;

    private static final SharedPreferences.OnSharedPreferenceChangeListener settingsListener = (prefs, key) -> {
        if (key == null || Settings.PLAYBACK_SPEED.key.equals(key)
                || Settings.PLAYBACK_PITCH.key.equals(key)
                || Settings.PLAYBACK_SPEED_CHANGE_PITCH.key.equals(key)) {
            Utils.runOnMainThreadNowOrLater(() -> {
                if (!savingPlaybackSettings) applySettings();
            });
        }
    };

    static {
        if (Settings.PLAYBACK_SPEED_ACTIVE) {
            Setting.preferences.preferences.registerOnSharedPreferenceChangeListener(settingsListener);
        }
    }

    private PlaybackSpeedPatch() {
    }

    /**
     * Injection point.
     */
    public static void initializeExoPlayer(ExoPlayerInterface player) {
        if (!Settings.PLAYBACK_SPEED_ACTIVE) return;

        synchronized (players) {
            players.putIfAbsent(player, new PlayerState());
        }
        // Let the constructor finish before calling its playback parameter setter.
        Utils.runOnMainThread(() -> applySettings(player));
    }

    /**
     * Injection point.
     * A null result lets the original setter use its existing PlaybackParameters object.
     */
    @Nullable
    public static float[] overridePlaybackParameters(ExoPlayerInterface player, float speed, float pitch) {
        if (!Settings.PLAYBACK_SPEED_ACTIVE) return null;

        synchronized (players) {
            PlayerState state = players.computeIfAbsent(player, ignored -> new PlayerState());
            state.nativeSpeed = speed;
            state.nativePitch = pitch;
            state.appliedSpeed = resolveSpeed(speed);
            state.appliedPitch = resolvePitch(state.appliedSpeed, pitch);
            return state.appliedSpeed == speed && state.appliedPitch == pitch
                    ? null
                    : new float[]{state.appliedSpeed, state.appliedPitch};
        }
    }

    static long toPlaybackTimeMs(ExoPlayerInterface player, long mediaTimeMs) {
        if (!Settings.PLAYBACK_SPEED_ACTIVE) return mediaTimeMs;
        synchronized (players) {
            PlayerState state = players.get(player);
            if (state == null || state.appliedSpeed == DEFAULT_FACTOR) return mediaTimeMs;

            return Math.round(mediaTimeMs / (double) state.appliedSpeed);
        }
    }

    private static float resolveSpeed(float nativeSpeed) {
        float speed = Settings.PLAYBACK_SPEED.get();
        return isOverride(speed) ? speed : nativeSpeed;
    }

    private static float resolvePitch(float speed, float nativePitch) {
        if (Settings.PLAYBACK_SPEED_CHANGE_PITCH.get()) return speed;
        float pitch = Settings.PLAYBACK_PITCH.get();
        return isOverride(pitch) ? pitch : nativePitch;
    }

    private static boolean isOverride(float factor) {
        return factor >= Settings.MIN_PLAYBACK_FACTOR && factor <= Settings.MAX_PLAYBACK_FACTOR
                && factor != DEFAULT_FACTOR;
    }

    static void savePlaybackSettings(float speed, float pitch, boolean linked) {
        savingPlaybackSettings = true;
        try {
            Settings.PLAYBACK_SPEED.save(speed);
            Settings.PLAYBACK_PITCH.save(pitch);
            Settings.PLAYBACK_SPEED_CHANGE_PITCH.save(linked);
        } finally {
            savingPlaybackSettings = false;
        }
        applySettings();
    }

    private static void applySettings() {
        List<ExoPlayerInterface> activePlayers;
        synchronized (players) {
            activePlayers = new ArrayList<>(players.keySet());
        }
        for (ExoPlayerInterface player : activePlayers) {
            try {
                applySettings(player);
            } catch (Exception ex) {
                Logger.printException(() -> "Could not update playback parameters", ex);
            }
        }
    }

    private static void applySettings(ExoPlayerInterface player) {
        final float speed;
        final float pitch;
        synchronized (players) {
            PlayerState state = players.get(player);
            if (state == null) return;

            speed = state.nativeSpeed;
            pitch = state.nativePitch;
            float newSpeed = resolveSpeed(speed);
            if (newSpeed == state.appliedSpeed && resolvePitch(newSpeed, pitch) == state.appliedPitch) {
                return;
            }
        }
        // This re-enters the hooked setter with native values so returning to 1x
        // can always give control back to the app (for example, in podcasts).
        player.patch_setPlaybackParameters(speed, pitch);
    }

    private static final class PlayerState {
        float nativeSpeed = DEFAULT_FACTOR;
        float nativePitch = DEFAULT_FACTOR;
        float appliedSpeed = DEFAULT_FACTOR;
        float appliedPitch = DEFAULT_FACTOR;
    }
}
