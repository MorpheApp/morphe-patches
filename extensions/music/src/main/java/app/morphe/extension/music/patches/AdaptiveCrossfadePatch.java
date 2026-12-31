/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.music.patches.CrossfadePatch.isAudioRoutedToCast;
import static app.morphe.extension.music.patches.CrossfadePatch.isCrossfadePaused;
import static app.morphe.extension.music.patches.CrossfadePatch.isFadeablePauseReason;
import static app.morphe.extension.music.patches.CrossfadePatch.pauseFadeLevel;
import static app.morphe.extension.music.patches.CrossfadePatch.pauseFadePlayer;
import static app.morphe.extension.music.patches.CrossfadePatch.pauseFadeRunning;
import static app.morphe.extension.music.patches.CrossfadePatch.pauseFadeVoices;
import static app.morphe.extension.music.patches.CrossfadePatch.pauseFadingOut;
import static app.morphe.extension.music.patches.CrossfadePatch.repeatSingleActive;
import static app.morphe.extension.music.patches.CrossfadePatch.sleepTimerEndOfTrack;
import static app.morphe.extension.music.patches.CrossfadePatch.tryAttachLongPressHandler;

import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.music.patches.CrossfadePatch.DelegateAccess;
import app.morphe.extension.music.patches.CrossfadePatch.PlayerCoordinatorAccess;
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
import app.morphe.extension.shared.patches.MediaSessionPatch;

/**
 * the app's own player plays both songs of a crossfade, the outgoing's end plays on beside it
 * see GaplessTransition for song ends and SkipBridge for skips and seeks
 * CrossfadePatch has what both engines need (pause and resume fade, session pause, cast and repeat state) and the hooks
 * both use, it passes those on to here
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
        CrossfadeLog.warn(msg.buildMessageString(), e);
    }

    private static void logError(Logger.LogMessage msg, Exception e) {
        CrossfadeLog.error(msg.buildMessageString(), e);
    }

    // see CrossfadePatch.DISMISS_WINDOW_MS
    private static volatile long dismissWindowUntilMs = 0;
    // account change stops the song with the same stopVideo(5) as a skip and nothing loads after, no skip bridge till the next load
    private static volatile boolean accountChanged;
    private static final long END_SKIP_WINDOW_MS = 2_000;
    // stop this close to the end is the song's own end, not a skip
    private static final long SONG_END_MS = 500;

    private static final Handler mainHandler = new Handler(Looper.getMainLooper());

    private static volatile boolean playerIsPlaying = true;
    // paused other than by the app itself, which also pauses to seek or skip
    private static volatile boolean pausedOnPurpose;
    private static volatile long endSkipUntilMs;
    private static long lastPauseEventMs;
    private static long lastPlayEventMs;
    private static WeakReference<Object> medialibPlayerRef = new WeakReference<>(null);

    // one audio session for every player so eq apps cover both sides of a transition
    private static int sharedAudioSession;

    /** Injection point. */
    public static int audioSessionId(AudioManager audioManager) {
        if (!Engine.ENABLED) return audioManager.generateAudioSessionId();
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

    static void onBeforeStopVideo(Object medialibPlayer, int reason) {
        try {
            CrossfadePatch.onStopVideoPauseFade(reason);
            if (Engine.ENABLED) stopsVideo(medialibPlayer, reason);
        } catch (Exception e) {
            logError(() -> "onBeforeStopVideo failure", e);
        }
    }

    private static void stopsVideo(Object medialibPlayer, int reason) {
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

        if (reason != CrossfadePatch.REASON_DIRECTOR_RESET) return;

        // natural end's player stops its song to move on, the screen keeps showing it
        PlayerOverlay.beforeMoveOn(VideoInformation.getVideoId());

        if (isCrossfadePaused) {
            logDebug(() -> "stopVideo(5): skip, crossfade paused");
            return;
        }
        if (CrossfadePatch.isFromTaskRemoval()) {
            logDebug(() -> "stopVideo(5): skip, triggered by onTaskRemoved (activity killed)");
            return;
        }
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
    }

    static boolean isSongEnd(long positionMs, long durationMs) {
        return durationMs > 0 && durationMs - positionMs < SONG_END_MS;
    }

    static void onBeforePlayNext() {
        try {
            CrossfadePatch.cancelPauseFadeOnMain("playNext");
            if (!Engine.ENABLED) return;
            if (isAudioRoutedToCast()) {
                logDebug(() -> "playNext: skip, audio routed to cast/mirror (#1549)");
                return;
            }
            bridgeSkip();
            tryAttachLongPressHandler();
        } catch (Exception e) {
            logError(() -> "onBeforePlayNext failure", e);
        }
    }

    private static void bridgeSkip() {
        float[] level = playerLevel();
        SkipBridge.onSkip(skipBridgeAllowed(), level[0], level[1]);
    }

    private static boolean skipBridgeAllowed() {
        // end's own skip crossfades like the song end would
        if (isEndSkipOnItsWay()) return endSkipAllowed();
        return Settings.CROSSFADE_ON_SKIP.get() && crossfadeAllowed();
    }

    public static boolean endSkipAllowed() {
        return Settings.CROSSFADE_ON_AUTO_ADVANCE.get() && !repeatSingleActive
                && !LoopVideoPatch.isLoopActive() && crossfadeAllowed();
    }

    private static boolean crossfadeAllowed() {
        return !isCrossfadePaused && !CrossfadePatch.isSkipWithoutCrossfadeRequested()
                && !sleepTimerEndOfTrack && !isAudioRoutedToCast()
                && SystemClock.uptimeMillis() >= dismissWindowUntilMs && !accountChanged;
    }

    public static boolean endSkip() {
        endSkipUntilMs = SystemClock.uptimeMillis() + END_SKIP_WINDOW_MS;
        // not a media key, that goes to whatever app played last
        if (MediaSessionPatch.skipToNext()) return true;
        endSkipUntilMs = 0;
        return false;
    }

    public static void crossfadeSeek(long fromMs, long targetMs) {
        if (!Engine.ENABLED || !Settings.CROSSFADE_ON_SEEK.get()) return;
        String cuts = isCrossfadePaused ? "the crossfade is paused"
                : isPausedOnPurpose() ? "the song is paused"
                : isPauseFadeActive() ? "a pause or resume fades"
                : isJustLoaded() ? "the song just loaded"
                : isAudioRoutedToCast() ? "casting" : null;
        if (cuts != null) {
            logDebug(() -> "seek from " + fromMs + " to " + targetMs + " ms cuts: " + cuts);
            return;
        }
        long fadeMs = CrossfadePatch.getSeekCrossfadeDurationMs(fromMs, LoopVideoPatch.clampSeekPosition(targetMs));
        logDebug(() -> "seek from " + fromMs + " to " + targetMs + " ms, crossfades over " + fadeMs + " ms");
        float[] level = playerLevel();
        SkipBridge.onSeek(fadeMs / 1000.0, level[0], level[1]);
    }

    public static boolean isPausedOnPurpose() {
        if (pausedOnPurpose && AudioTap.playingDeck() != null) pausedOnPurpose = false;
        return pausedOnPurpose;
    }

    public static boolean isJustLoaded() {
        return SystemClock.uptimeMillis() - CrossfadePatch.pauseFadeLastLoadMs < CrossfadePatch.SEEK_AFTER_LOAD_GUARD_MS
                && AudioTap.playingDeck() == null;
    }

    /** @return the volume the app plays the song at and its speed */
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
            logWarn(() -> "no player level", e);
        }
        return level;
    }

    public static float playerPitch() {
        try {
            PlayerCoordinatorAccess coordinator = getCoordinator(false);
            if (coordinator != null) return ((ExoPlayerAccess) coordinator.patch_getExoPlayer()).patch_getPlaybackPitch();
        } catch (Exception e) {
            logWarn(() -> "no player pitch", e);
        }
        return 1f;
    }

    static long toPlaybackTimeMs(CrossfadePatch.ExoPlayerAccess player, long mediaTimeMs) {
        return (long) (mediaTimeMs / Math.max(0.1f, ((ExoPlayerAccess) player).patch_getPlaybackSpeed()));
    }

    public static boolean movesOnByItself() {
        return isEndSkipOnItsWay() || CrossfadePatch.isSkipWithoutCrossfadeRequested();
    }

    @Nullable
    private static PlayerCoordinatorAccess getCoordinator(boolean log) {
        Object medialibPlayer = medialibPlayerRef.get();
        return medialibPlayer == null ? null : CrossfadePatch.getCoordinatorFromAtad(medialibPlayer, log);
    }

    // the app falls back to android's MediaPlayer for songs whose streams it cant play, nothing of that is heard or shaped here
    public static boolean playsElsewhere() {
        Object medialibPlayer = medialibPlayerRef.get();
        if (medialibPlayer == null) return false;
        Object player = CrossfadePatch.getInnermostPlayer(medialibPlayer);
        return player != null && !(player instanceof PlayerCoordinatorAccess) && !(player instanceof DelegateAccess);
    }

    static boolean isEndSkipOnItsWay() {
        return SystemClock.uptimeMillis() < endSkipUntilMs;
    }

    public static boolean repeatsSong() {
        return repeatSingleActive;
    }

    public static boolean repeatsQueue() {
        return CrossfadePatch.repeatQueueActive;
    }

    static void onBeforeLoadVideo(Object medialibPlayer) {
        try {
            CrossfadePatch.onLoadVideoPauseFade(medialibPlayer);
            accountChanged = false;
            // a car or headset can start a song without the app screen and without a play call
            if (!isCrossfadePaused) startMonitor();
        } catch (Exception e) {
            logError(() -> "onBeforeLoadVideo failure", e);
        }
    }

    static void onBeforePauseVideo(Object medialibPlayer, int reason) {
        try {
            if (!CrossfadePatch.fadesPause(medialibPlayer, reason)) pauses(reason);
        } catch (Exception e) {
            logError(() -> "onBeforePauseVideo failure", e);
        }
    }

    private static void pauses(int reason) {
        if (isFadeablePauseReason(reason)) pausedOnPurpose = true;
        // seek's own pause, its crossfade has what it needs
        else if (SkipBridge.seeking()) return;
        onPauseVideo();
    }

    // region Pause and resume fade
    //
    // CrossfadePatch fades. Here the app pauses at once and only the player's pause is held back,
    // see PlayerPause. Between two songs the player is silent and the voices fade: what the
    // crossfade plays on the output beside it.

    private static final long MAX_VOICES_FADE_MS = 400;

    /** what waited for the fade out: the player's pause and everything that follows a pause */
    static void finishFadedPause(String why) {
        final int reason = CrossfadePatch.pauseFadeReason;
        logDebug(() -> "Pause fade: " + why + ", pausing with reason " + reason);
        CrossfadePatch.endPauseFadeTick();
        CrossfadePatch.pauseFadeTrackPlaying = false;
        CrossfadePatch.pauseFadeBypass = true;
        try {
            CrossfadePatch.applyPauseFadeVolume(0.0f);
            onServicePause(true, reason);
            pauses(reason);
        } catch (Exception e) {
            logError(() -> "Pause fade: could not finish the pause", e);
        } finally {
            CrossfadePatch.pauseFadeBypass = false;
            PlayerPause.send();
        }
        CrossfadePatch.watchSilentPause();
    }

    /** @return true if the pause waits till the voices faded out */
    static boolean fadeVoicesOut(int reason) {
        if (pauseFadeLevel <= 0.0f) return false;
        CrossfadePatch.startPauseFade(null, null, null, true, reason);
        CrossfadePatch.pauseFadeDurationMs = Math.min(CrossfadePatch.pauseFadeDurationMs, MAX_VOICES_FADE_MS);
        return true;
    }

    /** the voices go on, by the song coming in, a play or the service */
    public static void onOutputPlays() {
        if (!pauseFadeVoices || pauseFadeRunning && !pauseFadingOut) return;
        if (Settings.CROSSFADE_RESUME_FADE.get()) {
            CrossfadePatch.startPauseFade(null, null, null, false, 0);
        } else {
            CrossfadePatch.endPauseFadeOnResume("the voices play");
        }
    }

    private static void fadesResume(Object medialibPlayer) {
        if (Looper.myLooper() != Looper.getMainLooper()) return;
        if (pauseFadeVoices) {
            CrossfadePatch.pauseFadeTrackPlaying = true;
            onOutputPlays();
            return;
        }
        CrossfadePatch.onPlayVideoPauseFade(medialibPlayer);
        PlayerPause.awaitPlay();
    }

    private static boolean isPauseFadeActive() {
        return pauseFadeRunning || pauseFadeLevel < 1.0f;
    }

    /** if this player's pause waits for its fade out */
    static boolean holdsPlayer(Object player) {
        return pauseFadesOut() && !pauseFadeVoices && player == pauseFadePlayer;
    }

    static void onPlayerPlays(Object player) {
        if (holdsPlayer(player)) CrossfadePatch.resumedWithoutPlayVideo(pauseFadePlayer);
    }

    public static boolean pauseFadesOut() {
        return pauseFadeRunning && pauseFadingOut;
    }

    public static boolean voiceFadesOut() {
        return pauseFadeVoices && pauseFadesOut();
    }

    public static void onUserSeek() {
        if (pauseFadesOut()) finishFadedPause("a seek");
    }

    // endregion

    private static void onPauseVideo() {
        if (!Engine.ENABLED) return;

        boolean wasPlaying = playerIsPlaying;
        playerIsPlaying = false;
        long now = System.currentTimeMillis();
        if (now - lastPauseEventMs < CrossfadePatch.EVENT_DEDUP_WINDOW_MS) return;
        lastPauseEventMs = now;
        logDebug(() -> "onPauseVideo");

        boolean bridge = wasPlaying && !CrossfadePatch.pauseFadeBypass && skipBridgeAllowed();
        float[] level = bridge ? playerLevel() : new float[]{1f, 1f};
        SkipBridge.onPause(wasPlaying, bridge, level[0], level[1]);
    }

    static void onPlayVideo(Object medialibPlayer) {
        try {
            pausedOnPurpose = false;
            fadesResume(medialibPlayer);
            if (!Engine.ENABLED) return;

            playerIsPlaying = true;
            // transition held by the user's pause plays on with the player
            SkipBridge.onPlay();
            long now = System.currentTimeMillis();
            if (now - lastPlayEventMs < CrossfadePatch.EVENT_DEDUP_WINDOW_MS) return;
            lastPlayEventMs = now;
            logDebug(() -> "onPlayVideo");

            medialibPlayerRef = new WeakReference<>(medialibPlayer);
            startMonitor();
        } catch (Exception e) {
            logError(() -> "onPlayVideo failure", e);
        }
    }

    /**
     * Injection point.
     * <p>
     * also between two songs where pauseVideo isnt called, only what the crossfade plays on the output pauses here
     */
    public static void onServicePause(boolean hasPlayer, int reason) {
        if (!hasPlayer || !Engine.ENABLED) return;
        try {
            // called again once the fade is over, see finishFadedPause
            if (!CrossfadePatch.pauseFadeBypass && (pauseFadesOut()
                    || SingleOutput.voicesAlone() && CrossfadePatch.fadesPause(null, reason))) return;
            SkipBridge.onServicePause(reason);
        } catch (Exception e) {
            logError(() -> "onServicePause failure", e);
        }
    }

    /** Injection point. */
    public static void onServicePlay(boolean hasPlayer) {
        if (!hasPlayer || !Engine.ENABLED) return;
        try {
            onOutputPlays();
            SkipBridge.onPlay();
        } catch (Exception e) {
            logError(() -> "onServicePlay failure", e);
        }
    }

    static void onQueueDismissed() {
        if (!Engine.ENABLED) return;
        dismissWindowUntilMs = SystemClock.uptimeMillis() + CrossfadePatch.DISMISS_WINDOW_MS;
        logDebug(() -> "onQueueDismissed, crossfade suppressed for the dismiss stop");
    }

    /** Injection point. */
    public static void onAccountChange() {
        if (!Engine.ENABLED) return;
        accountChanged = true;
        mainHandler.post(() -> {
            logDebug(() -> "account changed, skip bridges stop until the next load");
            SkipBridge.onAccountChange();
            // the next load starts it again
            stopMonitor();
            GaplessTransition.idle("the account changed");
        });
    }

    static void onActivityStart() {
        if (!Engine.ENABLED) return;
        try {
            // pausing is per session and the process isnt always killed on swipe
            CrossfadePatch.isCrossfadePaused = false;

            // a recreated activity has no handler otherwise till another hook runs
            tryAttachLongPressHandler();
            logSettingsOnce();
            Engine.prewarm();
            StemWarning.onActivityStart();
            TrackLibrary.start();

            startMonitor();
        } catch (Exception e) {
            logError(() -> "onActivityStart failure", e);
        }
    }

    private static boolean settingsLogged;

    // so a silent session can be explained
    private static void logSettingsOnce() {
        if (settingsLogged) return;
        settingsLogged = true;
        String line = "crossfade on, " + Engine.describe()
                + ", skip intros " + Settings.CROSSFADE_SKIP_INTROS.get()
                + ", beat match " + Settings.CROSSFADE_BEAT_MATCH.get()
                + ", on auto-advance " + Settings.CROSSFADE_ON_AUTO_ADVANCE.get()
                + ", on skip " + Settings.CROSSFADE_ON_SKIP.get()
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
            long nextPollMs = CrossfadePatch.MONITOR_POLL_MS;
            try {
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
            } catch (Exception e) {
                logWarn(() -> "monitor failure", e);
                nextPollMs *= 2;
            }
            mainHandler.postDelayed(this, nextPollMs);
        }
    };

    private static void startMonitor() {
        stopMonitor();
        if (!Engine.ENABLED || !Settings.CROSSFADE_ON_AUTO_ADVANCE.get()) return;
        monitorWait = null;
        mainHandler.postDelayed(MONITOR, CrossfadePatch.MONITOR_POLL_MS);
    }

    private static void stopMonitor() {
        mainHandler.removeCallbacks(MONITOR);
    }

    static void onSessionPauseChanged() {
        if (isCrossfadePaused) {
            stopMonitor();
            GaplessTransition.idle("transitions paused");
        } else {
            startMonitor();
        }
    }
}
