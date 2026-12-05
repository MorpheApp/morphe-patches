/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.content.SharedPreferences;
import android.media.AudioTrack;
import android.media.audiofx.AudioEffect;
import android.media.audiofx.LoudnessEnhancer;
import android.os.Build;

import androidx.annotation.Nullable;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;

import app.morphe.extension.music.patches.sonos.SonosCastPatch;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;

/**
 * Applies a loudness target and the song volume boost on top of the loudness normalization
 * of the app. A net reduction lowers the volume of the AudioTrack. A net gain raises the track
 * with a {@link LoudnessEnhancer}, which compresses peaks.
 */
@SuppressWarnings("unused")
public final class SmartLoudnessPatch {

    /**
     * Added to ExoPlayerImpl during patching.
     */
    public interface PlayerAccess {
        Object[] patch_getLoudnessRenderers();
    }

    /**
     * Added to the audio renderers during patching.
     */
    public interface RendererAccess {
        Object patch_getLoudnessSink();
    }

    /**
     * Added to ForwardingAudioSink during patching.
     */
    public interface SinkDelegate {
        Object patch_getLoudnessDelegate();
    }

    public static final int MIN_TARGET = -19;
    public static final int MAX_TARGET = -7;
    static final int DEFAULT_MAX_GAIN_DB = 3;
    static final int MEDIUM_MAX_GAIN_DB = 6;
    static final int MAX_GAIN_DB = 9;
    static final int[] MAX_GAIN_OPTIONS_DB = {DEFAULT_MAX_GAIN_DB, MEDIUM_MAX_GAIN_DB, MAX_GAIN_DB};

    /**
     * Song volume boost that doubles the amplitude (+6 dB).
     */
    static final int MAX_SONG_BOOST_PERCENT = 100;

    /**
     * Song volume boost above which raising it needs to be confirmed.
     */
    static final int SONG_BOOST_CONFIRM_PERCENT = 20;

    /**
     * Gain cap with automatic distortion protection. The player has no true peak of the
     * decoded audio, so the headroom of a track is unknown.
     */
    private static final int AUTO_LIMIT_MAX_GAIN_DB = DEFAULT_MAX_GAIN_DB - 1;

    /**
     * Normalization mode of the volume stats when the track is normalized with its own loudness.
     */
    private static final int NORMALIZATION_MODE_TRACK = 2;

    /**
     * Peak of the mix of two overlapping Crossfade tracks, 1 dB below full scale.
     */
    private static final float CROSSFADE_MIX_CEILING = (float) Math.pow(10.0, -1.0 / 20.0);

    /**
     * Wrapping audio sinks the renderer sink is searched through.
     */
    private static final int MAX_SINK_DELEGATE_DEPTH = 4;

    /**
     * Keyed by audio sink.
     */
    private static final Map<Object, Output> outputs = new WeakHashMap<>();
    private static final Map<AudioTrack, Output> tracks = new IdentityHashMap<>();

    private static final SharedPreferences.OnSharedPreferenceChangeListener settingListener = (prefs, key) -> {
        if (key == null || Settings.SMART_LOUDNESS_TARGET.key.equals(key)
                || Settings.SMART_LOUDNESS_MAX_GAIN.key.equals(key)
                || Settings.SMART_LOUDNESS_AUTO_LIMIT.key.equals(key)
                || Settings.SMART_LOUDNESS_CONFIRMED_GAIN.key.equals(key)
                || Settings.SMART_LOUDNESS_SONG_BOOST.key.equals(key)
                || Settings.CROSSFADE_ENABLED.key.equals(key)
                || Settings.DISABLE_LOUDNESS_NORMALIZATION.key.equals(key)
                || Settings.SONOS_CAST.key.equals(key)) {
            refreshOutputs();
        }
    };
    private static boolean listeningForSettings;

    private SmartLoudnessPatch() {
    }

    /**
     * Turning Smart loudness on or off restarts the app, so the hooks do nothing while it is off.
     */
    private static boolean canAdjust() {
        return Settings.SMART_LOUDNESS.get()
                && !Settings.DISABLE_LOUDNESS_NORMALIZATION.get()
                && !SonosCastPatch.isStreamingToSpeaker();
    }

    public static int target() {
        return Math.max(MIN_TARGET, Math.min(MAX_TARGET, Settings.SMART_LOUDNESS_TARGET.get()));
    }

    static int songBoostPercent() {
        return Math.max(0, Math.min(MAX_SONG_BOOST_PERCENT, Settings.SMART_LOUDNESS_SONG_BOOST.get()));
    }

    /**
     * @return The gain of a song volume boost that raises the amplitude by the percentage.
     */
    static float songBoostDb(int percent) {
        return (float) (20.0 * Math.log10(1.0 + percent / 100.0));
    }

    private static boolean isGainOption(int gain) {
        for (int option : MAX_GAIN_OPTIONS_DB) {
            if (option == gain) return true;
        }
        return false;
    }

    /**
     * @return The maximum gain the user chose.
     */
    static int maximumGainDb() {
        final int gain = Settings.SMART_LOUDNESS_MAX_GAIN.get();
        return isGainOption(gain) ? gain : DEFAULT_MAX_GAIN_DB;
    }

    /**
     * @return The maximum gain that is applied, which a gain above the default needs confirmed.
     */
    static int effectiveMaxGainDb() {
        if (Settings.SMART_LOUDNESS_AUTO_LIMIT.get()) {
            return Math.min(maximumGainDb(), AUTO_LIMIT_MAX_GAIN_DB);
        }
        final int confirmed = Settings.SMART_LOUDNESS_CONFIRMED_GAIN.get();
        return Math.min(maximumGainDb(), isGainOption(confirmed) ? confirmed : DEFAULT_MAX_GAIN_DB);
    }

    /**
     * @return The change of the normalized volume in dB to reach the target, or 0 to keep it.
     */
    static float compensationDb(int target, @Nullable Float loudness, @Nullable Float nativeGain, int mode) {
        if (mode != NORMALIZATION_MODE_TRACK || loudness == null || nativeGain == null
                || !Float.isFinite(loudness) || loudness >= 0.0f
                || !Float.isFinite(nativeGain) || nativeGain > 0.0f) {
            return 0.0f;
        }

        // Only the difference after the normalization of the app. A track the app already
        // lowered is not raised again, as it has no headroom.
        final float residual = target - (loudness + nativeGain);
        if (residual <= 0.0f) return residual;
        if (nativeGain < 0.0f) return 0.0f;

        // Round down to tenths of a dB, so small changes of the loudness do not change the gain.
        final float gain = Math.min(effectiveMaxGainDb(), residual);
        return (float) Math.floor(gain * 10.0) / 10.0f;
    }

    /**
     * Injection point.
     * Called from the Sonos Cast patch when the speaker connects or disconnects.
     */
    public static void onSonosRouteChanged() {
        if (!Settings.SMART_LOUDNESS.get()) return;
        Utils.runOnMainThread(SmartLoudnessPatch::refreshOutputs);
    }

    private static synchronized void refreshOutputs() {
        try {
            for (Output output : tracks.values()) output.updateGain();
            applyVolumes(null, null);
        } catch (Exception ex) {
            Logger.printException(() -> "refreshOutputs failure", ex);
        }
    }

    @Nullable
    private static Object audioSink(RendererAccess renderer) {
        Object sink = renderer.patch_getLoudnessSink();
        for (int depth = 0; depth < MAX_SINK_DELEGATE_DEPTH && sink instanceof SinkDelegate delegate; depth++) {
            sink = delegate.patch_getLoudnessDelegate();
        }
        return sink;
    }

    /**
     * Injection point.
     * Called when the normalization of the current track of a player changes.
     *
     * @param player     ExoPlayer.
     * @param loudness   Loudness of the track.
     * @param nativeGain Gain the app normalizes the track with.
     * @param mode       Normalization mode.
     */
    public static synchronized void onNormalization(Object player, @Nullable Float loudness,
                                                    @Nullable Float nativeGain, int mode) {
        try {
            if (!Settings.SMART_LOUDNESS.get() || !(player instanceof PlayerAccess access)) return;

            boolean changed = false;
            for (Object renderer : access.patch_getLoudnessRenderers()) {
                if (!(renderer instanceof RendererAccess rendererAccess)) continue;
                Object sink = audioSink(rendererAccess);
                if (sink == null) continue;

                Output output = outputs.computeIfAbsent(sink, key -> new Output());
                if (output.mode == mode && Objects.equals(output.loudness, loudness)
                        && Objects.equals(output.nativeGain, nativeGain)) {
                    continue;
                }
                output.loudness = loudness;
                output.nativeGain = nativeGain;
                output.mode = mode;
                output.updateGain();
                changed = true;
            }

            if (changed) applyVolumes(null, null);
        } catch (Exception ex) {
            Logger.printException(() -> "onNormalization failure", ex);
        }
    }

    /**
     * Injection point.
     * Called where the audio sink applies its volume, which already includes the normalization,
     * ducking and the Crossfade fade of the app.
     *
     * @return If the volume was applied, otherwise the original code applies it.
     */
    public static synchronized boolean setVolume(Object sink, AudioTrack track, float volume) {
        try {
            if (!Settings.SMART_LOUDNESS.get()) return false;

            Output output = outputs.computeIfAbsent(sink, key -> new Output());
            if (output.track != track) {
                if (output.track != null) onAudioTrackReleased(output.track);
                output.setTrack(track);
                tracks.put(track, output);
                // Audio effects apply to the whole audio session.
                for (Output other : tracks.values()) {
                    if (other != output && other.sessionId == output.sessionId) other.releaseEffect();
                }
                if (!listeningForSettings) {
                    Setting.preferences.preferences.registerOnSharedPreferenceChangeListener(settingListener);
                    listeningForSettings = true;
                }
                output.updateGain();
            }
            output.nativeVolume = volume;
            return applyVolumes(output, null);
        } catch (Exception ex) {
            Logger.printException(() -> "setVolume failure", ex);
            return false;
        }
    }

    /**
     * Injection point.
     */
    public static synchronized void startAudioTrack(AudioTrack track) {
        Output output = tracks.get(track);
        if (output != null) {
            try {
                if (output.stopped) {
                    output.stopped = false;
                    output.updateGain();
                }
                // Apply volume reductions of the mix before the first audible buffer.
                applyVolumes(null, track);
            } catch (Exception ex) {
                Logger.printException(() -> "startAudioTrack failure", ex);
            }
        }

        track.play();

        if (output != null) {
            try {
                applyVolumes(null, null);
            } catch (Exception ex) {
                Logger.printException(() -> "startAudioTrack failure", ex);
            }
        }
    }

    /**
     * Injection point.
     */
    public static synchronized void stopAudioTrack(AudioTrack track) {
        track.stop();

        Output output = tracks.get(track);
        if (output != null) {
            try {
                output.stopped = true;
                output.updateGain();
                applyVolumes(null, null);
            } catch (Exception ex) {
                Logger.printException(() -> "stopAudioTrack failure", ex);
            }
        }
    }

    /**
     * Injection point.
     */
    public static synchronized void releaseAudioTrack(AudioTrack track) {
        Output output = tracks.get(track);
        if (output != null) output.releaseEffect();

        track.release();

        if (output != null) onAudioTrackReleased(track);
    }

    private static void onAudioTrackReleased(AudioTrack track) {
        try {
            Output output = tracks.remove(track);
            if (output == null) return;

            output.releaseEffect();
            output.track = null;
            output.volumeScale = 1.0f;

            // Another track of the session can use an effect now.
            for (Output other : tracks.values()) {
                if (other.sessionId == output.sessionId) other.updateGain();
            }
            applyVolumes(null, null);
        } catch (Exception ex) {
            Logger.printException(() -> "onAudioTrackReleased failure", ex);
        }
    }

    /**
     * @param requested     The output whose volume the app sets, or null.
     * @param startingTrack A track that is about to play, or null.
     * @return If the volume of the requested output was applied.
     */
    private static boolean applyVolumes(@Nullable Output requested, @Nullable AudioTrack startingTrack) {
        final boolean enabled = canAdjust();
        if (tracks.size() == 1 && requested != null) {
            requested.pendingVolume = requested.baseVolume(enabled);
            return requested.writeVolume();
        }

        // The overlapping Crossfade tracks can peak in phase, so their sum is limited.
        final boolean limitMix = enabled && tracks.size() > 1 && Settings.CROSSFADE_ENABLED.get();
        float sum = 0.0f;
        float loudest = 0.0f;
        for (Output output : tracks.values()) {
            output.pendingVolume = output.baseVolume(enabled);
            output.mixing = limitMix && output.pendingVolume > 0.0f && !output.stopped
                    && (output.track == startingTrack
                    || Objects.requireNonNull(output.track).getPlayState() == AudioTrack.PLAYSTATE_PLAYING);
            if (output.mixing) {
                final float contribution = output.pendingVolume * output.effectMultiplier;
                sum += contribution;
                loudest = Math.max(loudest, contribution);
            }
        }

        final float scale = crossfadeScale(sum, loudest);
        if (scale < 1.0f) {
            for (Output output : tracks.values()) {
                if (output.mixing) output.pendingVolume *= scale;
            }
        }

        // Apply decreases first, so an increase of one track cannot be applied
        // before the decrease of the other.
        boolean success = true;
        final boolean requestedDecrease = requested != null && requested.pendingVolume < requested.appliedVolume;
        for (Output output : tracks.values()) {
            if (output.pendingVolume < output.appliedVolume
                    && !output.writeVolume() && output == requested) {
                success = false;
            }
        }
        for (Output output : tracks.values()) {
            if ((output.pendingVolume > output.appliedVolume || (output == requested && !requestedDecrease))
                    && !output.writeVolume() && output == requested) {
                success = false;
            }
        }
        return success;
    }

    /**
     * @param sum     Sum of the volumes of the overlapping tracks.
     * @param loudest Volume of the loudest track.
     * @return The multiplier of the volumes of all overlapping tracks.
     */
    static float crossfadeScale(float sum, float loudest) {
        if (sum <= loudest) return 1.0f;

        // Ramp in the 1 dB margin while the quieter tracks grow to a quarter of the mix,
        // so the margin does not jump in. The same multiplier for all tracks keeps the fade.
        final float overlap = Math.min(1.0f, 4.0f * (sum - loudest) / sum);
        final float ceiling = 1.0f - (1.0f - CROSSFADE_MIX_CEILING) * overlap;
        return Math.min(1.0f, ceiling / sum);
    }

    private static final class Output {
        @Nullable
        Float loudness;
        @Nullable
        Float nativeGain;
        int mode;
        @Nullable
        AudioTrack track;
        int sessionId;
        boolean offloaded;
        boolean stopped;
        float nativeVolume = 1.0f;
        float volumeScale = 1.0f;
        float appliedVolume = Float.NaN;
        float pendingVolume;
        boolean mixing;
        @Nullable
        LoudnessEnhancer effect;
        int effectGainMb;
        float effectMultiplier = 1.0f;

        void setTrack(AudioTrack track) {
            this.track = track;
            stopped = false;
            appliedVolume = Float.NaN;
            sessionId = track.getAudioSessionId();
            // Effects do not apply to offloaded playback.
            offloaded = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && track.isOffloadedPlayback();
        }

        float baseVolume(boolean enabled) {
            return enabled ? nativeVolume * volumeScale : nativeVolume;
        }

        boolean writeVolume() {
            if (SonosCastPatch.setVolume(track, pendingVolume) != AudioTrack.SUCCESS) return false;
            appliedVolume = pendingVolume;
            return true;
        }

        void updateGain() {
            volumeScale = 1.0f;
            if (!canAdjust() || track == null || stopped || offloaded || sessionId <= 0) {
                releaseEffect();
                return;
            }

            final float adjustmentDb = compensationDb(target(), loudness, nativeGain, mode)
                    + songBoostDb(songBoostPercent());
            if (adjustmentDb <= 0.0f) {
                releaseEffect();
                volumeScale = (float) Math.pow(10.0, adjustmentDb / 20.0);
                return;
            }

            // A session with more than one track cannot raise only one of them.
            for (Output other : tracks.values()) {
                if (other != this && other.sessionId == sessionId) {
                    releaseEffect();
                    return;
                }
            }

            final int gainMb = Math.round(adjustmentDb * 100.0f);
            if (gainMb == effectGainMb) return;
            try {
                if (effect == null) effect = new LoudnessEnhancer(sessionId);
                if (effect.hasControl()) {
                    effect.setTargetGain(gainMb);
                    if (effect.setEnabled(true) == AudioEffect.SUCCESS) {
                        effectGainMb = gainMb;
                        effectMultiplier = (float) Math.pow(10.0, gainMb / 2000.0);
                        return;
                    }
                }
                Logger.printDebug(() -> "Could not apply loudness gain to session: " + sessionId);
            } catch (Exception ex) {
                Logger.printException(() -> "updateGain failure", ex);
            }
            releaseEffect();
        }

        void releaseEffect() {
            if (effect == null) return;
            try {
                effect.release();
            } catch (Exception ex) {
                Logger.printException(() -> "releaseEffect failure", ex);
            } finally {
                effect = null;
                effectGainMb = 0;
                effectMultiplier = 1.0f;
            }
        }
    }
}
