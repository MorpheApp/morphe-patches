/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.MediaRouter;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.view.View;
import android.view.ViewTreeObserver;

import java.lang.ref.WeakReference;
import java.util.Locale;
import java.util.stream.Stream;

import app.morphe.extension.music.patches.AdaptiveCrossfadePatch.ExoPlayerAccess;
import app.morphe.extension.music.patches.CrossfadePatch.DelegateAccess;
import app.morphe.extension.music.patches.CrossfadePatch.MedialibPlayerAccess;
import app.morphe.extension.music.patches.CrossfadePatch.PlayerCoordinatorAccess;
import app.morphe.extension.music.patches.casting.CastingPatch;
import app.morphe.extension.music.patches.crossfade.AudioTap;
import app.morphe.extension.music.patches.crossfade.CrossfadeLog;
import app.morphe.extension.music.patches.crossfade.Engine;
import app.morphe.extension.music.patches.crossfade.GaplessTransition;
import app.morphe.extension.music.patches.crossfade.PlaybackStreams;
import app.morphe.extension.music.patches.crossfade.PlayerOverlay;
import app.morphe.extension.music.patches.crossfade.SingleOutput;
import app.morphe.extension.music.patches.crossfade.SkipBridge;
import app.morphe.extension.music.patches.crossfade.StemWarning;
import app.morphe.extension.music.patches.crossfade.TrackLibrary;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.MediaSessionPatch;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.ViewTree;
import app.morphe.extension.shared.utils.ActivityUtils;

/** fades the volume out before a pause and in on a resume, crossfade on or off */
final class PauseFade {
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());

    private PauseFade() {
    }

    private static void logDebug(Logger.LogMessage message) {
        if (CrossfadeLog.enabled()) CrossfadeLog.info(message);
        else Logger.printDebug(message);
    }

    private static void logWarn(Logger.LogMessage message, Exception e) {
        Logger.printInfo(message, e);
    }

    // stoppage reasons named like the app's STOPPAGE_*, only pauses a person asked for fade (or another app taking focus)
    // seeks, player switches, errors and resets pause right away, unplugged headphones pause exoplayer directly
    private static final int STOPPAGE_USER_INTENT = 2;
    private static final int STOPPAGE_AUDIO_FOCUS = 4;
    private static final int STOPPAGE_GENERIC_PAUSE = 19;
    private static final int STOPPAGE_STILL_WATCHING_PROMPT = 43;
    private static final int STOPPAGE_SLEEP_TIMER_END = 44;

    private static final int STATE_BUFFERING = 2;
    private static final int STATE_READY = 3;

    private static boolean pauseFadeOver = false;
    private static volatile boolean pauseFadeVoices = false;
    private static final long MAX_VOICES_FADE_MS = 400;
    private static ExoPlayerAccess pauseFadePlayer = null;
    private static PlayerCoordinatorAccess pauseFadeCoordinator = null;
    private static int pauseFadeReason = 0;
    private static volatile boolean pauseFadeRunning = false;
    private static volatile boolean pauseFadingOut = false;
    private static long pauseFadeStartMs = 0;
    private static float pauseFadeStartLevel = 1.0f;
    private static boolean pauseFadeTurned = false;
    private static int pauseFadeSteps = 0;
    private static long pauseFadeLastStepMs = 0;
    private static long pauseFadeLongestGapMs = 0;
    private static float pauseFadeLargestStep = 0;
    // shorter the quieter its start, so a pause early in a fade in isnt held back by fading near silence
    private static long pauseFadeDurationMs = 0;
    private static final float PAUSE_FADE_AUDIBLE_LEVEL = 0.05f;
    private static final long PAUSE_FADE_END_MARGIN_MS = 300;
    private static final long MIN_PAUSE_FADE_MS = 100;
    private static final long PAUSE_FADE_TICK_MS = 16;
    // stays at zero a bit before the pause goes through so the silence reaches the output, pausing at the last step cuts it off
    private static final long PAUSE_SILENCE_HOLD_MS = 40;
    private static boolean pauseFadeSilenceReached = false;
    private static final long RESUME_RAMP_BACKDATE_MAX_MS = 100;
    private static float pauseFadeLevel = 1.0f;
    private static boolean pauseFadePlayerFaded = false;
    // a resumed player takes a moment to make audio (longer over bluetooth), so hold at zero till the position moves or the ramp ends unheard
    private static boolean pauseFadeWaitingForAudio = false;
    private static long pauseFadeResumePositionMs = 0;
    private static long pauseFadeWaitStartMs = 0;
    private static final long RESUME_AUDIO_STARTED_POSITION_MS = 40;
    private static final long RESUME_AUDIO_WAIT_TIMEOUT_MS = 2000;
    // at startup the app reloads the saved track and plays it without playVideo after a slower cold buffer
    private static final long STARTUP_RESUME_WAIT_TIMEOUT_MS = 8000;
    private static boolean pauseFadeFirstLoad = true;
    private static boolean pauseFadeStartupResume = false;
    private static boolean pauseFadeTrackPlaying = false;
    private static long pauseFadeLastLoadMs = 0;
    private static final long RESUME_AFTER_LOAD_WINDOW_MS = 1000;
    private static final long RESUME_MIN_POSITION_MS = 1000;
    private static final int STATE_ENDED_PLAYER = 4;
    private static boolean noisyReceiverRegistered = false;

    // unplugged headphones and bluetooth disconnects pause exoplayer directly, not through pauseVideo
    private static void registerNoisyReceiver() {
        if (noisyReceiverRegistered) return;
        try {
            Context context = Utils.getContext();
            if (context == null) return;
            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent intent) {
                    if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) {
                        logDebug(() -> "Pause fade: audio becoming noisy, playback paused by the system");
                        pauseFadeTrackPlaying = false;
                    }
                }
            };
            // only the system sends this, no exported flag needed
            context.registerReceiver(receiver, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
            noisyReceiverRegistered = true;
        } catch (Exception e) {
            logWarn(() -> "Pause fade: could not register the noisy receiver", e);
        }
    }

    static boolean isFadeablePauseReason(int reason) {
        return reason == STOPPAGE_USER_INTENT
                || reason == STOPPAGE_AUDIO_FOCUS
                || reason == STOPPAGE_GENERIC_PAUSE
                || reason == STOPPAGE_STILL_WATCHING_PROMPT
                || reason == STOPPAGE_SLEEP_TIMER_END;
    }

    private static long getPauseFadeDurationMs() {
        return Settings.CROSSFADE_PAUSE_FADE_DURATION.get().milliseconds;
    }

    private static void applyPauseFadeVolume(float level) {
        pauseFadeLevel = level;
        boolean onOutput = SingleOutput.setLevel(level);
        ExoPlayerAccess player = pauseFadePlayer;
        PlayerCoordinatorAccess coordinator = pauseFadeCoordinator;
        if (player == null || coordinator == null) return;
        if (!onOutput) {
            player.patch_setVolume(level * coordinator.patch_getVolume());
            pauseFadePlayerFaded = level < 1.0f;
        } else if (pauseFadePlayerFaded) {
            player.patch_setVolume(coordinator.patch_getVolume());
            pauseFadePlayerFaded = false;
        }
    }

    private static void cancelPauseFade(String why) {
        boolean wasRunning = pauseFadeRunning;
        if (!wasRunning && pauseFadeLevel >= 1.0f) return;
        logDebug(() -> "Pause fade: cancel (" + why + ") running=" + wasRunning
                + " out=" + pauseFadingOut + " level=" + pauseFadeLevel);
        pauseFadeRunning = false;
        pauseFadeWaitingForAudio = false;
        pauseFadeStartupResume = false;
        pauseFadeSilenceReached = false;
        pauseFadeVoices = false;
        mainHandler.removeCallbacks(PAUSE_FADE_TICK);
        mainHandler.removeCallbacks(SILENT_PAUSE_WATCH);
        PlayerPause.sendAfterThis();
        try {
            applyPauseFadeVolume(1.0f);
        } catch (Exception e) {
            logWarn(() -> "Pause fade: could not restore volume", e);
        }
        pauseFadePlayer = null;
        pauseFadeCoordinator = null;
    }

    private static void cancelPauseFadeOnMain(String why) {
        if (!pauseFadeRunning && pauseFadeLevel >= 1.0f) return;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            cancelPauseFade(why);
        } else {
            mainHandler.post(() -> cancelPauseFade(why));
        }
    }

    private static void startPauseFade(ExoPlayerAccess player, PlayerCoordinatorAccess coordinator,
                                       boolean fadeOut, int reason) {
        if (player != pauseFadePlayer) {
            // another player starts at the full volume the app gave it
            pauseFadeLevel = 1.0f;
        }
        pauseFadePlayer = player;
        pauseFadeCoordinator = coordinator;
        pauseFadeReason = reason;
        pauseFadingOut = fadeOut;
        pauseFadeStartLevel = fadeOut ? pauseFadeLevel : (pauseFadeRunning ? pauseFadeLevel : 0.0f);
        pauseFadeDurationMs = fadeOut
                ? Math.round(getPauseFadeDurationMs() * pauseFadeStartLevel)
                : getPauseFadeDurationMs();
        pauseFadeStartMs = SystemClock.uptimeMillis();
        pauseFadeSilenceReached = false;
        pauseFadeTurned = false;
        pauseFadeSteps = 0;
        pauseFadeLastStepMs = pauseFadeStartMs;
        pauseFadeLongestGapMs = 0;
        pauseFadeLargestStep = 0;
        mainHandler.removeCallbacks(SILENT_PAUSE_WATCH);

        // reversing a fade out goes on from the audible level, audio is already playing
        pauseFadeWaitingForAudio = !fadeOut && player != null && (!pauseFadeRunning || pauseFadeWaitingForAudio);
        if (pauseFadeWaitingForAudio) {
            // silent before the player starts so the first buffer isnt full volume
            applyPauseFadeVolume(0.0f);
            pauseFadeResumePositionMs = player.patch_getCurrentPosition();
            pauseFadeWaitStartMs = SystemClock.uptimeMillis();
        }

        logDebug(() -> "Pause fade: start " + (fadeOut ? "out" : "in") + " from "
                + pauseFadeStartLevel + " over " + getPauseFadeDurationMs() + "ms, reason " + reason);

        if (!pauseFadeRunning) {
            pauseFadeRunning = true;
            mainHandler.post(PAUSE_FADE_TICK);
        }
    }

    private static boolean turnFadeAround(String why) {
        if (!isFadingOut() || pauseFadeLevel <= 0.0f || pauseFadeLevel >= 1.0f) return false;
        boolean voices = pauseFadeVoices;
        startPauseFade(pauseFadePlayer, pauseFadeCoordinator, false, 0);
        pauseFadeVoices = voices;
        pauseFadeTurned = true;
        pauseFadeDurationMs = Math.round(getPauseFadeDurationMs() * Math.acos(pauseFadeLevel) / (Math.PI / 2.0));
        float level = pauseFadeLevel;
        logDebug(() -> String.format(Locale.US, "Pause fade: turned around at %.2f (%s)", level, why));
        return true;
    }

    private static final Runnable PAUSE_FADE_TICK = new Runnable() {
        @Override
        public void run() {
            if (!pauseFadeRunning) return;
            try {
                long now = SystemClock.uptimeMillis();
                if (pauseFadeWaitingForAudio) {
                    ExoPlayerAccess player = pauseFadePlayer;
                    long position = player == null ? 0 : player.patch_getCurrentPosition();
                    int state = player == null ? -1 : player.patch_getPlaybackState();
                    long waited = now - pauseFadeWaitStartMs;
                    boolean started = state == STATE_READY
                            && position - pauseFadeResumePositionMs >= RESUME_AUDIO_STARTED_POSITION_MS;
                    long timeout = pauseFadeStartupResume
                            ? STARTUP_RESUME_WAIT_TIMEOUT_MS
                            : RESUME_AUDIO_WAIT_TIMEOUT_MS;
                    if (!started && waited < timeout) {
                        // the app can set the volume while starting the player
                        applyPauseFadeVolume(0.0f);
                        mainHandler.postDelayed(this, PAUSE_FADE_TICK_MS);
                        return;
                    }
                    pauseFadeWaitingForAudio = false;

                    if (pauseFadeStartupResume) {
                        pauseFadeStartupResume = false;
                        if (started) pauseFadeTrackPlaying = true;
                        // starting from the beginning isnt a resume and a track loaded paused isnt heard, both get volume back right away
                        if (!started || position < RESUME_MIN_POSITION_MS + RESUME_AUDIO_STARTED_POSITION_MS * 5) {
                            logDebug(() -> "Pause fade: startup load " + (started
                                    ? "starts over at " + position + "ms" : "did not play")
                                    + ", no fade");
                            cancelPauseFade("startup load is not a resume");
                            return;
                        }
                    }
                    // ramp starts where the audio did so it isnt late, the quadratic ramp is still near silent that far in
                    long heardMs = started ? Math.min(RESUME_RAMP_BACKDATE_MAX_MS,
                            Math.max(0, position - pauseFadeResumePositionMs)) : 0;
                    pauseFadeStartMs = now - heardMs;
                    logDebug(() -> "Pause fade: audio started after " + waited + "ms (position "
                            + pauseFadeResumePositionMs + " -> " + position + ", state " + state
                            + (started ? "" : ", timed out") + "), ramping up");
                }

                float t = pauseFadeDurationMs <= 0 ? 1.0f
                        : Math.min(1.0f, (float) (now - pauseFadeStartMs) / pauseFadeDurationMs);
                float start = pauseFadeStartLevel;
                // out is equal power like the default crossfade curve, in is quadratic since equal power rises so steep it sounds like no fade
                float level = pauseFadingOut
                        ? start * (float) Math.cos(t * Math.PI / 2.0)
                        : pauseFadeTurned ? (float) Math.cos(Math.acos(start) * (1.0f - t))
                        : start + (1.0f - start) * t * t;
                if (pauseFadingOut && !pauseFadeSilenceReached) {
                    pauseFadeSteps++;
                    pauseFadeLongestGapMs = Math.max(pauseFadeLongestGapMs, now - pauseFadeLastStepMs);
                    pauseFadeLargestStep = Math.max(pauseFadeLargestStep, pauseFadeLevel - level);
                    pauseFadeLastStepMs = now;
                }
                applyPauseFadeVolume(level);
                if (!pauseFadingOut) {
                    logDebug(() -> String.format(Locale.US, "Pause fade: in t=%.2f level=%.2f", t, level));
                }

                if (t < 1.0f) {
                    mainHandler.postDelayed(this, PAUSE_FADE_TICK_MS);
                    return;
                }

                if (pauseFadingOut && !pauseFadeSilenceReached) {
                    pauseFadeSilenceReached = true;
                    applyPauseFadeVolume(0.0f);
                    mainHandler.postDelayed(this, PAUSE_SILENCE_HOLD_MS);
                    return;
                }
                pauseFadeRunning = false;
                if (pauseFadingOut) {
                    applyPauseFadeVolume(0.0f);
                    finishPause("fade out complete");
                } else {
                    pauseFadeVoices = false;
                    applyPauseFadeVolume(1.0f);
                    pauseFadePlayer = null;
                    pauseFadeCoordinator = null;
                    logDebug(() -> "Pause fade: fade in complete");
                }
            } catch (Exception e) {
                logWarn(() -> "Pause fade: tick failed, pausing now", e);
                pauseFadeRunning = false;
                if (pauseFadingOut) finishPause("tick failed");
            }
        }
    };

    private static void finishPause(String why) {
        int reason = pauseFadeReason;
        logDebug(() -> String.format(Locale.US, "Pause fade: %s, pausing with reason %d, %d steps, %d ms apart at most, "
                + "the largest %.3f", why, reason, pauseFadeSteps, pauseFadeLongestGapMs, pauseFadeLargestStep));
        pauseFadeRunning = false;
        pauseFadeSilenceReached = false;
        mainHandler.removeCallbacks(PAUSE_FADE_TICK);
        pauseFadeTrackPlaying = false;
        pauseFadeOver = true;
        try {
            applyPauseFadeVolume(0.0f);
            AdaptiveCrossfadePatch.onFadedPause(reason);
        } finally {
            pauseFadeOver = false;
            PlayerPause.send();
        }
        watchSilentPause();
    }

    // playback can resume without playVideo

    private static final long SILENT_WATCH_FAST_MS = 50;
    private static final long SILENT_WATCH_SLOW_MS = 250;
    // transient focus losses are mostly short so the watch starts quick
    private static final long SILENT_WATCH_FAST_PERIOD_MS = 30_000;
    private static final long SILENT_WATCH_SLACK_MS = 100;
    private static long silentWatchStartMs = 0;
    private static long silentWatchLastPollMs = 0;
    private static long silentWatchLastPositionMs = -1;
    private static int silentWatchAdvances = 0;

    private static void watchSilentPause() {
        mainHandler.removeCallbacks(SILENT_PAUSE_WATCH);
        if (pauseFadePlayer == null) return;
        silentWatchStartMs = SystemClock.uptimeMillis();
        silentWatchLastPollMs = silentWatchStartMs;
        silentWatchLastPositionMs = -1;
        silentWatchAdvances = 0;
        mainHandler.postDelayed(SILENT_PAUSE_WATCH, SILENT_WATCH_FAST_MS);
    }

    private static final Runnable SILENT_PAUSE_WATCH = new Runnable() {
        @Override
        public void run() {
            ExoPlayerAccess player = pauseFadePlayer;
            if (player == null || pauseFadeRunning || pauseFadeLevel > 0.0f) return;
            try {
                long now = SystemClock.uptimeMillis();
                long position = player.patch_getCurrentPosition();
                int state = player.patch_getPlaybackState();
                long lastPosition = silentWatchLastPositionMs;
                long elapsed = now - silentWatchLastPollMs;
                silentWatchLastPositionMs = position;
                silentWatchLastPollMs = now;

                // two polls in a row moving with the clock means playing, not a seek
                boolean moving = lastPosition >= 0 && state == STATE_READY && position > lastPosition
                        && position - lastPosition <= elapsed + SILENT_WATCH_SLACK_MS;
                silentWatchAdvances = moving ? silentWatchAdvances + 1 : 0;
                if (silentWatchAdvances >= 2) {
                    resumedWithoutPlayVideo(player);
                    return;
                }
                mainHandler.postDelayed(this, now - silentWatchStartMs < SILENT_WATCH_FAST_PERIOD_MS
                        ? SILENT_WATCH_FAST_MS : SILENT_WATCH_SLOW_MS);
            } catch (Exception e) {
                logWarn(() -> "Pause fade: silent pause watch failed", e);
                cancelPauseFade("silent pause watch failed");
            }
        }
    };

    private static void resumedWithoutPlayVideo(ExoPlayerAccess player) {
        pauseFadeTrackPlaying = true;
        if (!Settings.CROSSFADE_RESUME_FADE.get() || transitionOutOfReach() || AdaptiveCrossfadePatch.isAudioRoutedToCast()) {
            if (!turnFadeAround("resumed without playVideo")) cancelPauseFade("resumed without playVideo");
            return;
        }
        logDebug(() -> "Pause fade: playback resumed without playVideo, fading in");
        startPauseFade(player, pauseFadeCoordinator, false, 0);
        pauseFadeWaitingForAudio = false;
        pauseFadeStartMs = SystemClock.uptimeMillis();
    }

    private static boolean startFadeOut(Object atadInstance, int reason) {
        if (!Settings.CROSSFADE_PAUSE_FADE.get()) return false;
        if (!isFadeablePauseReason(reason)) return false;
        // fade runs on the main thread
        if (Looper.myLooper() != Looper.getMainLooper()) return false;
        if (AdaptiveCrossfadePatch.isAudioRoutedToCast()) return false;

        if (pauseFadeRunning && pauseFadingOut) {
            // second pause while the first one fades
            pauseFadeReason = reason;
            return true;
        }

        if (SingleOutput.voicesAlone()) {
            if (pauseFadeLevel <= 0.0f) return false;
            startPauseFade(null, null, true, reason);
            pauseFadeVoices = true;
            pauseFadeDurationMs = Math.min(pauseFadeDurationMs, MAX_VOICES_FADE_MS);
            return true;
        }

        PlayerCoordinatorAccess coordinator = AdaptiveCrossfadePatch.coordinatorOf(atadInstance, false);
        ExoPlayerAccess player = AdaptiveCrossfadePatch.exoPlayerOf(coordinator);
        if (player == null) return false;
        if (transitionOutOfReach()) return false;

        if (player == pauseFadePlayer && pauseFadeRunning && !pauseFadingOut
                && (pauseFadeWaitingForAudio || pauseFadeLevel < PAUSE_FADE_AUDIBLE_LEVEL)) {
            // paused before the resumed audio was heard or right as the fade in began, still near silent so pause right away
            float level = pauseFadeLevel;
            logDebug(() -> "Pause fade: pause at level " + level + ", near silent, pausing at once");
            pauseFadeRunning = false;
            pauseFadeWaitingForAudio = false;
            mainHandler.removeCallbacks(PAUSE_FADE_TICK);
            applyPauseFadeVolume(0.0f);
            watchSilentPause();
            return false;
        }

        int state = player.patch_getPlaybackState();
        if (state != STATE_READY && state != STATE_BUFFERING) return false;
        // nothing to fade, like a pause the app repeats after the faded one
        if (player == pauseFadePlayer && pauseFadeLevel <= 0.0f && !pauseFadeRunning) return false;
        // crossfade's skip to the next song is on its way and replaces the pause
        if (AdaptiveCrossfadePatch.isEndSkipOnItsWay()) return false;

        // fade ends before the song does, a song ending during the fade goes on to the next which drops the held pause
        long maxFadeMs = Long.MAX_VALUE;
        long duration = GaplessTransition.endsAtMs(player.patch_getDuration());
        if (duration > 0) {
            long remaining = (long) ((duration - player.patch_getCurrentPosition())
                    / Math.max(0.1f, player.patch_getPlaybackSpeed()));
            maxFadeMs = remaining - PAUSE_FADE_END_MARGIN_MS;
            if (maxFadeMs < MIN_PAUSE_FADE_MS) {
                logDebug(() -> "Pause fade: only " + remaining + "ms of the song left, pausing at once");
                return false;
            }
        }

        startPauseFade(player, coordinator, true, reason);
        pauseFadeVoices = false;
        if (pauseFadeDurationMs > maxFadeMs) {
            long shortened = maxFadeMs;
            logDebug(() -> "Pause fade: shortened to " + shortened + "ms to end before the song");
            pauseFadeDurationMs = maxFadeMs;
        }
        SingleOutput.playsOn();
        return true;
    }

    private static boolean transitionOutOfReach() {
        return !SingleOutput.plays() && SkipBridge.audible();
    }

    static boolean fadesPause(Object atadInstance, int reason) {
        try {
            if (startFadeOut(atadInstance, reason)) return true;
        } catch (Exception e) {
            logWarn(() -> "Pause fade: could not start, pausing now", e);
        }
        if (isFadingOut()) {
            // app paused already, whatever comes now like a seek finds the player paused
            finishPause("unfaded pause, reason " + reason);
        } else if (pauseFadeRunning) {
            // unfaded pause like a seek replaces a running fade
            cancelPauseFade("unfaded pause, reason " + reason);
        }

        // seeks pause internally too but dont stop playback
        if (isFadeablePauseReason(reason)) {
            pauseFadeTrackPlaying = false;
        }

        return false;
    }

    static boolean isPauseFaded() {
        return pauseFadeOver;
    }

    static boolean isFadingOut() {
        return pauseFadeRunning && pauseFadingOut;
    }

    static boolean isVoiceFadingOut() {
        return pauseFadeVoices && isFadingOut();
    }

    static boolean holdsPlayer(Object player) {
        return isFadingOut() && !pauseFadeVoices && player == pauseFadePlayer;
    }

    static void onPlayerPlays(Object player) {
        if (holdsPlayer(player)) resumedWithoutPlayVideo(pauseFadePlayer);
    }

    static boolean onServicePause(int reason) {
        if (pauseFadeOver) return false;
        return isFadingOut() || SingleOutput.voicesAlone() && fadesPause(null, reason);
    }

    static void onVoicesPlay() {
        if (!pauseFadeVoices || pauseFadeRunning && !pauseFadingOut) return;
        if (!Settings.CROSSFADE_RESUME_FADE.get()) {
            if (!turnFadeAround("the voices play")) cancelPauseFade("the voices play");
            return;
        }
        startPauseFade(null, null, false, 0);
    }

    static void onSeek() {
        if (isFadingOut()) finishPause("a seek");
    }

    static boolean isActive() {
        return pauseFadeRunning || pauseFadeLevel < 1.0f;
    }

    static boolean isLoadedWithin(long ms) {
        return SystemClock.uptimeMillis() - pauseFadeLastLoadMs < ms;
    }

    static void onStopVideo(int reason) {
        if (!pauseFadeVoices) cancelPauseFadeOnMain("stopVideo(" + reason + ")");
        // a skip stops the track with a director reset but playback goes on
        if (reason != AdaptiveCrossfadePatch.REASON_DIRECTOR_RESET) pauseFadeTrackPlaying = false;
    }

    static void onPlayNext() {
        cancelPauseFadeOnMain("playNext");
    }

    static void onLoadVideo(Object atadInstance) {
        pauseFadeLastLoadMs = SystemClock.uptimeMillis();
        if (!pauseFadeVoices) cancelPauseFadeOnMain("loadVideo");
        if (!pauseFadeFirstLoad) return;
        pauseFadeFirstLoad = false;
        if (Settings.CROSSFADE_RESUME_FADE.get()) {
            mainHandler.post(() -> startStartupResumeFade(atadInstance));
        }
    }

    // fades in on every resume, except when a crossfade brings in the next track, a new track starts, a track restarts or playback already runs
    static void onPlayVideo(Object atadInstance) {
        if (Looper.myLooper() != Looper.getMainLooper()) return;

        boolean wasPlaying = pauseFadeTrackPlaying;
        pauseFadeTrackPlaying = true;

        if (pauseFadeVoices) {
            onVoicesPlay();
            return;
        }

        if (!Settings.CROSSFADE_RESUME_FADE.get()) {
            if (!turnFadeAround("play")) cancelPauseFade("play");
            PlayerPause.awaitPlay();
            return;
        }
        registerNoisyReceiver();

        if (pauseFadeRunning && pauseFadeStartupResume) {
            // startup resume already waits for this track to be heard
            logDebug(() -> "Pause fade: play during the startup resume, still waiting for audio");
            return;
        }

        // play pressed while a pause fades out, fade back up from the current level
        boolean reversingFadeOut = pauseFadeRunning && pauseFadingOut;

        PlayerCoordinatorAccess coordinator = AdaptiveCrossfadePatch.coordinatorOf(atadInstance, false);
        ExoPlayerAccess player = AdaptiveCrossfadePatch.exoPlayerOf(coordinator);

        String skipReason = null;
        if (player == null) {
            skipReason = "no ExoPlayer";
        } else if (transitionOutOfReach()) {
            skipReason = "crossfade in progress";
        } else if (AdaptiveCrossfadePatch.isAudioRoutedToCast()) {
            skipReason = "casting";
        } else if (!reversingFadeOut) {
            long position = player.patch_getCurrentPosition();
            if (wasPlaying) {
                skipReason = "already playing";
            } else if (SystemClock.uptimeMillis() - pauseFadeLastLoadMs < RESUME_AFTER_LOAD_WINDOW_MS) {
                skipReason = "new track loaded";
            } else if (position < RESUME_MIN_POSITION_MS
                    || player.patch_getPlaybackState() == STATE_ENDED_PLAYER) {
                skipReason = "track starts over at " + position + "ms";
            }
        }

        if (skipReason == null) {
            startPauseFade(player, coordinator, false, 0);
            PlayerPause.awaitPlay();
        } else {
            String reasonFinal = skipReason;
            logDebug(() -> "Pause fade: no resume fade (" + reasonFinal + ")");
            cancelPauseFade("play");
            PlayerPause.awaitPlay();
        }
    }

    // at startup the app resumes the saved track without playVideo, fade it in like any resume
    private static void startStartupResumeFade(Object atadInstance) {
        try {
            if (!Settings.CROSSFADE_RESUME_FADE.get() || transitionOutOfReach() || AdaptiveCrossfadePatch.isAudioRoutedToCast()) {
                return;
            }
            PlayerCoordinatorAccess coordinator = AdaptiveCrossfadePatch.coordinatorOf(atadInstance, false);
            ExoPlayerAccess player = AdaptiveCrossfadePatch.exoPlayerOf(coordinator);
            if (player == null) return;

            logDebug(() -> "Pause fade: first load since startup, fading in if it resumes");
            registerNoisyReceiver();
            pauseFadeStartupResume = true;
            startPauseFade(player, coordinator, false, 0);
        } catch (Exception e) {
            logWarn(() -> "Pause fade: startup resume failed", e);
            cancelPauseFade("startup resume failed");
        }
    }
}

/**
 * the app's own player plays both songs of a crossfade, the outgoing's end plays on beside it
 * see GaplessTransition for song ends and SkipBridge for skips and seeks
 */
@SuppressWarnings("unused")
public class AdaptiveCrossfadePatch {

    public interface ExoPlayerAccess extends CrossfadePatch.ExoPlayerAccess {
        float patch_getPlaybackSpeed();
        float patch_getPlaybackPitch();
    }

    private static void logDebug(Logger.LogMessage msg) {
        CrossfadeLog.info(msg);
    }

    private static void logWarn(Logger.LogMessage msg, Exception e) {
        if (CrossfadeLog.enabled()) CrossfadeLog.warn(msg.buildMessageString(), e);
    }

    private static void logError(Logger.LogMessage msg) {
        CrossfadeLog.error(msg.buildMessageString(), new IllegalStateException());
    }

    private static void logError(Logger.LogMessage msg, Exception e) {
        CrossfadeLog.error(msg.buildMessageString(), e);
    }

    // changing the setting restarts the app so it is read once
    // not final so unit tests can turn crossfade on, nothing else assigns it
    @SuppressWarnings("FieldMayBeFinal")
    private static boolean CROSSFADE_ENABLED = Engine.ENABLED;
    @SuppressWarnings("FieldMayBeFinal")
    private static boolean CHOSEN = Engine.CHOSEN;

    static final int REASON_DIRECTOR_RESET = 5;
    // a dismissal stops playback with the same stopVideo(5) as a skip and on 9.x arrives async
    // it empties the queue so a real skip cant follow this fast
    private static final long DISMISS_WINDOW_MS = 1500;
    private static volatile long dismissWindowUntilMs = 0;
    // account change stops the song with the same stopVideo(5) as a skip and nothing loads after, no skip bridge till the next load
    private static volatile boolean accountChanged;
    private static final long END_SKIP_WINDOW_MS = 2_000;
    // stop this close to the end is the song's own end, not a skip
    private static final long SONG_END_MS = 500;
    private static final long MONITOR_POLL_MS = 100;
    private static final long EVENT_DEDUP_WINDOW_MS = 100;

    private static final Handler mainHandler = new Handler(Looper.getMainLooper());

    private static volatile boolean isCrossfadePaused;
    private static volatile boolean playerIsPlaying = true;
    // paused other than by the app itself, which also pauses to seek or skip
    private static volatile boolean pausedOnPurpose;
    private static volatile boolean sleepTimerEndOfTrack;
    private static volatile boolean repeatSingleActive;
    private static volatile boolean repeatQueueActive;
    private static volatile long endSkipUntilMs;
    private static long lastPauseEventMs;
    private static long lastPlayEventMs;
    private static WeakReference<Object> medialibPlayerRef = new WeakReference<>(null);

    // one audio session for every player so eq apps cover both sides of a transition
    private static int sharedAudioSession;

    /** Injection point. */
    public static int audioSessionId(android.media.AudioManager audioManager) {
        if (!CROSSFADE_ENABLED) return audioManager.generateAudioSessionId();
        synchronized (AdaptiveCrossfadePatch.class) {
            if (sharedAudioSession <= 0) {
                sharedAudioSession = audioManager.generateAudioSessionId();
                logDebug(() -> "shared audio session " + sharedAudioSession);
            }
            return sharedAudioSession;
        }
    }

    /** Injection point. */
    public static boolean keepAudioSession(int sessionId) {
        return sessionId > 0 && sessionId == sharedAudioSession;
    }

    /** Injection point. */
    public static void onBeforeStopVideo(Object medialibPlayer, int reason) {
        if (!CHOSEN) return;
        PauseFade.onStopVideo(reason);
        if (!CROSSFADE_ENABLED) return;
        SkipBridge.onStopWhilePaused();

        // crossfading here would keep the old track playing (#1671), the window expires by time to cover every stop of the dismissal
        if (SystemClock.uptimeMillis() < dismissWindowUntilMs) {
            logDebug(() -> "stopVideo(" + reason + "): within dismiss window, no crossfade");
            return;
        }
        if (isAudioRoutedToCast()) {
            logDebug(() -> "stopVideo(" + reason + "): skip, audio routed to cast/mirror (#1549)");
            return;
        }

        medialibPlayerRef = new WeakReference<>(medialibPlayer);
        tryAttachLongPressHandler();

        if (reason != REASON_DIRECTOR_RESET) return;

        // natural end's player stops its song to move on, the screen keeps showing it
        PlayerOverlay.beforeMoveOn(VideoInformation.getVideoId());

        if (isCrossfadePaused) {
            logDebug(() -> "stopVideo(5): skip, crossfade paused");
            return;
        }
        if (isFromTaskRemoval()) {
            logDebug(() -> "stopVideo(5): skip, triggered by onTaskRemoved (activity killed)");
            return;
        }

        try {
            if (playsElsewhere()) {
                logDebug(() -> "stopVideo(5): the song played outside ExoPlayer, nothing of it to fade");
                return;
            }
            PlayerCoordinatorAccess coordinator = getCoordinator(true);
            if (coordinator == null) return;
            ExoPlayerAccess player = (ExoPlayerAccess) coordinator.patch_getExoPlayer();

            long pos = player.patch_getCurrentPosition();
            long duration = player.patch_getDuration();
            boolean isAutoAdvance = isSongEnd(pos, duration);
            logDebug(() -> "stopVideo(5): pos=" + pos + "ms dur=" + duration
                    + "ms -> " + (isAutoAdvance ? "song end" : "skip"));

            // GaplessTransition crossfades song ends itself
            if (isAutoAdvance || !Settings.CROSSFADE_ON_SKIP.get()) return;
            bridgeSkip();
        } catch (Exception e) {
            logError(() -> "onBeforeStopVideo error", e);
        }
    }

    static boolean isSongEnd(long positionMs, long durationMs) {
        return durationMs > 0 && durationMs - positionMs < SONG_END_MS;
    }

    public static void onBeforePlayNext() {
        if (!CHOSEN) return;
        PauseFade.onPlayNext();
        if (!CROSSFADE_ENABLED) return;
        if (isAudioRoutedToCast()) {
            logDebug(() -> "playNext: skip, audio routed to cast/mirror (#1549)");
            return;
        }
        bridgeSkip();
        tryAttachLongPressHandler();
    }

    private static void bridgeSkip() {
        float[] level = playerLevel();
        SkipBridge.onSkip(skipBridgeAllowed(), level[0], level[1]);
    }

    private static boolean skipBridgeAllowed() {
        // end's own skip crossfades like the song end would
        if (SystemClock.uptimeMillis() < endSkipUntilMs) return endSkipAllowed();
        return Settings.CROSSFADE_ON_SKIP.get() && crossfadeAllowed();
    }

    public static boolean endSkipAllowed() {
        return Settings.CROSSFADE_ON_AUTO_ADVANCE.get() && !repeatSingleActive
                && !LoopVideoPatch.isLoopActive() && crossfadeAllowed();
    }

    private static boolean crossfadeAllowed() {
        return !isCrossfadePaused && SystemClock.uptimeMillis() >= skipWithoutCrossfadeUntilMs && !sleepTimerEndOfTrack && !isAudioRoutedToCast()
                && SystemClock.uptimeMillis() >= dismissWindowUntilMs && !accountChanged;
    }

    public static boolean endSkip() {
        endSkipUntilMs = SystemClock.uptimeMillis() + END_SKIP_WINDOW_MS;
        // not a media key, that goes to whatever app played last
        if (MediaSessionPatch.skipToNext()) return true;
        endSkipUntilMs = 0;
        return false;
    }

    // app seeks on its own right after a load to restore a position
    private static final long SEEK_AFTER_LOAD_GUARD_MS = 1_500;
    // short jump barely changes the sound, so a quick fade that doesnt phase
    private static final long SEEK_SMALL_JUMP_MS = 1_500;
    private static final long SEEK_SMALL_JUMP_FADE_MS = 150;

    public static void crossfadeSeek(long fromMs, long targetMs) {
        if (!CROSSFADE_ENABLED || !Settings.CROSSFADE_ON_SEEK.get()) return;
        String cuts = isCrossfadePaused ? "the crossfade is paused"
                : isPausedOnPurpose() ? "the song is paused"
                : PauseFade.isActive() ? "a pause or resume fades"
                : isJustLoaded() ? "the song just loaded"
                : isAudioRoutedToCast() ? "casting" : null;
        if (cuts != null) {
            logDebug(() -> "seek from " + fromMs + " to " + targetMs + " ms cuts: " + cuts);
            return;
        }
        long fadeMs = seekFadeMs(fromMs, LoopVideoPatch.clampSeekPosition(targetMs));
        logDebug(() -> "seek from " + fromMs + " to " + targetMs + " ms, crossfades over " + fadeMs + " ms");
        float[] level = playerLevel();
        SkipBridge.onSeek(fadeMs / 1000.0, level[0], level[1]);
    }

    public static boolean isPausedOnPurpose() {
        if (pausedOnPurpose && AudioTap.playingDeck() != null) pausedOnPurpose = false;
        return pausedOnPurpose;
    }

    public static boolean isJustLoaded() {
        return PauseFade.isLoadedWithin(SEEK_AFTER_LOAD_GUARD_MS) && AudioTap.playingDeck() == null;
    }

    static long seekFadeMs(long fromMs, long targetMs) {
        long fadeMs = Settings.CROSSFADE_SEEK_DURATION.get().milliseconds;
        return Math.abs(targetMs - fromMs) < SEEK_SMALL_JUMP_MS ? Math.min(SEEK_SMALL_JUMP_FADE_MS, fadeMs) : fadeMs;
    }

    public static float[] playerLevel() {
        float[] level = {1f, 1f};
        try {
            PlayerCoordinatorAccess coordinator = getCoordinator(false);
            if (coordinator != null) {
                // smart loudness lowers the track, the player doesnt know
                level[0] = coordinator.patch_getVolume() * SmartLoudnessPatch.volumeScale();
                level[1] = ((ExoPlayerAccess) coordinator.patch_getExoPlayer()).patch_getPlaybackSpeed();
            }
        } catch (Exception e) {
            logDebug(() -> "no player level, " + e.getMessage());
        }
        return level;
    }

    public static float playerPitch() {
        try {
            PlayerCoordinatorAccess coordinator = getCoordinator(false);
            if (coordinator != null) return ((ExoPlayerAccess) coordinator.patch_getExoPlayer()).patch_getPlaybackPitch();
        } catch (Exception e) {
            logDebug(() -> "no player pitch, " + e.getMessage());
        }
        return 1f;
    }

    // skips arent tied to a call so the request expires instead of waiting forever
    private static volatile long skipWithoutCrossfadeUntilMs;
    private static final long SKIP_WITHOUT_CROSSFADE_WINDOW_MS = 3000;

    // next skip within a few secs cuts straight to the next track, for skips the person didnt ask to hear like SoundProof skipping an ai artist
    public static void skipNextWithoutCrossfade() {
        if (!CROSSFADE_ENABLED) return;
        skipWithoutCrossfadeUntilMs = SystemClock.uptimeMillis() + SKIP_WITHOUT_CROSSFADE_WINDOW_MS;
        logDebug(() -> "Skip without crossfade requested");
    }

    public static boolean movesOnByItself() {
        long now = SystemClock.uptimeMillis();
        return now < endSkipUntilMs || now < skipWithoutCrossfadeUntilMs;
    }

    private static boolean isFromTaskRemoval() {
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
            if ("onTaskRemoved".equals(frame.getMethodName())) return true;
        }
        return false;
    }

    private static PlayerCoordinatorAccess getCoordinator(boolean log) {
        return coordinatorOf(medialibPlayerRef.get(), log);
    }

    static PlayerCoordinatorAccess coordinatorOf(Object medialibPlayer, boolean log) {
        if (!(medialibPlayer instanceof MedialibPlayerAccess)) return null;
        Object chain = innermostPlayer(medialibPlayer);
        if (chain instanceof PlayerCoordinatorAccess coordinator) {
            return coordinator;
        }
        if (log) {
            Object innermost = chain;
            logError(() -> "Innermost class is not a PlayerCoordinatorAccess: "
                    + (innermost == null ? null : innermost.getClass().getName()));
        }
        return null;
    }

    private static Object innermostPlayer(Object medialibPlayer) {
        if (!(medialibPlayer instanceof MedialibPlayerAccess access)) return null;
        Object chain = access.patch_getPlayerChain();
        while (chain instanceof DelegateAccess decorator) {
            Object delegate = decorator.patch_getDelegate();
            if (delegate == null || delegate == chain) break;
            chain = delegate;
        }
        return chain;
    }

    // the app falls back to android's MediaPlayer for songs whose streams it cant play, nothing of that is heard or shaped here
    public static boolean playsElsewhere() {
        return playsElsewhere(medialibPlayerRef.get());
    }

    static boolean playsElsewhere(Object medialibPlayer) {
        Object player = innermostPlayer(medialibPlayer);
        return player != null && !(player instanceof PlayerCoordinatorAccess) && !(player instanceof DelegateAccess);
    }

    static ExoPlayerAccess exoPlayerOf(PlayerCoordinatorAccess coordinator) {
        return coordinator != null && coordinator.patch_getExoPlayer() instanceof ExoPlayerAccess player ? player : null;
    }

    static boolean isEndSkipOnItsWay() {
        return SystemClock.uptimeMillis() < endSkipUntilMs;
    }

    /** Injection point. */
    public static void onSleepTimerStateChanged(Object state) {
        boolean endOfTrack = state instanceof Enum<?> e && "ACTIVE_END_OF_TRACK".equals(e.name());
        if (endOfTrack != sleepTimerEndOfTrack) {
            sleepTimerEndOfTrack = endOfTrack;
            logDebug(() -> "onSleepTimerStateChanged: endOfTrack=" + endOfTrack);
        }
    }

    /** Injection point. */
    public static void onLoopStateChanged(Object loopState) {
        if (!(loopState instanceof Enum<?> state)) return;

        final boolean single, queue;
        switch (state.name()) {
            case "LOOP_ONE" -> { single = true; queue = false; }
            case "LOOP_ALL" -> { single = false; queue = true; }
            case "LOOP_OFF", "LOOP_DISABLED" -> { single = false; queue = false; }
            default -> { return; }
        }
        if (single != repeatSingleActive || queue != repeatQueueActive) {
            repeatSingleActive = single;
            repeatQueueActive = queue;
            logDebug(() -> "onLoopStateChanged: " + state.name());
            if (CROSSFADE_ENABLED) TrackLibrary.repeatChanged();
        }
    }

    public static boolean repeatsSong() {
        return repeatSingleActive;
    }

    public static boolean repeatsQueue() {
        return repeatQueueActive;
    }

    /** Injection point. */
    public static void onBeforeLoadVideo(Object medialibPlayer) {
        if (!CHOSEN) return;
        PauseFade.onLoadVideo(medialibPlayer);
        accountChanged = false;
        // a car or headset can start a song without the app screen and without a play call
        if (!isCrossfadePaused) startMonitor();
    }

    /** Injection point. */
    public static void onBeforePauseVideo(Object medialibPlayer, int reason) {
        if (!CHOSEN) return;
        if (!PauseFade.fadesPause(medialibPlayer, reason)) pauses(reason);
    }

    static void onFadedPause(int reason) {
        onServicePause(true, reason);
        pauses(reason);
    }

    private static void pauses(int reason) {
        if (PauseFade.isFadeablePauseReason(reason)) pausedOnPurpose = true;
        // seek's own pause, its crossfade has what it needs
        else if (SkipBridge.seeking()) return;
        onPauseVideo();
    }

    static void logPauseError(Exception e) {
        logError(() -> "Pause fade: could not hold the player's pause", e);
    }

    public static boolean pauseFadesOut() {
        return PauseFade.isFadingOut();
    }

    public static boolean voiceFadesOut() {
        return PauseFade.isVoiceFadingOut();
    }

    public static void onOutputPlays() {
        PauseFade.onVoicesPlay();
    }

    public static void onUserSeek() {
        PauseFade.onSeek();
    }

    private static void onPauseVideo() {
        if (!CROSSFADE_ENABLED) return;

        boolean wasPlaying = playerIsPlaying;
        playerIsPlaying = false;
        long now = System.currentTimeMillis();
        if (now - lastPauseEventMs < EVENT_DEDUP_WINDOW_MS) return;
        lastPauseEventMs = now;
        logDebug(() -> "onPauseVideo");

        boolean bridge = wasPlaying && !PauseFade.isPauseFaded() && skipBridgeAllowed();
        float[] level = bridge ? playerLevel() : new float[]{1f, 1f};
        SkipBridge.onPause(wasPlaying, bridge, level[0], level[1]);
    }

    /** Injection point. */
    public static void onPlayVideo(Object medialibPlayer) {
        if (!CHOSEN) return;
        pausedOnPurpose = false;
        PauseFade.onPlayVideo(medialibPlayer);
        if (!CROSSFADE_ENABLED) return;

        playerIsPlaying = true;
        // transition held by the user's pause plays on with the player
        SkipBridge.onPlay();
        long now = System.currentTimeMillis();
        if (now - lastPlayEventMs < EVENT_DEDUP_WINDOW_MS) return;
        lastPlayEventMs = now;
        logDebug(() -> "onPlayVideo");

        medialibPlayerRef = new WeakReference<>(medialibPlayer);
        startMonitor();
    }

    /**
     * Injection point.
     * <p>
     * also between two songs where pauseVideo isnt called, only what the crossfade plays on the output pauses here
     */
    public static void onServicePause(boolean hasPlayer, int reason) {
        if (!hasPlayer || !CROSSFADE_ENABLED) return;
        try {
            if (PauseFade.onServicePause(reason)) return;
            SkipBridge.onServicePause(reason);
        } catch (Exception e) {
            logDebug(() -> "onServicePause: " + e.getMessage());
        }
    }

    public static void onServicePlay(boolean hasPlayer) {
        if (!hasPlayer || !CROSSFADE_ENABLED) return;
        try {
            PauseFade.onVoicesPlay();
            SkipBridge.onPlay();
        } catch (Exception e) {
            logDebug(() -> "onServicePlay: " + e.getMessage());
        }
    }

    /** Injection point. */
    public static void onQueueDismissed() {
        if (!CROSSFADE_ENABLED) return;
        dismissWindowUntilMs = SystemClock.uptimeMillis() + DISMISS_WINDOW_MS;
        logDebug(() -> "onQueueDismissed, crossfade suppressed for the dismiss stop");
    }

    /** Injection point. */
    public static void onAccountChange() {
        if (!CROSSFADE_ENABLED) return;
        accountChanged = true;
        mainHandler.post(() -> {
            logDebug(() -> "account changed, skip bridges stop until the next load");
            SkipBridge.onAccountChange();
            GaplessTransition.idle("the account changed");
        });
    }

    /**
     * Injection point.
     * <p>
     * playback goes on in the foreground service so the monitor and a running crossfade keep going (#1311, #1442)
     */
    public static void onActivityStop() {
        if (!CROSSFADE_ENABLED) return;
        Engine.onActivityStop();
    }

    /** Injection point. */
    public static void onActivityStart() {
        if (!CROSSFADE_ENABLED) {
            if (Settings.CROSSFADE_ENABLED.get()) Logger.printInfo(() -> "Crossfade: " + Engine.describe());
            return;
        }
        // pausing is per session and the process isnt always killed on swipe
        isCrossfadePaused = false;

        // a recreated activity has no handler otherwise till another hook runs
        tryAttachLongPressHandler();
        logSettingsOnce();
        Engine.prewarm();
        StemWarning.onActivityStart();
        TrackLibrary.start();

        startMonitor();
    }

    private static boolean settingsLogged;

    // so a silent session can be explained
    private static void logSettingsOnce() {
        if (settingsLogged) return;
        settingsLogged = true;
        String line = "crossfade on, " + Engine.describe() + ", skip intros " + Settings.CROSSFADE_SKIP_INTROS.get() + ", beat match " + Settings.CROSSFADE_BEAT_MATCH.get() + ", on auto-advance "
                + Settings.CROSSFADE_ON_AUTO_ADVANCE.get() + ", on skip " + Settings.CROSSFADE_ON_SKIP.get()
                + ", SABR stream " + PlaybackStreams.playingIsSabr()
                + ", debug log " + CrossfadeLog.enabled();
        CrossfadeLog.info(line);
    }

    private static String monitorWait;

    private static void monitorWaits(String reason) {
        if (reason.equals(monitorWait)) return;
        monitorWait = reason;
        CrossfadeLog.info("monitor: " + reason);
    }

    private static final Runnable MONITOR = new Runnable() {
        @Override
        public void run() {
            if (isCrossfadePaused || !Settings.CROSSFADE_ON_AUTO_ADVANCE.get()) {
                monitorWaits("stopped, paused=" + isCrossfadePaused);
                GaplessTransition.idle("transitions stopped");
                return;
            }
            // keeps polling so it resumes once casting stops (#1549) or the end of song sleep timer is cleared
            boolean cast = isAudioRoutedToCast();
            boolean loop = LoopVideoPatch.isLoopActive();
            if (cast || sleepTimerEndOfTrack || loop) {
                String reason = "held: cast=" + cast + " sleepTimer=" + sleepTimerEndOfTrack + " loop=" + loop;
                GaplessTransition.idle(reason);
                monitorWaits(reason);
            } else {
                GaplessTransition.tick();
                monitorWaits("watching");
            }
            mainHandler.postDelayed(this, MONITOR_POLL_MS);
        }
    };

    private static void startMonitor() {
        stopMonitor();
        if (!CROSSFADE_ENABLED || !Settings.CROSSFADE_ON_AUTO_ADVANCE.get()) return;
        monitorWait = null;
        mainHandler.postDelayed(MONITOR, MONITOR_POLL_MS);
    }

    private static void stopMonitor() {
        mainHandler.removeCallbacks(MONITOR);
    }

    private static boolean castDisclaimerBypass = false;

    /** Injection point. */
    public static boolean onCastButtonClick(View castButton) {
        if (castDisclaimerBypass) return false;
        try {
            if (!CROSSFADE_ENABLED || isCrossfadePaused || !Settings.CROSSFADE_CAST_DISCLAIMER.get()) {
                return false;
            }
            // running cast opens its controller, no warning needed
            if (isAudioRoutedToCast()) return false;
            // casting patch shows its speaker sheet first and its google cast entry clicks again, the disclaimer waits for that click
            if (CastingPatch.showsSpeakerSheetOnClick()) return false;

            Activity activity = Utils.findActivity(castButton.getContext());
            if (!ActivityUtils.isActive(activity)) return false;

            showCastDisclaimer(activity, castButton, CastingPatch.isOpeningCastDialog());
            return true;
        } catch (Exception e) {
            logWarn(() -> "Cast disclaimer: could not show", e);
            return false;
        }
    }

    // fromSpeakerSheet means the click came from the google cast entry of the speaker sheet, clicking the plain way would show that sheet again
    static void continueToCastDialog(View castButton, boolean fromSpeakerSheet) {
        castDisclaimerBypass = true;
        try {
            if (fromSpeakerSheet) {
                CastingPatch.openCastDialog(castButton);
            } else {
                castButton.performClick();
            }
        } finally {
            castDisclaimerBypass = false;
        }
    }

    private static void showCastDisclaimer(Activity activity, View castButton, boolean fromSpeakerSheet) {
        Runnable continueToCastDialog = () ->
                mainHandler.post(() -> continueToCastDialog(castButton, fromSpeakerSheet));

        new CustomDialog.Builder(activity)
                .setTitle(str("morphe_music_crossfade_cast_disclaimer_dialog_title"))
                .setMessage(str("morphe_music_crossfade_cast_disclaimer_message"))
                .setOkButton(continueToCastDialog)
                .setNeutralButton(str("morphe_do_not_show_again"), () -> {
                    Settings.CROSSFADE_CAST_DISCLAIMER.save(false);
                    continueToCastDialog.run();
                })
                .show();
    }

    private static volatile long lastCastCheckMs = 0;
    private static volatile boolean lastCastResult = false;
    private static final long CAST_CHECK_TTL_MS = 250;
    private static volatile boolean castUnstableToastShown = false;

    // a remote route plays on its receiver, which gets none of what is mixed here (#1549)
    @SuppressWarnings({"deprecation", "RedundantSuppression"})
    static boolean isAudioRoutedToCast() {
        // casting patch streams one player straight to the speaker, no cast route
        // fade would only cut every song end there and the speaker ignores volume anyway
        if (CastingPatch.isStreamingToSpeaker()) return true;

        if (Build.VERSION.SDK_INT < 28) return false;

        long now = System.currentTimeMillis();
        if (now - lastCastCheckMs < CAST_CHECK_TTL_MS) {
            return lastCastResult;
        }
        lastCastCheckMs = now;

        boolean casting = false;
        StringBuilder probe = new StringBuilder();
        try {
            Context ctx = Utils.getContext();
            if (ctx != null) {
                // google cast is the app's own route, not one for live audio
                casting = CastFixesPatch.isCasting();
                if (casting) probe.append("cast route ");
                // remote route decodes on the receiver which is what breaks, local decoding is fine, MediaRouter2 isnt on the classpath
                MediaRouter mr = (MediaRouter) ctx.getSystemService(Context.MEDIA_ROUTER_SERVICE);
                if (!casting && mr != null) {
                    MediaRouter.RouteInfo selected = mr.getSelectedRoute(MediaRouter.ROUTE_TYPE_LIVE_AUDIO);
                    if (selected != null) {
                        int pt = selected.getPlaybackType();
                        probe.append("route{name=").append(selected.getName(ctx))
                                .append(",pbType=").append(pt).append("} ");
                        if (pt == MediaRouter.RouteInfo.PLAYBACK_TYPE_REMOTE) {
                            casting = true;
                        }
                    } else {
                        probe.append("route{null} ");
                    }
                }
                // MediaRouter doesnt show every remote output
                if (!casting) {
                    AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                    if (am != null) {
                        // noinspection WrongConstant
                        for (AudioDeviceInfo info : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                            int type = info.getType();
                            probe.append("dev{type=").append(type)
                                    .append(",id=").append(info.getId()).append("} ");
                            // no TYPE_REMOTE_SUBMIX, android auto and screen recording use it but decode locally
                            // TODO also lets samsung mirroring through (#1549)
                            if (type == AudioDeviceInfo.TYPE_HDMI
                                    || type == AudioDeviceInfo.TYPE_HDMI_ARC
                                    || type == 29 /* TYPE_HDMI_EARC, API 31+ */
                                    || type == AudioDeviceInfo.TYPE_IP
                                    || type == AudioDeviceInfo.TYPE_BUS) {
                                casting = true;
                                break;
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            logDebug(() -> "isAudioRoutedToCast check failed: " + e.getMessage());
        }

        if (casting != lastCastResult) {
            final boolean castingFinal = casting;
            logDebug(() -> "Cast routing " + (castingFinal ? "ENGAGED" : "RELEASED")
                    + ", crossfade " + (castingFinal ? "disabled" : "re-enabled")
                    + " [" + probe.toString().trim() + "]");
            // else crossfade would stop working with no visible reason
            if (casting && !castUnstableToastShown) {
                castUnstableToastShown = true;
                try {
                    Utils.showToastShort(str("morphe_music_crossfade_cast_unstable_toast"));
                } catch (Exception e) {
                    logWarn(() -> "cast toast not shown", e);
                }
            }
        }

        lastCastResult = casting;
        return casting;
    }

    @SuppressWarnings({"deprecation", "RedundantSuppression"})
    @SuppressLint("MissingPermission")
    private static synchronized void toggleSessionPause() {
        isCrossfadePaused = !isCrossfadePaused;
        boolean isPaused = isCrossfadePaused;

        logDebug(() -> "Session " + (isPaused ? "PAUSED" : "RESUMED"));

        if (isPaused) {
            stopMonitor();
            GaplessTransition.idle("transitions paused");
        } else {
            startMonitor();
        }

        Context ctx = Utils.getContext();
        if (ctx != null) {
            try {
                Vibrator vib;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    @SuppressLint("WrongConstant")
                    VibratorManager vibratorManager = (VibratorManager)
                            ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                    vib = vibratorManager != null ? vibratorManager.getDefaultVibrator() : null;
                } else {
                    vib = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
                }

                if (vib != null && vib.hasVibrator()) {
                    VibrationEffect effect =
                            VibrationEffect.createOneShot(100,
                                    VibrationEffect.DEFAULT_AMPLITUDE);
                    vib.vibrate(effect);
                }
            } catch (Exception e) {
                logWarn(() -> "pause vibration failed", e);
            }

            Utils.showToastShort(str(isPaused
                    ? "morphe_music_crossfade_paused_toast"
                    : "morphe_music_crossfade_resumed_toast"));
        }
    }

    /** own class so nothing resolves till session control is first used */
    private static final class ShuffleButtons {
        // app versions have different shuffle buttons, only the ids that exist
        private static final int[] IDS = Stream.of(
                "queue_shuffle_button",
                "queue_shuffle",
                "playback_queue_shuffle_button_view",
                "overlay_queue_shuffle_button_view"
        ).mapToInt(ResourceUtils::getIdIdentifier).filter(id -> id != 0).toArray();

        static final View.OnLongClickListener LONG_CLICK_LISTENER = view -> {
            // listener stays attached after session control is turned off
            if (!isSessionControlEnabled()) return false;
            toggleSessionPause();
            logDebug(() -> "Shuffle long-press fired on: " + view);
            return true;
        };

        static boolean isShuffleButton(View view) {
            final int viewId = view.getId();
            for (int id : IDS) {
                if (id == viewId) return true;
            }
            return false;
        }
    }

    private static ViewTreeObserver.OnGlobalLayoutListener longPressLayoutListener;
    private static WeakReference<View> longPressLayoutListenerHost = new WeakReference<>(null);

    // hooks attaching the handler fire in bursts
    private static volatile boolean pendingLongPressAttach = false;

    private static boolean isSessionControlEnabled() {
        return CROSSFADE_ENABLED && Settings.CROSSFADE_SESSION_CONTROL.get();
    }

    private static void tryAttachLongPressHandler() {
        if (!isSessionControlEnabled()) return;
        if (pendingLongPressAttach) return;
        pendingLongPressAttach = true;

        mainHandler.post(() -> {
            pendingLongPressAttach = false;
            tryAttachLongPressNow();
            registerLongPressLayoutListener();
        });
    }

    private static void tryAttachLongPressNow() {
        if (!isSessionControlEnabled()) return;
        try {
            Activity activity = Utils.getActivity();
            if (activity == null || activity.getWindow() == null) return;

            if (ShuffleButtons.IDS.length == 0) return;

            View decorView = activity.getWindow().getDecorView();
            ViewTree.forEach(decorView, view -> attachShuffleLongPress(view, decorView));
        } catch (Exception e) {
            logWarn(() -> "tryAttachLongPressNow failure", e);
        }
    }

    // reattaches on every layout and never removes itself, the ui can rebind the button handlers anytime
    private static void registerLongPressLayoutListener() {
        try {
            Activity activity = Utils.getActivity();
            if (activity == null || activity.getWindow() == null) return;

            View decorView = activity.getWindow().getDecorView();
            View prevHost = longPressLayoutListenerHost.get();
            if (longPressLayoutListener != null && prevHost == decorView) return;
            if (longPressLayoutListener != null && prevHost != null
                    && prevHost.getViewTreeObserver() != null
                    && prevHost.getViewTreeObserver().isAlive()) {
                try {
                    prevHost.getViewTreeObserver().removeOnGlobalLayoutListener(longPressLayoutListener);
                } catch (Exception e) {
                    logWarn(() -> "Long press: failed to remove layout listener", e);
                }
            }
            longPressLayoutListener = AdaptiveCrossfadePatch::tryAttachLongPressNow;
            longPressLayoutListenerHost = new WeakReference<>(decorView);
            decorView.getViewTreeObserver().addOnGlobalLayoutListener(longPressLayoutListener);
            logDebug(() -> "Long-press attach: registered GlobalLayoutListener");
        } catch (Exception e) {
            logWarn(() -> "registerLongPressLayoutListener failure", e);
        }
    }

    private static void attachShuffleLongPress(View view, View decorView) {
        if (ShuffleButtons.isShuffleButton(view)) {
            // long click listener survives the app rebinding its touch handler and keeps the normal tap
            view.setOnLongClickListener(ShuffleButtons.LONG_CLICK_LISTENER);
            if (view.getParent() instanceof View parent && parent != decorView) {
                parent.setOnLongClickListener(ShuffleButtons.LONG_CLICK_LISTENER);
            }
            logDebug(() -> "Long-press attach: " + view);
        }
    }

}
