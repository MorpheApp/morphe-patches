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
import java.util.WeakHashMap;

import app.morphe.extension.music.patches.sonos.SonosCastPatch;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.Setting;

@SuppressWarnings("unused")
public final class SmartLoudnessPatch {
    public interface PlayerAccess {
        Object[] patch_getLoudnessRenderers();
    }

    public interface RendererAccess {
        Object patch_getLoudnessSink();
    }

    public interface SinkDelegate {
        Object patch_getLoudnessDelegate();
    }

    private static Object audioSink(RendererAccess renderer) {
        Object sink = renderer.patch_getLoudnessSink();
        for (int depth = 0; depth < 4 && sink instanceof SinkDelegate delegate; depth++) {
            sink = delegate.patch_getLoudnessDelegate();
        }
        return sink;
    }

    private static final int TRACK_NORMALIZATION = 2;
    public static final int MIN_TARGET = -19;
    public static final int MAX_TARGET = -7;
    static final int DEFAULT_MAX_GAIN_DB = 3;
    static final int MAX_GAIN_DB = 9;
    private static final float TRUE_PEAK_CEILING_DBTP = -1.0f;
    private static final float CROSSFADE_MIX_CEILING = (float) Math.pow(10.0, -1.0 / 20.0);
    // VolumeStats has no verified true peak for the decoded stream.
    private static final float UNKNOWN_TRUE_PEAK_DBTP = Float.NaN;

    private static final Map<Object, Output> outputs = new WeakHashMap<>();
    private static final Map<AudioTrack, Output> tracks = new IdentityHashMap<>();
    private static boolean listeningForSettings;

    private static final SharedPreferences.OnSharedPreferenceChangeListener settingListener = (prefs, key) -> {
        if (key == null || Settings.SMART_LOUDNESS.key.equals(key)
                || Settings.SMART_LOUDNESS_TARGET.key.equals(key)
                || Settings.SMART_LOUDNESS_MAX_GAIN.key.equals(key)
                || Settings.SMART_LOUDNESS_AUTO_LIMIT.key.equals(key)
                || Settings.SMART_LOUDNESS_CONFIRMED_GAIN.key.equals(key)
                || Settings.CROSSFADE_ENABLED.key.equals(key)
                || Settings.DISABLE_LOUDNESS_NORMALIZATION.key.equals(key)
                || Settings.SONOS_CAST.key.equals(key)) {
            refreshOutputs();
        }
    };

    private SmartLoudnessPatch() {
    }

    private static boolean canAdjust() {
        return Settings.SMART_LOUDNESS.get()
                && !Settings.DISABLE_LOUDNESS_NORMALIZATION.get()
                && !SonosCastPatch.isStreamingToSpeaker();
    }

    public static int target() {
        return Math.max(MIN_TARGET, Math.min(MAX_TARGET, Settings.SMART_LOUDNESS_TARGET.get()));
    }

    static int maximumGainDb() {
        final int gain = Settings.SMART_LOUDNESS_MAX_GAIN.get();
        return gain == 6 || gain == MAX_GAIN_DB ? gain : DEFAULT_MAX_GAIN_DB;
    }

    static int effectiveMaxGainDb() {
        // The player does not expose verified true peak for the active stream.
        if (Settings.SMART_LOUDNESS_AUTO_LIMIT.get()) {
            return Math.min(maximumGainDb(), DEFAULT_MAX_GAIN_DB - 1);
        }
        final int confirmed = Settings.SMART_LOUDNESS_CONFIRMED_GAIN.get();
        return Math.min(maximumGainDb(), confirmed == 6 || confirmed == MAX_GAIN_DB
                ? confirmed : DEFAULT_MAX_GAIN_DB);
    }

    public static void onSonosRouteChanged() {
        app.morphe.extension.shared.Utils.runOnMainThread(SmartLoudnessPatch::refreshOutputs);
    }

    private static synchronized void refreshOutputs() {
        for (Output output : tracks.values()) output.updateGain();
        applyVolumes(null);
    }

    public static synchronized void onNormalization(Object player, @Nullable Float loudness,
                                                    @Nullable Float nativeGain, int mode) {
        try {
            if (!(player instanceof PlayerAccess access)) return;
            boolean changed = false;
            for (Object renderer : access.patch_getLoudnessRenderers()) {
                if (!(renderer instanceof RendererAccess audioRenderer)) continue;
                Object sink = audioSink(audioRenderer);
                if (sink == null) continue;
                var output = outputs.computeIfAbsent(sink, key -> new Output());
                if (output.mode == mode && java.util.Objects.equals(output.loudness, loudness)
                        && java.util.Objects.equals(output.nativeGain, nativeGain)) continue;
                output.loudness = loudness;
                output.nativeGain = nativeGain;
                output.mode = mode;
                output.updateGain();
                changed = true;
            }
            if (changed) applyVolumes(null);
        } catch (Exception ex) {
            Logger.printException(() -> "onNormalization failure", ex);
        }
    }

    /**
     * Called where the sink writes its volume. The input already includes the native
     * normalization, ducking, and the current Crossfade envelope.
     */
    public static synchronized boolean setVolume(Object sink, AudioTrack track, float volume) {
        try {
            var output = outputs.computeIfAbsent(sink, key -> new Output());
            if (output.track != track) {
                if (output.track != null) onAudioTrackReleased(output.track);
                output.track = track;
                output.stopped = false;
                output.appliedVolume = Float.NaN;
                output.sessionId = track.getAudioSessionId();
                output.offloaded = Build.VERSION.SDK_INT >= 29 && track.isOffloadedPlayback();
                tracks.put(track, output);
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
            return applyVolumes(output);
        } catch (Exception ex) {
            Logger.printException(() -> "setVolume failure", ex);
            return false;
        }
    }

    public static synchronized void startAudioTrack(AudioTrack track) {
        var output = tracks.get(track);
        if (output != null && output.stopped) {
            output.stopped = false;
            output.updateGain();
        }
        if (output != null) applyVolumes(null, track);
        try {
            track.play();
        } finally {
            if (output != null) applyVolumes(null);
        }
    }

    public static synchronized void stopAudioTrack(AudioTrack track) {
        try {
            track.stop();
        } finally {
            var output = tracks.get(track);
            if (output != null) {
                output.stopped = true;
                output.updateGain();
                applyVolumes(null);
            }
        }
    }

    public static synchronized void releaseAudioTrack(AudioTrack track) {
        var output = tracks.get(track);
        if (output != null) output.releaseEffect();
        try {
            track.release();
        } finally {
            onAudioTrackReleased(track);
        }
    }

    private static synchronized void onAudioTrackReleased(AudioTrack track) {
        try {
            var output = tracks.remove(track);
            if (output == null) return;
            output.releaseEffect();
            output.track = null;
            output.volumeScale = 1.0f;
            // AudioEffects are session-scoped. A surviving track can use the session again.
            for (Output other : tracks.values()) {
                if (other.sessionId == output.sessionId) other.updateGain();
            }
            applyVolumes(null);
        } catch (Exception ex) {
            Logger.printException(() -> "onAudioTrackReleased failure", ex);
        }
    }

    private static boolean applyVolumes(@Nullable Output requested) {
        return applyVolumes(requested, null);
    }

    private static boolean applyVolumes(@Nullable Output requested, @Nullable AudioTrack startingTrack) {
        final boolean enabled = canAdjust();
        if (tracks.size() == 1 && requested != null) {
            requested.pendingVolume = requested.baseVolume(enabled);
            return requested.writeVolume();
        }

        // The two tracks can peak in phase. Include the starting track before play()
        // so volume reductions are sent before its first audible buffer.
        final boolean limitMix = enabled && tracks.size() > 1 && Settings.CROSSFADE_ENABLED.get();
        float sum = 0.0f;
        float loudest = 0.0f;
        for (Output output : tracks.values()) {
            output.pendingVolume = output.baseVolume(enabled);
            output.mixing = limitMix && output.pendingVolume > 0.0f
                    && !output.stopped && (output.track == startingTrack
                    || output.track.getPlayState() == AudioTrack.PLAYSTATE_PLAYING);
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

        // Apply decreases first so an incoming increase cannot race ahead of an
        // outgoing reduction when the volume callbacks arrive separately.
        boolean success = true;
        final boolean requestedDecrease = requested != null && requested.pendingVolume < requested.appliedVolume;
        for (Output output : tracks.values()) {
            if (output.pendingVolume < output.appliedVolume) {
                if (!output.writeVolume() && output == requested) success = false;
            }
        }
        for (Output output : tracks.values()) {
            if (output.pendingVolume > output.appliedVolume
                    || (output == requested && !requestedDecrease)) {
                if (!output.writeVolume() && output == requested) success = false;
            }
        }
        return success;
    }

    static float crossfadeScale(float sum, float loudest) {
        if (sum <= loudest) return 1.0f;

        // Ramp in the extra 1 dB margin as the quieter contribution grows from
        // zero to a quarter of the mix. The estimate never exceeds unity during
        // overlap. A common multiplier preserves both players' relative fade.
        final float overlap = Math.min(1.0f, 4.0f * (sum - loudest) / sum);
        final float ceiling = 1.0f - (1.0f - CROSSFADE_MIX_CEILING) * overlap;
        return Math.min(1.0f, ceiling / sum);
    }

    static float compensationDb(int target, @Nullable Float loudness, @Nullable Float nativeGain, int mode) {
        return compensationDb(target, loudness, nativeGain, mode, UNKNOWN_TRUE_PEAK_DBTP);
    }

    // True peak is for the same decoded stream, before native normalization and session gain.
    // Never supply an LKFS value, a codec's loudness target, or an unverified sample peak here.
    static float compensationDb(int target, @Nullable Float loudness, @Nullable Float nativeGain,
                                int mode, float truePeakDbtp) {
        if (mode != TRACK_NORMALIZATION || loudness == null || nativeGain == null
                || !Float.isFinite(loudness) || loudness >= 0.0f
                || !Float.isFinite(nativeGain) || nativeGain > 0.0f) {
            return 0.0f;
        }

        // Apply only the difference after the app's normalization, keeping native attenuation.
        final float residual = target - (loudness + nativeGain);
        final float requested = residual > 0.0f && nativeGain < 0.0f ? 0.0f : residual;
        if (!Settings.SMART_LOUDNESS_AUTO_LIMIT.get()) {
            return Math.min(effectiveMaxGainDb(), requested);
        }

        final float adjustment;
        if (Float.isFinite(truePeakDbtp)) {
            final float headroom = TRUE_PEAK_CEILING_DBTP - (truePeakDbtp + nativeGain);
            adjustment = Math.min(requested, Math.min(maximumGainDb(), headroom));
        } else {
            adjustment = Math.min(effectiveMaxGainDb(), requested);
        }
        // Stable tenths of a dB for positive gain. Round down so rounding never spends
        // more headroom than allowed. Attenuation applies immediately.
        return adjustment > 0.0f ? (float) Math.floor(adjustment * 10.0) / 10.0f : adjustment;
    }

    private static final class Output {
        @Nullable Float loudness;
        @Nullable Float nativeGain;
        int mode;
        @Nullable AudioTrack track;
        int sessionId;
        boolean offloaded;
        boolean stopped;
        float nativeVolume = 1.0f;
        float volumeScale = 1.0f;
        float appliedVolume = Float.NaN;
        float pendingVolume;
        boolean mixing;
        @Nullable LoudnessEnhancer effect;
        int effectGain;
        float effectMultiplier = 1.0f;

        float baseVolume(boolean enabled) {
            return enabled ? nativeVolume * volumeScale : nativeVolume;
        }

        boolean writeVolume() {
            try {
                if (SonosCastPatch.setVolume(track, pendingVolume) == AudioTrack.SUCCESS) {
                    appliedVolume = pendingVolume;
                    return true;
                }
            } catch (Exception ex) {
                Logger.printException(() -> "setVolume failure", ex);
            }
            return false;
        }

        void updateGain() {
            volumeScale = 1.0f;
            if (!canAdjust() || track == null || stopped || offloaded || sessionId <= 0) {
                releaseEffect();
                return;
            }

            final float adjustment = compensationDb(target(), loudness, nativeGain, mode);
            if (adjustment <= 0.0f) {
                releaseEffect();
                if (adjustment < 0.0f) volumeScale = (float) Math.pow(10.0, adjustment / 20.0);
                return;
            }

            for (Output other : tracks.values()) {
                if (other != this && other.sessionId == sessionId) {
                    releaseEffect();
                    return;
                }
            }

            final int gainMb = Math.round(adjustment * 100.0f);
            if (gainMb == effectGain) return;
            try {
                if (effect == null) effect = new LoudnessEnhancer(sessionId);
                if (effect.hasControl()) {
                    effect.setTargetGain(gainMb);
                    if (effect.setEnabled(true) == AudioEffect.SUCCESS) {
                        effectGain = gainMb;
                        effectMultiplier = (float) Math.pow(10.0, gainMb / 2000.0);
                        return;
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "setEffectGain failure", ex);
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
                effectGain = 0;
                effectMultiplier = 1.0f;
            }
        }
    }
}
