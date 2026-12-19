/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3295
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.regex.Pattern;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.ExoPlayerInterface;

@SuppressWarnings("unused")
public final class PlaybackSpeedPatch {

    static final float DEFAULT_FACTOR = 1.0f;
    static final float MIN_FACTOR = 0.25f;
    static final float MAX_FACTOR = 3.0f;

    /**
     * A decimal number with a dot or comma, optionally followed by a factor sign.
     */
    private static final Pattern FACTOR_PATTERN = Pattern.compile("(\\d+([.,]\\d*)?|[.,]\\d+)\\s*[xX×]?");

    /**
     * Parameters of each player. More than one player can be alive at the same time,
     * such as when crossfading. Synchronized on itself.
     */
    private static final Map<ExoPlayerInterface, PlayerState> players = new WeakHashMap<>();

    private static final class PlayerState {
        /**
         * Speed and pitch the app last set.
         */
        float appSpeed = DEFAULT_FACTOR;
        float appPitch = DEFAULT_FACTOR;
        /**
         * Speed and pitch the player uses.
         */
        float speed = DEFAULT_FACTOR;
        float pitch = DEFAULT_FACTOR;
    }

    private PlaybackSpeedPatch() {
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * @return The factor of the text, or null if the text is not a factor in the supported range.
     */
    @Nullable
    static Float parseFactor(String text) {
        String trimmed = text.trim();
        if (!FACTOR_PATTERN.matcher(trimmed).matches()) return null;

        String number = trimmed.replaceAll("[\\sxX×]", "").replace(',', '.');
        float factor = Float.parseFloat(number);
        return factor >= MIN_FACTOR && factor <= MAX_FACTOR ? factor : null;
    }

    private static boolean isOverride(float factor) {
        return factor != DEFAULT_FACTOR && factor >= MIN_FACTOR && factor <= MAX_FACTOR;
    }

    private static float resolveSpeed(float appSpeed) {
        final float speed = Settings.PLAYBACK_SPEED.get();
        // At the default speed keep what the app sets, such as the podcast playback speed.
        return isOverride(speed) ? speed : appSpeed;
    }

    private static float resolvePitch(float speed, float appPitch) {
        if (Settings.PLAYBACK_SPEED_CHANGE_PITCH.get()) return speed;
        final float pitch = Settings.PLAYBACK_PITCH.get();
        return isOverride(pitch) ? pitch : appPitch;
    }

    /**
     * Injection point.
     */
    public static void initializeExoPlayer(ExoPlayerInterface player) {
        if (!Settings.PLAYBACK_SPEED_ENABLED.get()) return;

        try {
            synchronized (players) {
                players.computeIfAbsent(player, key -> new PlayerState());
            }
            // After the constructor has finished.
            Utils.runOnMainThread(() -> applySettings(player));
        } catch (Exception ex) {
            Logger.printException(() -> "initializeExoPlayer failure", ex);
        }
    }

    /**
     * Injection point.
     * Every speed the app sets passes through here, including when a new track loads.
     *
     * @return The speed and pitch to use, or null to use the parameters of the app.
     */
    @Nullable
    public static float[] overridePlaybackParameters(ExoPlayerInterface player, float speed, float pitch) {
        if (!Settings.PLAYBACK_SPEED_ENABLED.get()) return null;

        try {
            synchronized (players) {
                PlayerState state = players.computeIfAbsent(player, key -> new PlayerState());
                state.appSpeed = speed;
                state.appPitch = pitch;
                state.speed = resolveSpeed(speed);
                state.pitch = resolvePitch(state.speed, pitch);

                return state.speed == speed && state.pitch == pitch
                        ? null
                        : new float[]{state.speed, state.pitch};
            }
        } catch (Exception ex) {
            Logger.printException(() -> "overridePlaybackParameters failure", ex);
            return null;
        }
    }

    /**
     * @param mediaTimeMs A duration of the media, such as the time left of a track.
     * @return How long it takes to play the duration at the speed of the player.
     */
    static long toPlaybackTimeMs(ExoPlayerInterface player, long mediaTimeMs) {
        synchronized (players) {
            PlayerState state = players.get(player);
            if (state == null || state.speed == DEFAULT_FACTOR) return mediaTimeMs;

            return Math.round(mediaTimeMs / (double) state.speed);
        }
    }

    /**
     * Saves the settings and applies them to the players.
     * Must be called on the main thread.
     */
    static void saveSettings(float speed, float pitch, boolean changePitch) {
        Settings.PLAYBACK_SPEED.save(speed);
        Settings.PLAYBACK_PITCH.save(pitch);
        Settings.PLAYBACK_SPEED_CHANGE_PITCH.save(changePitch);

        List<ExoPlayerInterface> activePlayers;
        synchronized (players) {
            activePlayers = new ArrayList<>(players.keySet());
        }
        for (ExoPlayerInterface player : activePlayers) {
            applySettings(player);
        }
    }

    private static void applySettings(ExoPlayerInterface player) {
        try {
            final float appSpeed;
            final float appPitch;
            synchronized (players) {
                PlayerState state = players.get(player);
                if (state == null) return;

                appSpeed = state.appSpeed;
                appPitch = state.appPitch;
                final float speed = resolveSpeed(appSpeed);
                if (speed == state.speed && resolvePitch(speed, appPitch) == state.pitch) return;
            }

            // Set the parameters of the app again. The setter hook then applies the settings,
            // and at the default speed the app gets control back, such as in podcasts.
            Logger.printDebug(() -> "Applying playback parameters to player: " + player);
            player.patch_setPlaybackParameters(appSpeed, appPitch);
        } catch (Exception ex) {
            Logger.printException(() -> "applySettings failure", ex);
        }
    }
}
