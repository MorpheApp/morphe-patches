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
import android.media.audiofx.DynamicsProcessing;
import android.media.audiofx.LoudnessEnhancer;
import android.os.Build;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;

import app.morphe.extension.music.patches.casting.CastingPatch;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;

/**
 * Applies a loudness target and song volume boost on top of the app's normalization.
 * Song volume boost uses per-session post-gain when available. The standard path
 * applies net attenuation to the AudioTrack and net gain with {@link LoudnessEnhancer}.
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

    /**
     * Song volume boost that doubles the amplitude (+6 dB).
     */
    static final int MAX_SONG_BOOST_PERCENT = 100;
    /**
     * Song volume boost above which raising it needs to be confirmed.
     */
    static final int SONG_BOOST_CONFIRM_PERCENT = 20;
    private static final float LIMITER_THRESHOLD_DB = -3.0f;
    private static final int GAIN_STEP_MB = 25;
    private static final int GAIN_STEP_INTERVAL_MS = 25;

    private static final SharedPreferences.OnSharedPreferenceChangeListener settingListener = (prefs, key) -> {
        if (key == null || Settings.SMART_LOUDNESS_TARGET.key.equals(key)
                || Settings.SMART_LOUDNESS_MAX_GAIN.key.equals(key)
                || Settings.SMART_LOUDNESS_AUTO_LIMIT.key.equals(key)
                || Settings.SMART_LOUDNESS_CONFIRMED_GAIN.key.equals(key)
                || Settings.SMART_LOUDNESS_SONG_BOOST.key.equals(key)
                || Settings.CROSSFADE_ENABLED.key.equals(key)
                || Settings.DISABLE_LOUDNESS_NORMALIZATION.key.equals(key)
                || Settings.CASTING.key.equals(key)) {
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
                && !CastingPatch.isStreamingToSpeaker();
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

    static int nextGainMb(int current, int target) {
        return current + Math.max(-GAIN_STEP_MB, Math.min(GAIN_STEP_MB, target - current));
    }

    private static float dbToLinear(float gainDb) {
        return (float) Math.pow(10.0, gainDb / 20.0);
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
     * Called from the Casting patch when the speaker connects or disconnects.
     */
    public static void onSpeakerRouteChanged() {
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
            boolean newTrack = output.track != track;
            if (newTrack) {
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
            }
            output.nativeVolume = volume;
            if (newTrack) output.updateGain();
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

        prepareVolumes(enabled, startingTrack);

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

    private static void prepareVolumes(boolean enabled, @Nullable AudioTrack startingTrack) {
        // The overlapping Crossfade tracks can peak in phase, so their sum is limited.
        final boolean limitMix = enabled && tracks.size() > 1 && Settings.CROSSFADE_ENABLED.get();
        float sum = 0.0f;
        float loudest = 0.0f;
        for (Output output : tracks.values()) {
            output.pendingVolume = output.baseVolume(enabled);
            output.mixing = limitMix && output.pendingVolume > 0.0f && output.isPlaying(startingTrack);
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

    /** Volume the last changed track has, as a share of the volume the app gave it. */
    private static volatile float volumeScale = 1.0f;
    private static volatile float sessionGain = 1.0f;

    /** For crossfade, which plays the end of a song on a track of its own. */
    public static float volumeScale() {
        return volumeScale;
    }

    static float volumeScale(float applied, float nativeVolume) {
        return nativeVolume > 0.0f && Float.isFinite(applied) ? applied / nativeVolume : 1.0f;
    }

    /**
     * Applies to all audio of the session. For crossfade, which still plays the end of a song
     * after the gain changed to the one of the next song.
     */
    public static float sessionGain() {
        return sessionGain;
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
        AudioEffect effect;
        boolean postGainUnavailable;
        int effectGainMb;
        float effectMultiplier = 1.0f;
        int standardGainMb;
        int songBoostGainMb;
        boolean gainStepPending;
        int gainRampGeneration;

        void setTrack(AudioTrack track) {
            this.track = track;
            stopped = false;
            postGainUnavailable = false;
            appliedVolume = Float.NaN;
            sessionId = track.getAudioSessionId();
            // Effects do not apply to offloaded playback.
            offloaded = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && track.isOffloadedPlayback();
        }

        float baseVolume(boolean enabled) {
            return enabled ? nativeVolume * volumeScale : nativeVolume;
        }

        boolean isPlaying(@Nullable AudioTrack startingTrack) {
            return !stopped && (track == startingTrack
                    || Objects.requireNonNull(track).getPlayState() == AudioTrack.PLAYSTATE_PLAYING);
        }

        boolean writeVolume() {
            if (CastingPatch.setVolume(track, pendingVolume) != AudioTrack.SUCCESS) return false;
            appliedVolume = pendingVolume;
            SmartLoudnessPatch.volumeScale = volumeScale(appliedVolume, nativeVolume);
            return true;
        }

        void updateGain() {
            volumeScale = 1.0f;
            if (!canAdjust() || track == null || stopped || offloaded || sessionId <= 0) {
                releaseEffect();
                return;
            }

            final float adjustmentDb = compensationDb(target(), loudness, nativeGain, mode);
            final float boostDb = songBoostDb(songBoostPercent());
            songBoostGainMb = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    && !postGainUnavailable && track.getChannelCount() <= 2 ? Math.round(boostDb * 100.0f) : 0;
            // Keep target attenuation with post-gain. Otherwise, use the standard
            // Smart Loudness path, including its combined boost on unsupported sessions.
            final float volumeAdjustmentDb = songBoostGainMb > 0 ? adjustmentDb : adjustmentDb + boostDb;
            volumeScale = dbToLinear(Math.min(0.0f, volumeAdjustmentDb));
            standardGainMb = Math.round(Math.max(0.0f, volumeAdjustmentDb) * 100.0f);
            if (standardGainMb == 0 && songBoostGainMb == 0 && !isPostGain()) {
                releaseEffect();
                return;
            }

            // A session with more than one track cannot raise only one of them.
            for (Output other : tracks.values()) {
                if (other != this && other.sessionId == sessionId) {
                    releaseEffect();
                    return;
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    && (songBoostGainMb > 0 || isPostGain() || postGainUnavailable && boostDb > 0.0f)) {
                final boolean usePostGain = songBoostGainMb > 0;
                final int targetGainMb = usePostGain ? songBoostGainMb : standardGainMb;
                if (isPostGain() != usePostGain || effectGainMb != targetGainMb) scheduleGainStep();
            } else if (!gainStepPending && effectGainMb != standardGainMb) {
                applyEffect(standardGainMb);
            }
        }

        private boolean isPostGain() {
            return effect != null && !(effect instanceof LoudnessEnhancer);
        }

        @RequiresApi(Build.VERSION_CODES.P)
        private void scheduleGainStep() {
            if (gainStepPending) return;
            gainStepPending = true;
            final int generation = gainRampGeneration;
            Utils.runOnMainThreadDelayed(() -> {
                synchronized (SmartLoudnessPatch.class) {
                    if (generation != gainRampGeneration) return;
                    gainStepPending = false;
                    if (!canAdjust() || track == null || stopped) {
                        releaseEffect();
                        applyVolumes(null, null);
                        return;
                    }
                    stepGain();
                }
            }, GAIN_STEP_INTERVAL_MS);
        }

        @RequiresApi(Build.VERSION_CODES.P)
        private void stepGain() {
            final boolean boosting = songBoostGainMb > 0;
            final int target = boosting ? songBoostGainMb : standardGainMb;
            final int next = nextGainMb(effectGainMb, target);
            // Step a larger production gain down before switching effects, so DynamicsProcessing
            // never exceeds the requested song boost. Keep only one effect attached to the session.
            final boolean usePostGain = boosting ? !(effect instanceof LoudnessEnhancer) || next <= target
                    : isPostGain() && next > target;
            final float multiplier = dbToLinear(next / 100.0f);
            if (multiplier > effectMultiplier && !reserveMixHeadroom(multiplier)) {
                applyVolumes(null, null);
                return;
            }
            if (usePostGain ? applyPostGain(next) : applyEffect(next)) {
                if (effectGainMb != target) scheduleGainStep();
            } else if (usePostGain) {
                postGainUnavailable = true;
                updateGain();
            }
            applyVolumes(null, null);
        }

        private boolean reserveMixHeadroom(float multiplier) {
            if (tracks.size() < 2 || !Settings.CROSSFADE_ENABLED.get()) return true;
            final float previousMultiplier = effectMultiplier;
            try {
                effectMultiplier = multiplier;
                prepareVolumes(true, null);
                for (Output output : tracks.values()) {
                    if (output.mixing && !(output.pendingVolume >= output.appliedVolume)
                            && !output.writeVolume()) return false;
                }
                return true;
            } finally {
                effectMultiplier = previousMultiplier;
            }
        }

        private boolean applyEffect(int gainMb) {
            if (gainMb == 0) return clearEffect();
            try {
                if (isPostGain() && !clearEffect()) return false;
                if (effect == null) effect = new LoudnessEnhancer(sessionId);
                if (effect.hasControl()) {
                    ((LoudnessEnhancer) effect).setTargetGain(gainMb);
                    if (effect.setEnabled(true) == AudioEffect.SUCCESS) {
                        effectGainMb = gainMb;
                        sessionGain = effectMultiplier = dbToLinear(gainMb / 100.0f);
                        return true;
                    }
                }
                Logger.printDebug(() -> "Could not apply loudness gain to session: " + sessionId);
            } catch (Exception ex) {
                Logger.printException(() -> "updateGain failure", ex);
            }
            clearEffect();
            return false;
        }

        @RequiresApi(Build.VERSION_CODES.P)
        private boolean applyPostGain(int gainMb) {
            try {
                if (effect instanceof LoudnessEnhancer && !clearEffect()) return false;
                final boolean checkGain = effect == null || gainMb == songBoostGainMb;
                if (effect == null) {
                    DynamicsProcessing.Config config = new DynamicsProcessing.Config.Builder(
                            DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                            Objects.requireNonNull(track).getChannelCount(),
                            false, 0, false, 0, false, 0, true).build();
                    effect = new DynamicsProcessing(0, sessionId, config);
                }
                DynamicsProcessing dynamics = (DynamicsProcessing) effect;
                if (dynamics.hasControl()) {
                    final float gainDb = gainMb / 100.0f;
                    DynamicsProcessing.Limiter limiter = new DynamicsProcessing.Limiter(
                            true, true, 0, 1.0f, 60.0f, 10.0f, LIMITER_THRESHOLD_DB, 0.0f);
                    limiter.setPostGain(gainDb);
                    dynamics.setLimiterAllChannelsTo(limiter);
                    if ((!checkGain || hasExpectedPostGain(dynamics, gainDb))
                            && (dynamics.getEnabled() || dynamics.setEnabled(true) == AudioEffect.SUCCESS)) {
                        effectGainMb = gainMb;
                        sessionGain = effectMultiplier = dbToLinear(gainDb);
                        return true;
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "Song Volume Boost post-gain failure", ex);
            }
            clearEffect();
            return false;
        }

        @RequiresApi(Build.VERSION_CODES.P)
        private static boolean hasExpectedPostGain(DynamicsProcessing dynamics, float gainDb) {
            final int channels = dynamics.getChannelCount();
            if (channels < 1 || channels > 2) return false;
            for (int channel = 0; channel < channels; channel++) {
                DynamicsProcessing.Limiter limiter = dynamics.getLimiterByChannelIndex(channel);
                if (!limiter.isInUse() || !limiter.isEnabled() || limiter.getLinkGroup() != 0
                        || limiter.getThreshold() != LIMITER_THRESHOLD_DB
                        || limiter.getPostGain() != gainDb
                        || dynamics.getInputGainByChannelIndex(channel) != 0.0f) return false;
            }
            return true;
        }

        boolean releaseEffect() {
            gainRampGeneration++;
            gainStepPending = false;
            return clearEffect();
        }

        private boolean clearEffect() {
            if (effect == null) return true;
            try {
                effect.release();
            } catch (Exception ex) {
                Logger.printException(() -> "releaseEffect failure", ex);
                return false;
            }
            effect = null;
            effectGainMb = 0;
            sessionGain = effectMultiplier = 1.0f;
            return true;
        }
    }
}
