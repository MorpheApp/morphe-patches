/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/1065
 * https://github.com/MorpheApp/morphe-patches/pull/3635
 * https://github.com/MorpheApp/morphe-patches/pull/7132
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
import android.media.audiofx.AudioEffect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.View;
import android.view.ViewTreeObserver;

import androidx.annotation.Nullable;

import java.io.Closeable;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;

import app.morphe.extension.music.crossfade.plan.TransitionSettings;
import app.morphe.extension.music.patches.casting.CastingPatch;
import app.morphe.extension.music.patches.crossfade.CrossfadeLog;
import app.morphe.extension.music.patches.crossfade.Engine;
import app.morphe.extension.music.patches.crossfade.GaplessTransition;
import app.morphe.extension.music.patches.crossfade.SingleOutput;
import app.morphe.extension.music.patches.crossfade.SkipBridge;
import app.morphe.extension.music.patches.crossfade.TrackLibrary;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.AudioVideoModeAccess;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.ExoPlayerInterface;
import app.morphe.extension.shared.patches.MediaSessionPatch;
import app.morphe.extension.shared.spoof.requests.StreamingDataRequest;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.ViewTree;
import app.morphe.extension.shared.utils.ActivityUtils;

/**
 * Crossfades by keeping the outgoing ExoPlayer alive and loading the next track into a second
 * player built by YouTube Music's own factory, so it gets the same DRM and data source setup.
 */
@SuppressWarnings("unused")
public class CrossfadePatch {

    public enum CrossFadeDuration {
        MILLISECONDS_250(250),
        MILLISECONDS_500(500),
        MILLISECONDS_750(750),
        MILLISECONDS_1000(1_000),
        MILLISECONDS_2000(2_000),
        MILLISECONDS_3000(3_000),
        MILLISECONDS_4000(4_000),
        MILLISECONDS_5000(5_000),
        MILLISECONDS_6000(6_000),
        MILLISECONDS_7000(7_000),
        MILLISECONDS_8000(8_000),
        MILLISECONDS_9000(9_000),
        MILLISECONDS_10000(10_000),
        MILLISECONDS_11000(11_000),
        MILLISECONDS_12000(12_000);

        public final int milliseconds;

        CrossFadeDuration(int milliseconds) {
            this.milliseconds = milliseconds;
        }
    }

    public enum PauseFadeDuration {
        MILLISECONDS_150(150),
        MILLISECONDS_250(250),
        MILLISECONDS_400(400),
        MILLISECONDS_600(600),
        MILLISECONDS_800(800),
        MILLISECONDS_1000(1_000),
        MILLISECONDS_1500(1_500);

        public final int milliseconds;

        PauseFadeDuration(int milliseconds) {
            this.milliseconds = milliseconds;
        }
    }

    public enum SeekCrossfadeDuration {
        MILLISECONDS_150(150),
        MILLISECONDS_250(250),
        MILLISECONDS_500(500),
        MILLISECONDS_750(750),
        MILLISECONDS_1000(1_000);

        public final int milliseconds;

        SeekCrossfadeDuration(int milliseconds) {
            this.milliseconds = milliseconds;
        }
    }

    public interface PlayerCoordinatorAccess {
        Object patch_getExoPlayer();
        void patch_setExoPlayer(Object player);
        void patch_setPlayerWithBindings(Object player);
        Object patch_getSession();
        Object patch_getLoadControl();
        Object patch_getSharedState();
        Object patch_getSharedCallback();
        Object patch_getVideoSurface();
        /**
         * Lives in the player's audio offload listener set, not in its ListenerSet.
         */
        Object patch_getCoordinatorListener();
        /**
         * The volume the app last set on its player, which includes its volume normalization.
         */
        float patch_getVolume();
    }

    public interface ExoPlayerAccess {
        int patch_getPlaybackState();
        long patch_getCurrentPosition();
        long patch_getDuration();
        void patch_setVolume(float volume);
        void patch_setPlayWhenReady(boolean play);
        void patch_setVideoSurface(Surface surface);
        /**
         * BasePlayer.seekTo(positionMs), within the current item.
         */
        void patch_seekTo(long positionMs);
        /**
         * 0 until the new player has its session.
         */
        int patch_getAudioSessionId();
        void patch_release();
        Object patch_getListenerSet();
        void patch_setDltCallback(Object dlt);
        void patch_addDirectListener(Object listener);
        void patch_removeDirectListener(Object listener);
        /**
         * Called on the outgoing player before release, so its isPlayingChanged(false)
         * does not reach the MediaSession.
         */
        void patch_detachCwhFromEventDispatch();
    }

    public interface SessionAccess {
        Object patch_getFactory();
    }

    public interface PlayerFactoryAccess {
        Object patch_createPlayer(Object coordinator, Object loadControl, int flags);
    }

    public interface SharedStateAccess {
        Object patch_getTimeline();
        void patch_setTimeline(Object timeline);
    }

    public interface SharedCallbackAccess {
        Object patch_getCqb();
        void patch_setCqb(Object cqb);
        Object patch_getDlt();
        void patch_setDlt(Object dlt);
    }

    public interface VideoSurfaceAccess {
        void patch_setPlayerReference(Object player);
    }

    public interface MedialibPlayerAccess {
        Object patch_getPlayerChain();
        void patch_playNextInQueue();
        void patch_loadVideoWith(Object descriptor);
        /**
         * Calls the hooked pauseVideo, so the hook must let it through.
         */
        void patch_pauseVideo(int reason);
    }

    public interface DelegateAccess {
        Object patch_getDelegate();
    }

    private static void logDebug(Logger.LogMessage msg) {
        // The adaptive engine keeps a log of its own.
        if (ADAPTIVE && CrossfadeLog.enabled()) {
            CrossfadeLog.info(msg);
        } else {
            Logger.printDebug(msg);
        }
    }

    private static void logInfo(Logger.LogMessage msg) {
        Logger.printInfo(msg);
    }

    /**
     * Recoverable problems are logged as info, since printException shows an error toast.
     */
    private static void logWarn(Logger.LogMessage msg) {
        Logger.printInfo(msg);
    }

    private static void logWarn(Logger.LogMessage msg, Exception e) {
        Logger.printInfo(msg, e);
    }

    private static void logError(Logger.LogMessage msg) {
        Logger.printException(msg);
    }

    private static void logError(Logger.LogMessage msg, Exception e) {
        Logger.printException(msg, e);
    }

    private static String stopReasonName(int reason) {
        String name = switch (reason) {
            case 1 -> "STOP";
            case 2 -> "PAUSE";
            case 3 -> "END_OF_CONTENT";
            case 4 -> "ERROR";
            case 5 -> "DIRECTOR_RESET/SKIP";
            case 6 -> "SEEK";
            case 7 -> "QUEUE_CHANGED";
            case 8 -> "PLAYLIST_CHANGED";
            case 12 -> "RESET_INTERNALLY";
            default -> "UNKNOWN";
        };
        return name + "(" + reason + ")";
    }

    private static String dumpState() {
        return "STATE["
                + "inProgress=" + crossfadeInProgress
                + " autoAdv=" + autoAdvanceCrossfadeActive
                + " inPlayer=@" + System.identityHashCode(crossfadeInPlayer)
                + " pendIn=@" + System.identityHashCode(pendingInPlayer)
                + " pendOut=@" + System.identityHashCode(pendingOutPlayer)
                + " fadingOut=" + fadingOutPlayers.size()
                + " inVol=" + String.format(Locale.US, "%.2f", currentFadeInVolume)
                + " inVideo=" + inVideoMode
                + " nbaAlive=" + (lastNbaRef != null && lastNbaRef.get() != null)
                + " atadAlive=" + (lastAtadRef != null && lastAtadRef.get() != null)
                + " playing=" + playerIsPlaying
                + " created=" + playersCreated
                + " released=" + playersReleased
                + " outstanding=" + (playersCreated - playersReleased)
                + "]";
    }

    static volatile boolean isCrossfadePaused = false;
    private static volatile boolean inVideoMode = false;
    private static volatile long manualToggleSuppressionUntil = 0;
    private static volatile boolean crossfadeInProgress = false;
    private static volatile boolean audioModeWasForced = false;
    private static volatile boolean activityRunning = false;
    /**
     * Keeps a crossfade from resuming an outgoing player the user had paused.
     */
    private static volatile boolean playerIsPlaying = true;
    /**
     * Tells the natural track-end stopVideo(5) apart from a real double skip.
     */
    private static volatile boolean autoAdvanceCrossfadeActive = false;
    /**
     * The outgoing fade-out already started at swap time, so loading latency of the new
     * player cannot eat into it.
     */
    private static volatile boolean outgoingFadePreStarted = false;
    /**
     * Its fade-out waits for the next track's load, so a load that never comes (offline)
     * does not fade the end of the song away (#2433).
     */
    private static volatile ExoPlayerAccess outgoingAwaitingLoad = null;

    /**
     * Keeps the release of an outgoing player from releasing the shared cwh listener set.
     */
    public static volatile boolean suppressCwhU = false;

    private static final Runnable NO_OP_RUNNABLE = () -> {};

    /**
     * Injection point. 9.28+ inlines cwh.U() into ExoPlayer.release(), so the release
     * Runnable is swapped for a no-op here instead of returning early from cwh.U().
     */
    public static Runnable filterAnalyticsRelease(Runnable runnable) {
        return suppressCwhU ? NO_OP_RUNNABLE : runnable;
    }

    /**
     * Injection point. The app closes the audio effect session of the old player as soon as
     * the new player reports its own, which detaches equalizers from a track that still plays.
     * The session of a crossfade player is closed by {@link #releasePlayer} instead.
     */
    public static void closeAudioEffectSession(Context context, Intent intent) {
        try {
            final int session = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, 0);
            // A seek shadow is loaded before it has a session, and the app then closes session 0.
            // Some equalizers take that for all sessions of the app.
            if (session == 0 && crossfadeInProgress) return;
            if (isCrossfadePlayerSession(session)) return;
        } catch (Exception e) {
            logError(() -> "closeAudioEffectSession failure", e);
        }
        context.sendBroadcast(intent);
    }

    private static boolean isCrossfadePlayerSession(int session) {
        for (ExoPlayerAccess player : new ExoPlayerAccess[]{
                crossfadeInPlayer, pendingInPlayer, pendingOutPlayer}) {
            if (player != null && player.patch_getAudioSessionId() == session) return true;
        }
        synchronized (fadingOutPlayers) {
            for (FadingPlayer fading : fadingOutPlayers) {
                if (fading.player.patch_getAudioSessionId() == session) return true;
            }
        }
        return false;
    }

    /**
     * Changing the setting restarts the app, so it is read once.
     */
    // Not final, so unit tests can turn crossfade on. Nothing else assigns it.
    @SuppressWarnings("FieldMayBeFinal")
    private static boolean CROSSFADE_ENABLED = Settings.CROSSFADE_ENABLED.get() && !Engine.CHOSEN;
    /**
     * {@link AdaptiveCrossfadePatch} crossfades instead. Only one of the two engines runs, so it
     * uses the state and the code here that does not depend on the engine: the pause and resume
     * fade, the session pause, the cast disclaimer, and the cast, repeat and sleep timer state.
     */
    @SuppressWarnings("FieldMayBeFinal")
    private static boolean ADAPTIVE = Engine.CHOSEN;

    /**
     * If songs are crossfaded, by either of the two engines.
     */
    private static boolean isCrossfadeEnabled() {
        return CROSSFADE_ENABLED || Engine.ENABLED;
    }

    /**
     * The internal second stopVideo(5) arrives about 1 ms after the first, a real double skip 200 ms+.
     */
    private static volatile long swapStartTimeMs = 0L;

    private static final long INTERNAL_CALL_WINDOW_MS = 100L;

    private static final Handler mainHandler = new Handler(Looper.getMainLooper());

    private static final int TICK_MS = 50;
    /**
     * Lets the AudioTrack drain its buffered frames, so the release does not cut queued audio.
     */
    private static final long RELEASE_DRAIN_DELAY_MS = 150;
    private static final int READY_POLL_MS = 100;
    private static final int READY_TIMEOUT_MS = 10000;
    private static final int STATE_IDLE = 1;
    private static final int STATE_ENDED = 4;
    private static final int STATE_READY = 3;
    static final int REASON_DIRECTOR_RESET = 5;

    /**
     * A pending player idle this long with no load on its way means the queue was dismissed (#1671).
     * Background throttling can delay the load past 600 ms, so this is kept generous.
     */
    private static final long IDLE_LOAD_FAIL_MS = 2000;

    /**
     * A dismissal stops playback with the same stopVideo(5) as a skip, and on 9.x it arrives
     * asynchronously. A dismissal empties the queue, so a real skip cannot follow this quickly.
     */
    static final long DISMISS_WINDOW_MS = 1500;
    private static volatile long dismissWindowUntilMs = 0;
    private static final long AUTO_ADVANCE_THRESHOLD_MS = 5000;

    /**
     * A stop this close to the end is the track ending, not a skip. At the natural end the
     * position can read a few milliseconds past the duration, which still counts as the end.
     */
    private static boolean isAtTrackEnd(long positionMs, long durationMs) {
        return durationMs > 0 && durationMs - positionMs < AUTO_ADVANCE_THRESHOLD_MS;
    }
    static final long MONITOR_POLL_MS = 100;
    /**
     * Covers poll granularity and the new player's time to READY, so the fade-out ends before the old track does.
     */
    private static final long AUTO_ADVANCE_TRIGGER_BUFFER_MS = 300;
    /**
     * Least song left for an auto-advance crossfade. The skip must be handled before the song
     * ends by itself, or both advance the queue.
     */
    private static final long MIN_AUTO_ADVANCE_REMAINING_MS = 1000;
    private static boolean tooLateForCrossfadeLogged = false;
    private static final int QUICK_FADE_MS = 400;
    /**
     * A track skipped before its fade in reaches this volume gives its player to the next track,
     * which cuts it off. Louder, it gets the quick fade out.
     */
    private static final float FADE_IN_REUSE_VOLUME = 0.5f;

    private static volatile SharedCallbackAccess activeSharedCallback = null;
    private static volatile ExoPlayerAccess crossfadeInPlayer = null;
    private static volatile ExoPlayerAccess pendingInPlayer = null;
    private static volatile ExoPlayerAccess pendingOutPlayer = null;
    private static volatile PlayerCoordinatorAccess activeCoordinator = null;
    private static volatile float currentFadeInVolume = 0.0f;
    /**
     * Kept for the outgoing player, the coordinator's volume changes to the one of the next track.
     */
    private static volatile float outgoingAppVolume = 1.0f;

    /**
     * Playbacks of SABR streams the app closed, with the outgoing player that still plays each one.
     */
    private static final Map<Object, ExoPlayerAccess> heldPlaybacks =
            Collections.synchronizedMap(new IdentityHashMap<>());
    /**
     * Lets the close of a held playback through its own hook.
     */
    private static volatile Object heldPlaybackClosing = null;

    private static final List<FadingPlayer> fadingOutPlayers =
            Collections.synchronizedList(new ArrayList<>());
    private static volatile boolean fadingLoopRunning = false;

    private static WeakReference<Object> lastAtadRef = new WeakReference<>(null);
    private static WeakReference<Object> lastNbaRef = new WeakReference<>(null);
    private static volatile boolean internalPlayNext = false;
    private static volatile boolean monitorTriggeredSkip = false;
    /**
     * The outgoing's natural-end stopVideo(5) is then blocked, or gapless playback would
     * advance the queue a second time.
     */
    private static volatile boolean queueAdvancedByMonitor = false;
    private static Runnable autoAdvanceMonitorRunnable = null;

    private static int playersCreated = 0;
    private static int playersReleased = 0;

    private static class FadingPlayer {
        final ExoPlayerAccess player;
        final float startVolume;
        final float appVolume = outgoingAppVolume;
        final long startTimeMs;
        final long fadeDurationMs;
        final TransitionSettings curve;

        FadingPlayer(ExoPlayerAccess player, long fadeDurationMs, TransitionSettings curve) {
            this.player = player;
            this.startVolume = 1.0f;
            this.startTimeMs = System.currentTimeMillis();
            this.fadeDurationMs = fadeDurationMs;
            this.curve = curve;
        }

        /**
         * Linear, because a demoted incoming player starts from a partial volume.
         */
        FadingPlayer(ExoPlayerAccess player, float startVolume, long fadeDurationMs) {
            this.player = player;
            this.startVolume = Math.max(0.0f, Math.min(1.0f, startVolume));
            this.startTimeMs = System.currentTimeMillis();
            this.fadeDurationMs = Math.max(50, fadeDurationMs);
            this.curve = null;
        }

        float currentVolume() {
            long elapsed = System.currentTimeMillis() - startTimeMs;
            float t = Math.min(1.0f, (float) elapsed / fadeDurationMs);
            if (curve != null) {
                return appVolume * (float) curve.fadeOutLevel(t);
            }
            return appVolume * startVolume * (1.0f - t);
        }

        boolean isComplete() {
            return System.currentTimeMillis() - startTimeMs >= fadeDurationMs;
        }
    }

    private static int lastLoggedReason = -1;
    private static int suppressedReasonCount = 0;
    private static int lastAtadIdentity = 0;

    /**
     * Injection point.
     */
    @SuppressWarnings("UnusedReturnValue")
    public static boolean onBeforeStopVideo(Object atadInstance, int reason) {
        if (ADAPTIVE) {
            AdaptiveCrossfadePatch.onBeforeStopVideo(atadInstance, reason);
            return false;
        }
        onStopVideoPauseFade(reason);

        if (!CROSSFADE_ENABLED) return false;

        // A crossfade here would create a player that never loads and keep the old track
        // playing (#1671). The window expires by time to cover every stop of the dismissal.
        if (SystemClock.uptimeMillis() < dismissWindowUntilMs) {
            logInfo(() -> "stopVideo(" + reason + "): within dismiss window, passing through, no crossfade");
            return false;
        }

        // The cast receiver would see the MediaSession flicker of a player swap (#1549).
        // A crossfade already running when casting starts is left to finish.
        if (!crossfadeInProgress && isAudioRoutedToCast()) {
            logDebug(() -> "stopVideo(" + reason + "): skip, audio routed to cast/mirror (#1549)");
            return false;
        }

        int atadId = System.identityHashCode(atadInstance);
        if (atadId != lastAtadIdentity && lastAtadIdentity != 0) {
            logDebug(() -> "QUEUE-CHANGE DETECTED: atad identity changed @"
                    + lastAtadIdentity + " -> @" + atadId
                    + " (new session/queue) " + dumpState());
        }
        lastAtadIdentity = atadId;
        lastAtadRef = new WeakReference<>(atadInstance);
        tryAttachLongPressHandler();

        if (reason == REASON_DIRECTOR_RESET && isSkipWithoutCrossfadeRequested()) {
            // The skip is done once its stop goes through.
            skipWithoutCrossfadeUntilMs = 0;
            passSkipWithoutCrossfade("stopVideo(5)");
            return false;
        }

        if (crossfadeInProgress) {
            if (reason == REASON_DIRECTOR_RESET) {
                if (autoAdvanceCrossfadeActive) {
                    if (queueAdvancedByMonitor) {
                        // The queue already advanced, letting this through would skip a track.
                        logDebug(() -> "stopVideo(5): auto-advance + queue already advanced, BLOCKING natural-end");
                        return true;
                    }
                    return false;
                }
                handleChainedSkip(atadInstance);
                return false;
            }
            // These load the next track onto the new player.
            logDebug(() -> "stopVideo/" + stopReasonName(reason) + ": ALLOW, 9.x native cycle (crossfade in progress)");
            return false;
        }

        if (reason != REASON_DIRECTOR_RESET) {
            if (reason == lastLoggedReason) {
                suppressedReasonCount++;
            } else {
                if (suppressedReasonCount > 0) {
                    logDebug(() -> "  (suppressed " + suppressedReasonCount
                                        + " duplicate reason=" + lastLoggedReason + " entries)");
                }
                logDebug(() -> "stopVideo reason=" + reason + ", not a skip, ignoring");
                lastLoggedReason = reason;
                suppressedReasonCount = 0;
            }
            return false;
        }
        lastLoggedReason = -1;
        suppressedReasonCount = 0;

        if (System.currentTimeMillis() < manualToggleSuppressionUntil) {
            logDebug(() -> "stopVideo(5): skip, within manual toggle suppression window");
            return false;
        }

        if (isCrossfadePaused || getCrossfadeDurationMs() <= 0) {
            logDebug(() -> "stopVideo(5): skip [paused=" + isCrossfadePaused
                    + " inVideo=" + isCurrentlyInVideoMode() + "]");
            return false;
        }

        if (isFromTaskRemoval()) {
            logDebug(() -> "stopVideo(5): skip, triggered by onTaskRemoved (activity killed)");
            return false;
        }

        try {
            PlayerCoordinatorAccess coordinator = getCoordinatorFromAtad(atadInstance);
            if (coordinator == null) {
                // getCoordinatorFromAtad already logged why.
                logDebug(() -> "stopVideo(5): skip, no coordinator for the current track");
                return false;
            }

            ExoPlayerAccess currentExo = (ExoPlayerAccess) coordinator.patch_getExoPlayer();
            if (currentExo == null) {
                logError(() -> "Coordinator ExoPlayer is null");
                return false;
            }

            final boolean isAutoAdvance = isAutoAdvanceStop(currentExo);
            if (isAutoAdvance) {
                // The skip the monitor asked for has arrived. It does not always pass
                // through playNext, which also clears it, and a flag left set skips every later
                // pause fade.
                monitorTriggeredSkip = false;
            }

            if (isTrackCrossfadeDisabled(isAutoAdvance)) {
                logDebug(() -> "stopVideo(5): skip, " + (isAutoAdvance
                        ? "auto-advance crossfade disabled or end of song sleep timer"
                        : "manual skip crossfade disabled"));
                return false;
            }

            // The monitor is already fading the outgoing out, the natural transition creates the incoming.
            if (isAutoAdvance && autoAdvanceCrossfadeActive) {
                logDebug(() -> "9.x: volume-fade auto-advance, allowing stopVideo(5) (outgoing fade running)");
                return false;
            }
            // A pre-started fade-out keeps running on its own player, the skip has a new outgoing.
            if (!isAutoAdvance && autoAdvanceCrossfadeActive) {
                autoAdvanceCrossfadeActive = false;
                queueAdvancedByMonitor = false;
                outgoingFadePreStarted = false;
                logDebug(() -> "9.x: manual skip aborted volume-fade, proceeding with normal crossfade");
            }

            boolean wasInVideoMode = isCurrentlyInVideoMode();

            logDebug(() -> "stopVideo(5): STARTING crossfade [paused=" + isCrossfadePaused
                        + " wasInVideo=" + wasInVideoMode
                        + "]");

            int currentState = currentExo.patch_getPlaybackState();
            logDebug(() -> "Current player state=" + currentState
                    + " class=" + currentExo.getClass().getName());

            if (wasInVideoMode) {
                forceAudioModeIfNeeded();
                logDebug(() -> "Silent audio mode set BEFORE factory (video->audio, no nmi broadcast)");
            }

            ExoPlayerAccess newExo = createNewPlayer(coordinator);
            if (newExo == null) return false;

            beginCrossfade(coordinator, currentExo, newExo);
            if (isAutoAdvance) {
                markAutoAdvance(currentExo);
            }
            swapCoordinatorPlayer(coordinator, currentExo, newExo);

            // A pauseVideo right before this stop is part of the skip, not a user pause,
            // which comes seconds before picking another song.
            long msSincePause = System.currentTimeMillis() - lastPauseVideoMs;
            boolean outgoingWasPlaying = playerIsPlaying || msSincePause < PAUSE_TO_STOP_INTERNAL_WINDOW_MS;
            logDebug(() -> "outgoing re-enable check: playerIsPlaying=" + playerIsPlaying
                    + " msSincePause=" + msSincePause + "ms -> wasPlaying=" + outgoingWasPlaying);
            try {
                if (outgoingWasPlaying) {
                    currentExo.patch_setPlayWhenReady(true);
                    currentExo.patch_setVolume(outgoingAppVolume);
                    logDebug(() -> "9.x: re-enabled outgoing player @" + System.identityHashCode(currentExo));
                } else {
                    currentExo.patch_setVolume(0.0f);
                    logDebug(() -> "9.x: outgoing player was paused (genuine), keeping silent @"
                            + System.identityHashCode(currentExo));
                }
            } catch (Exception e) {
                logWarn(()-> "9.x: could not configure outgoing player: " + e.getMessage());
            }

            if (isAutoAdvance && outgoingWasPlaying) {
                outgoingAwaitingLoad = currentExo;
            }

            pollForNewTrackReady(newExo);
            // The native stop chain loads the track onto the new player.
            return false;

        } catch (Exception e) {
            logError(()-> "onBeforeStopVideo error", e);
            resetCrossfade();
            return false;
        }
    }

    private static void handleChainedSkip(Object atadInstance) {
        // A stop while the shadow loads belongs to that load, and is not a skip.
        if (seekShadowLoading) return;

        // Before the checks below, since a song picked on a watch can come with the activity
        // stopped, and right after its seek.
        if (isSeekShadow(pendingInPlayer)) {
            skipDuringSeek();
            return;
        }

        // Teardown sends bursts of stopVideo(5). Players created for them never get READY,
        // and onActivityDestroy cleans up the running crossfade.
        if (!activityRunning) {
            logInfo(() -> "CHAINED SKIP suppressed, activity not running (likely teardown)");
            return;
        }
        logDebug(() -> "stopVideo(5): CHAINED SKIP, deferring demotion until READY");

        long elapsed = System.currentTimeMillis() - swapStartTimeMs;
        if (elapsed < INTERNAL_CALL_WINDOW_MS) {
            logDebug(() -> "9.x: internal second stopVideo(5) after " + elapsed
                            + "ms, allowing through");
            return;
        }

        if (isCrossfadePaused || getCrossfadeDurationMs() <= 0) {
            logDebug(() -> "Chained skip: crossfade now paused, aborting crossfade");
            abortCrossfadeNow();
            return;
        }

        try {
            PlayerCoordinatorAccess coordinator = activeCoordinator;
            if (coordinator == null) {
                coordinator = getCoordinatorFromAtad(atadInstance);
                if (coordinator == null) {
                    // getCoordinatorFromAtad already logged why.
                    logDebug(() -> "Chained skip: no coordinator for the current track, aborting");
                    abortCrossfadeNow();
                    return;
                }
            }

            // The app loads the next track onto the coordinator's player. A new player for each skip
            // opens audio effect sessions faster than equalizers let go of the closed ones.
            if (pendingInPlayer != null) {
                logDebug(() -> "Chained skip: reusing pending @" + System.identityHashCode(pendingInPlayer));
                awaitNextLoad();
                return;
            }
            ExoPlayerAccess fadingIn = crossfadeInPlayer;
            if (fadingIn != null && currentFadeInVolume < FADE_IN_REUSE_VOLUME) {
                logDebug(() -> "Chained skip: reusing fading in @" + System.identityHashCode(fadingIn));
                // Also ends its fade in.
                crossfadeInPlayer = null;
                currentFadeInVolume = 0.0f;
                fadingIn.patch_setVolume(0.0f);
                pendingInPlayer = fadingIn;
                pendingLoadIssued = false;
                pollForNewTrackReady(fadingIn);
                return;
            }

            ExoPlayerAccess newExo = createNewPlayer(coordinator);
            if (newExo == null) {
                logError(() -> "Chained skip: factory failed, aborting crossfade");
                abortCrossfadeNow();
                return;
            }

            newExo.patch_setVolume(0.0f);
            pendingInPlayer = newExo;
            activeCoordinator = coordinator;

            swapCoordinatorPlayer(coordinator, null, newExo);

            // The native stop chain loads the track onto the new player after this.
            pendingLoadIssued = false;
            pollForNewTrackReady(newExo);
        } catch (Exception e) {
            logError(()-> "handleChainedSkip error", e);
            abortCrossfadeNow();
        }
    }

    private static void beginCrossfade(PlayerCoordinatorAccess coordinator,
                                       ExoPlayerAccess outgoing, ExoPlayerAccess incoming) {
        incoming.patch_setVolume(0.0f);
        outgoingAppVolume = coordinator.patch_getVolume();
        pendingOutPlayer = outgoing;
        pendingInPlayer = incoming;
        activeCoordinator = coordinator;
        crossfadeInProgress = true;
        swapStartTimeMs = System.currentTimeMillis();
        // Cleared here, before the load: some paths load before they start polling.
        pendingLoadIssued = false;
    }

    /**
     * The coordinator's offload listener does not move with the swap. Left on an outgoing
     * factory player its stop clears the queue, and without it on the incoming the
     * MediaSession never receives onIsPlayingChanged(true).
     */
    private static void swapCoordinatorPlayer(PlayerCoordinatorAccess coordinator,
                                              ExoPlayerAccess outgoing, ExoPlayerAccess incoming) {
        // In video mode the outgoing keeps rendering into the surface that is rebound for the
        // next track, and the failing video decoder stops its audio as well.
        if (outgoing != null) {
            try {
                outgoing.patch_setVideoSurface(null);
            } catch (Exception e) {
                logWarn(() -> "swap: clearing outgoing video surface failed: " + e.getMessage());
            }
        }

        Object listener = null;
        try {
            listener = coordinator.patch_getCoordinatorListener();
            if (listener != null && outgoing != null) {
                outgoing.patch_removeDirectListener(listener);
            }
        } catch (Exception e) {
            logWarn(() -> "swap: removing coordinator listener failed: " + e.getMessage());
        }

        coordinator.patch_setPlayerWithBindings(incoming);
        logDebug(() -> "swap: coordinator -> @" + System.identityHashCode(incoming)
                + " (from @" + System.identityHashCode(outgoing) + ")");

        if (listener != null) {
            try {
                incoming.patch_addDirectListener(listener);
            } catch (Exception e) {
                logWarn(() -> "swap: adding coordinator listener failed: " + e.getMessage());
            }
        }
        VideoSurfaceAccess surface = (VideoSurfaceAccess) coordinator.patch_getVideoSurface();
        if (surface != null) {
            surface.patch_setPlayerReference(incoming);
        }
    }

    /**
     * If a stop is the end of the song, or the skip the monitor asked for, and not a manual skip.
     */
    private static boolean isAutoAdvanceStop(ExoPlayerAccess outgoing) {
        // Checked first. With fades of 5 s or longer the remaining time exceeds the threshold,
        // and the stop would be taken for a manual skip.
        if (queueAdvancedByMonitor) {
            logDebug(() -> "stopVideo(5): AUTO-ADVANCE, queue advanced by the monitor");
            return true;
        }
        try {
            // The natural end can fire before the monitor does.
            final long position = outgoing.patch_getCurrentPosition();
            final long duration = outgoing.patch_getDuration();
            final boolean atEnd = isAtTrackEnd(position, duration);
            logDebug(() -> "stopVideo(5): pos=" + position + "ms dur=" + duration
                    + "ms -> " + (atEnd ? "AUTO-ADVANCE" : "MANUAL SKIP"));
            return atEnd;
        } catch (Exception e) {
            logWarn(() -> "Could not read position/duration, assuming manual skip", e);
            return false;
        }
    }

    /**
     * If the settings do not allow a crossfade for this kind of track change.
     */
    private static boolean isTrackCrossfadeDisabled(boolean isAutoAdvance) {
        return isAutoAdvance
                ? !Settings.CROSSFADE_ON_AUTO_ADVANCE.get() || sleepTimerEndOfTrack
                : !Settings.CROSSFADE_ON_SKIP.get();
    }

    /**
     * The outgoing ends during the fade, and its onEnded would be routed to the incoming and
     * advance the queue again. A manual skip keeps it attached.
     */
    private static void markAutoAdvance(ExoPlayerAccess outgoing) {
        autoAdvanceCrossfadeActive = true;
        try {
            outgoing.patch_detachCwhFromEventDispatch();
        } catch (Exception e) {
            logWarn(() -> "markAutoAdvance: detaching cwh failed on @" + System.identityHashCode(outgoing), e);
        }
    }

    /**
     * Started when the load is issued, not at READY: the new player loads cold, which can take
     * longer than the outgoing has left, so waiting for READY would shorten or skip the fade-out.
     */
    private static void preStartOutgoingFadeOut(ExoPlayerAccess outgoing) {
        long duration = getCrossfadeDurationMs();
        fadingOutPlayers.add(new FadingPlayer(outgoing, duration, Engine.plainFade()));
        outgoingFadePreStarted = true;
        ensureFadingLoopRunning();
        logDebug(() -> "pre-started outgoing fade-out @" + System.identityHashCode(outgoing)
                + " over " + duration + "ms");
    }

    /**
     * The player the pending player takes over from.
     */
    @Nullable
    private static ExoPlayerAccess getOutgoingPlayer() {
        ExoPlayerAccess outgoing = pendingOutPlayer;
        return outgoing != null ? outgoing : crossfadeInPlayer;
    }

    /**
     * Injection point. A SABR stream is played from the buffer of its playback. The app closes that
     * when the next song loads, and the outgoing would fall silent within a second (#2748).
     *
     * @return True to keep the playback open until its player is released.
     */
    public static boolean onBeforeClosePlayback(Object playback) {
        if (playback == heldPlaybackClosing) return false;
        // Closed again while its player still fades out.
        if (heldPlaybacks.containsKey(playback)) return true;
        if (pendingInPlayer == null) return false;
        ExoPlayerAccess outgoing = getOutgoingPlayer();
        if (outgoing == null) return false;

        heldPlaybacks.put(playback, outgoing);
        logDebug(() -> "Holding playback @" + System.identityHashCode(playback)
                + " open for @" + System.identityHashCode(outgoing));
        return true;
    }

    /**
     * A player whose playback was closed gets no more media, so it can fade out but not play on.
     */
    private static boolean isPlaybackHeld(@Nullable ExoPlayerAccess player) {
        return player != null && heldPlaybacks.containsValue(player);
    }

    private static void closeHeldPlaybacks(ExoPlayerAccess player) {
        List<Object> playbacks = new ArrayList<>();
        synchronized (heldPlaybacks) {
            heldPlaybacks.forEach((playback, holder) -> {
                if (holder == player) playbacks.add(playback);
            });
            playbacks.forEach(heldPlaybacks::remove);
        }
        for (Object playback : playbacks) {
            heldPlaybackClosing = playback;
            try {
                ((Closeable) playback).close();
            } catch (Exception e) {
                logWarn(() -> "Could not close held playback", e);
            } finally {
                heldPlaybackClosing = null;
            }
        }
    }

    private static ExoPlayerAccess createNewPlayer(PlayerCoordinatorAccess coordinator) {
        try {
            SessionAccess session = (SessionAccess) coordinator.patch_getSession();
            PlayerFactoryAccess factory = session == null ? null : (PlayerFactoryAccess) session.patch_getFactory();
            Object loadControl = coordinator.patch_getLoadControl();
            SharedStateAccess sharedState = (SharedStateAccess) coordinator.patch_getSharedState();
            SharedCallbackAccess sharedCallback = (SharedCallbackAccess) coordinator.patch_getSharedCallback();
            if (factory == null || loadControl == null || sharedState == null || sharedCallback == null) {
                logError(() -> "createNewPlayer: missing session=" + (session != null)
                        + " factory=" + (factory != null) + " loadControl=" + (loadControl != null)
                        + " sharedState=" + (sharedState != null) + " sharedCallback=" + (sharedCallback != null));
                return null;
            }
            activeSharedCallback = sharedCallback;

            Object oldTimeline = sharedState.patch_getTimeline();
            Object oldCqb = sharedCallback.patch_getCqb();
            logDebug(() -> "Pre-factory shared state: cqb=" + (oldCqb != null));
            sharedState.patch_setTimeline(null);
            sharedCallback.patch_setCqb(null);

            ExoPlayerAccess newExo = createPlayerViaFactory(factory, coordinator, loadControl);
            if (newExo == null) {
                logError(() -> "Factory returned null, restoring");
                sharedState.patch_setTimeline(oldTimeline);
                sharedCallback.patch_setCqb(oldCqb);
                return null;
            }

            Object postTimeline = sharedState.patch_getTimeline();
            Object postCqb = sharedCallback.patch_getCqb();
            logDebug(() -> "Post-factory shared state: cqb=" + (postCqb != null)
                    + " newExo=" + System.identityHashCode(newExo));
            if (postTimeline == null) {
                logWarn(()-> "Factory did not re-set timeline (expected on 9.x, field is final, restoring)");
                sharedState.patch_setTimeline(oldTimeline);
            }
            if (postCqb == null) {
                logError(() -> "Factory failed to set cqb, aborting");
                sharedState.patch_setTimeline(oldTimeline);
                sharedCallback.patch_setCqb(oldCqb);
                return null;
            }

            return newExo;
        } catch (Exception e) {
            logError(()-> "createNewPlayer error", e);
            return null;
        }
    }

    /**
     * Injection point. Returns true to block the native call, which is then re-invoked
     * internally so the next track loads onto the new player.
     */
    public static boolean onBeforePlayNext(Object coordinatorInstance) {
        if (ADAPTIVE) {
            AdaptiveCrossfadePatch.onBeforePlayNext();
            return false;
        }
        cancelPauseFadeOnMain("playNext");

        if (!CROSSFADE_ENABLED) return false;

        if (!crossfadeInProgress && isAudioRoutedToCast()) {
            logDebug(() -> "playNext: skip, audio routed to cast/mirror (#1549)");
            return false;
        }

        // Its stopVideo(5) follows and ends the request.
        if (isSkipWithoutCrossfadeRequested()) {
            passSkipWithoutCrossfade("playNext");
            return false;
        }

        // The native call then fires stopVideo(5), where onBeforeStopVideo starts the crossfade.
        if (monitorTriggeredSkip) {
            monitorTriggeredSkip = false;
            logDebug(() -> "PlayNext: monitor-triggered, allowing the native call (its stopVideo(5) starts the crossfade)");
            return false;
        }

        if (internalPlayNext) {
            internalPlayNext = false;
            return false;
        }

        logDebug(() -> "onBeforePlayNext called [crossfading=" + crossfadeInProgress
                + " autoAdvance=" + autoAdvanceCrossfadeActive + "]");
        tryAttachLongPressHandler();

        if (isCrossfadePaused || getCrossfadeDurationMs() <= 0) {
            return false;
        }
        if (crossfadeInProgress) {
            if (autoAdvanceCrossfadeActive) {
                // Gapless playback calls this again after the monitor, which would load the
                // track after next onto the incoming player.
                logDebug(() -> "PlayNext: auto-advance crossfade in progress, blocking duplicate native call");
                return true;
            }
            return false;
        }

        if (isTrackCrossfadeDisabled(true)) {
            logDebug(() -> "PlayNext: skip, auto-advance crossfade disabled or end of song sleep timer");
            return false;
        }

        try {
            boolean wasInVideoMode = isCurrentlyInVideoMode();

            PlayerCoordinatorAccess coordinator =
                    (PlayerCoordinatorAccess) coordinatorInstance;

            ExoPlayerAccess currentExo = (ExoPlayerAccess) coordinator.patch_getExoPlayer();
            if (currentExo == null) return false;

            int currentState = currentExo.patch_getPlaybackState();
            logDebug(() -> "PlayNext: current player state=" + currentState
                        + " wasInVideo=" + wasInVideoMode);

            ExoPlayerAccess newExo = createNewPlayer(coordinator);
            if (newExo == null) return false;

            beginCrossfade(coordinator, currentExo, newExo);
            autoAdvanceCrossfadeActive = true;
            swapCoordinatorPlayer(coordinator, currentExo, newExo);

            if (wasInVideoMode) {
                forceAudioModeIfNeeded();
                logDebug(() -> "PlayNext: forced audio mode for incoming track (was in video mode)");
            }

            // Advances the queue so the native loadVideo targets the new player.
            internalPlayNext = true;
            Object atad = lastAtadRef.get();
            if (atad instanceof MedialibPlayerAccess) {
                try {
                    ((MedialibPlayerAccess) atad).patch_playNextInQueue();
                } catch (Exception e) {
                    logWarn(()-> "PlayNext: re-invoke threw: " + e.getMessage());
                } finally {
                    internalPlayNext = false;
                }
                try {
                    newExo.patch_setVolume(0.0f);
                    logDebug(() -> "PlayNext: volume re-enforced to 0 after native");
                } catch (Exception e) {
                    logWarn(() -> "PlayNext: failed to re-enforce zero volume", e);
                }
            } else {
                internalPlayNext = false;
                logWarn(()-> "PlayNext: atad ref lost, cannot re-invoke native");
            }

            logDebug(() -> "PlayNext: old player preserved, polling for new track ready");
            pollForNewTrackReady(newExo);
            return true;

        } catch (Exception e) {
            logError(()-> "onBeforePlayNext error", e);
            resetCrossfade();
            return false;
        }
    }

    static volatile boolean sleepTimerEndOfTrack = false;

    /**
     * Injection point.
     */
    public static void onSleepTimerStateChanged(Object state) {
        boolean endOfTrack = state instanceof Enum<?> e && "ACTIVE_END_OF_TRACK".equals(e.name());
        if (endOfTrack != sleepTimerEndOfTrack) {
            sleepTimerEndOfTrack = endOfTrack;
            logInfo(() -> "onSleepTimerStateChanged: endOfTrack=" + endOfTrack);
        }
    }

    static volatile boolean repeatSingleActive = false;
    static volatile boolean repeatQueueActive = false;
    private static volatile Object lastLoadDescriptor = null;

    /**
     * Injection point.
     */
    public static void onLoopStateChanged(Object loopState) {
        try {
            // On 9.40+, this callback handles multiple event types. Update the cached
            // repeat state only for recognized loop states, identified by enum name.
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
                logInfo(() -> "onLoopStateChanged: repeatSingleActive=" + single
                        + " (loop state=" + state.name() + ")");
                if (Engine.ENABLED) TrackLibrary.repeatChanged();
            }
        } catch (Exception e) {
            logWarn(() -> "onLoopStateChanged error: " + e.getMessage());
        }
    }

    /**
     * Injection point.
     */
    public static void onBeforeLoadVideo(Object newAtzqInstance, Object descriptor) {
        if (ADAPTIVE) {
            AdaptiveCrossfadePatch.onBeforeLoadVideo(newAtzqInstance);
            return;
        }
        if (newAtzqInstance != null) {
            lastAtadRef = new WeakReference<>(newAtzqInstance);
        }
        onLoadVideoPauseFade(newAtzqInstance);

        if (descriptor != null) {
            lastLoadDescriptor = descriptor;
        }

        // Playback that starts without playVideo, such as a media button or the lock screen after
        // the process was killed, would reach the end of its first song with no monitor, so the next
        // song would only fade in after silence. Posted, so it runs once the player has the track.
        if (CROSSFADE_ENABLED && !crossfadeInProgress && !seekShadowLoading) {
            mainHandler.post(() -> {
                if (crossfadeInProgress || seekShadowLoading) return;
                logDebug(() -> "onBeforeLoadVideo: starting auto-advance monitor for the loaded track");
                startAutoAdvanceMonitor();
            });
        }

        // Content is on its way, so the idle recovery must not abandon a slow load.
        if (crossfadeInProgress) {
            pendingLoadIssued = true;
            ExoPlayerAccess outgoing = outgoingAwaitingLoad;
            if (outgoing != null) {
                outgoingAwaitingLoad = null;
                preStartOutgoingFadeOut(outgoing);
            }
        }
        logDebug(() -> "onBeforeLoadVideo medialibPlayer=@" + System.identityHashCode(newAtzqInstance)
                + " descriptor=@" + System.identityHashCode(descriptor)
                + " crossfadeInProgress=" + crossfadeInProgress
                + " autoAdvActive=" + autoAdvanceCrossfadeActive
                + " repeatSingle=" + repeatSingleActive);
    }

    private static long lastPauseEventMs = 0;
    private static long lastPlayEventMs = 0;
    static final long EVENT_DEDUP_WINDOW_MS = 100;
    private static volatile long lastPauseVideoMs = System.currentTimeMillis();
    /**
     * A skip calls pauseVideo 10 to 50 ms before stopVideo, a user pause comes seconds earlier.
     */
    private static final long PAUSE_TO_STOP_INTERNAL_WINDOW_MS = 500;

    // region Pause and resume fade, of both engines

    // Stoppage reasons, named after the app's own STOPPAGE_* names. Only pauses a person asked
    // for, directly or through another app taking audio focus, fade. Seeks, player switches,
    // errors and resets pause at once. Unplugged headphones pause ExoPlayer directly and never
    // reach pauseVideo.
    private static final int STOPPAGE_USER_INTENT = 2;
    private static final int STOPPAGE_AUDIO_FOCUS = 4;
    /**
     * The player controls, media keys and the MediaSession all pause with this reason.
     */
    private static final int STOPPAGE_GENERIC_PAUSE = 19;
    private static final int STOPPAGE_STILL_WATCHING_PROMPT = 43;
    private static final int STOPPAGE_SLEEP_TIMER_END = 44;

    private static final int STATE_BUFFERING = 2;

    /**
     * Set while the held-back pause is called, so the hook lets it through.
     */
    static boolean pauseFadeBypass = false;
    /**
     * Null while the fade is of a crossfade that plays without the player, see {@link #pauseFadeVoices}.
     */
    static ExoPlayerAccess pauseFadePlayer = null;
    private static PlayerCoordinatorAccess pauseFadeCoordinator = null;
    private static WeakReference<Object> pauseFadeAtadRef = new WeakReference<>(null);
    static int pauseFadeReason = 0;
    // Volatile, the adaptive engine reads these on the playback thread.
    static volatile boolean pauseFadeRunning = false;
    static volatile boolean pauseFadingOut = false;
    /**
     * Only in the adaptive engine: the fade is of the songs its output plays between two songs,
     * while the player is silent.
     */
    static volatile boolean pauseFadeVoices = false;
    /**
     * Only in the adaptive engine: the fade in is a fade out turned around, which goes back up
     * the curve it came down.
     */
    private static boolean pauseFadeTurned = false;
    /**
     * If the player itself is turned down. The adaptive engine turns down its output instead
     * once that plays.
     */
    private static boolean pauseFadePlayerFaded = false;
    private static long pauseFadeStartMs = 0;
    private static float pauseFadeStartLevel = 1.0f;
    /**
     * Length of the running fade. A fade out is as much shorter as its start is quieter, so a
     * pause early in a fade in is not held back by a slow fade of near silence.
     */
    static long pauseFadeDurationMs = 0;
    /**
     * Below this level a pause goes through at once: there is nothing audible to fade.
     */
    private static final float PAUSE_FADE_AUDIBLE_LEVEL = 0.05f;
    /**
     * A pause fade ends this long before the song, so the pause lands before the song ends.
     */
    private static final long PAUSE_FADE_END_MARGIN_MS = 300;
    /**
     * A fade shorter than this is not heard, so the pause goes through at once.
     */
    private static final long MIN_PAUSE_FADE_MS = 100;
    /**
     * Pause fade ticks, about one frame, so the volume falls and rises in small steps.
     */
    private static final long PAUSE_FADE_TICK_MS = 16;
    /**
     * The volume stays at zero this long before the held pause goes through, so the silence
     * reaches the output first. Pausing at the last step of the fade would cut it off.
     */
    private static final long PAUSE_SILENCE_HOLD_MS = 40;
    /**
     * Set once the fade out reached zero, while the silence is held before the pause.
     */
    private static boolean pauseFadeSilenceReached = false;
    /**
     * A fade in starts as far back as the audio started, at most this much.
     */
    private static final long RESUME_RAMP_BACKDATE_MAX_MS = 100;
    /**
     * The fraction of the app's volume the faded player plays at.
     */
    static float pauseFadeLevel = 1.0f;
    /**
     * A resumed player takes a moment to produce audio, longer over Bluetooth, so the fade in
     * holds the volume at zero until the position moves. Otherwise, the ramp ends before it is heard.
     */
    private static boolean pauseFadeWaitingForAudio = false;
    private static long pauseFadeResumePositionMs = 0;
    private static long pauseFadeWaitStartMs = 0;
    /**
     * Position movement that counts as audio playing.
     */
    private static final long RESUME_AUDIO_STARTED_POSITION_MS = 40;
    /**
     * Starts the ramp anyway if the position never moves, so the track is not left silent.
     */
    private static final long RESUME_AUDIO_WAIT_TIMEOUT_MS = 2000;
    /**
     * At startup the app reloads the saved track and plays it without playVideo, after a cold
     * buffer that takes longer.
     */
    private static final long STARTUP_RESUME_WAIT_TIMEOUT_MS = 8000;
    private static boolean pauseFadeFirstLoad = true;
    /**
     * The running fade in is the startup resume, which does not fade a track that starts over.
     */
    private static boolean pauseFadeStartupResume = false;
    /**
     * Whether playback is running, so a repeated playVideo while playing does not fade in from
     * silence. Starts false, since nothing plays until the first playVideo.
     */
    static boolean pauseFadeTrackPlaying = false;
    /**
     * A play right after a load starts a new track, or the same one over, which does not fade in.
     */
    static long pauseFadeLastLoadMs = 0;
    private static final long RESUME_AFTER_LOAD_WINDOW_MS = 1000;
    /**
     * A play this close to the start of the track starts it over, which does not fade in.
     */
    private static final long RESUME_MIN_POSITION_MS = 1000;
    private static final int STATE_ENDED_PLAYER = 4;
    private static boolean noisyReceiverRegistered = false;

    /**
     * Unplugged headphones and a disconnected Bluetooth device pause ExoPlayer directly, not
     * through pauseVideo, so the next resume would otherwise count as already playing.
     */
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
            // Only the system can send this broadcast, so it needs no exported flag.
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

    /**
     * The player that is playing for this medialib player, or null for streams played by the
     * Android framework MediaPlayer, which have no coordinator.
     */
    private static ExoPlayerAccess getPlayingExoPlayer(Object atadInstance, PlayerCoordinatorAccess[] coordinatorOut) {
        if (atadInstance == null) return null;
        PlayerCoordinatorAccess coordinator = getCoordinatorFromAtad(atadInstance, false);
        if (coordinator == null) return null;
        Object player = coordinator.patch_getExoPlayer();
        if (!(player instanceof ExoPlayerAccess exoPlayer)) return null;
        coordinatorOut[0] = coordinator;
        return exoPlayer;
    }

    static void applyPauseFadeVolume(float level) {
        pauseFadeLevel = level;
        final boolean onOutput = ADAPTIVE && SingleOutput.setLevel(level);
        ExoPlayerAccess player = pauseFadePlayer;
        PlayerCoordinatorAccess coordinator = pauseFadeCoordinator;
        if (player == null || coordinator == null) return;
        if (onOutput && !pauseFadePlayerFaded) return;
        player.patch_setVolume((onOutput ? 1.0f : level) * coordinator.patch_getVolume());
        pauseFadePlayerFaded = !onOutput && level < 1.0f;
    }

    /**
     * Stops a running fade and puts the volume back, for when playback changes under it.
     * A held-back pause is dropped, since a stop or new track replaces it.
     */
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
        if (ADAPTIVE) PlayerPause.sendAfterThis();
        try {
            applyPauseFadeVolume(1.0f);
        } catch (Exception e) {
            logWarn(() -> "Pause fade: could not restore volume", e);
        }
        pauseFadePlayer = null;
        pauseFadeCoordinator = null;
    }

    static void endPauseFadeTick() {
        pauseFadeRunning = false;
        pauseFadeSilenceReached = false;
        mainHandler.removeCallbacks(PAUSE_FADE_TICK);
    }

    /**
     * For a stop, a new track or a skip. ExoPlayer is used from the main thread.
     */
    static void cancelPauseFadeOnMain(String why) {
        if (!pauseFadeRunning && pauseFadeLevel >= 1.0f) return;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            cancelPauseFade(why);
        } else {
            mainHandler.post(() -> cancelPauseFade(why));
        }
    }

    /**
     * @param player Null to fade what the adaptive engine plays without the player.
     */
    static void startPauseFade(@Nullable ExoPlayerAccess player, @Nullable PlayerCoordinatorAccess coordinator,
                               @Nullable Object atadInstance, boolean fadeOut, int reason) {
        if (player != pauseFadePlayer) {
            // A different player starts from the full volume the app gave it.
            pauseFadeLevel = 1.0f;
        }
        pauseFadePlayer = player;
        pauseFadeCoordinator = coordinator;
        pauseFadeAtadRef = new WeakReference<>(atadInstance);
        pauseFadeReason = reason;
        pauseFadingOut = fadeOut;
        pauseFadeStartLevel = fadeOut ? pauseFadeLevel : (pauseFadeRunning ? pauseFadeLevel : 0.0f);
        pauseFadeDurationMs = fadeOut
                ? Math.round(getPauseFadeDurationMs() * pauseFadeStartLevel)
                : getPauseFadeDurationMs();
        pauseFadeStartMs = SystemClock.uptimeMillis();
        pauseFadeSilenceReached = false;
        pauseFadeVoices = player == null;
        pauseFadeTurned = false;
        mainHandler.removeCallbacks(SILENT_PAUSE_WATCH);

        // Reversing a fade out keeps going from the audible level, since audio is already playing.
        // A fade in that still waits for audio keeps waiting.
        pauseFadeWaitingForAudio = !fadeOut && player != null && (!pauseFadeRunning || pauseFadeWaitingForAudio);
        if (pauseFadeWaitingForAudio) {
            // Silent before the player starts, so the first buffer does not play at full volume.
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
                        // The app can set the volume while it starts the player.
                        applyPauseFadeVolume(0.0f);
                        mainHandler.postDelayed(this, PAUSE_FADE_TICK_MS);
                        return;
                    }
                    pauseFadeWaitingForAudio = false;

                    if (pauseFadeStartupResume) {
                        pauseFadeStartupResume = false;
                        if (started) pauseFadeTrackPlaying = true;
                        // A track that starts from the beginning is not a resume, and a track
                        // loaded paused is not heard, so both get their volume back at once.
                        if (!started || position < RESUME_MIN_POSITION_MS + RESUME_AUDIO_STARTED_POSITION_MS * 5) {
                            logDebug(() -> "Pause fade: startup load " + (started
                                    ? "starts over at " + position + "ms" : "did not play")
                                    + ", no fade");
                            cancelPauseFade("startup load is not a resume");
                            return;
                        }
                    }
                    // The ramp starts where the audio did, so it is not heard late. The quadratic
                    // ramp is still near silent that far in.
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
                // Out is equal power, the same shape as the default crossfade curve. In is
                // quadratic, because equal power rises so steeply from silence that it sounds
                // like no fade at all.
                float level = pauseFadingOut ? start * (float) Math.cos(t * Math.PI / 2.0)
                        : pauseFadeTurned ? (float) Math.cos(Math.acos(start) * (1.0f - t))
                        : start + (1.0f - start) * t * t;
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
                    finishHeldPause();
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
                if (pauseFadingOut) finishHeldPause();
            }
        }
    };

    /**
     * Makes the pause the hook held back. The volume stays at zero until playback resumes.
     */
    private static void finishHeldPause() {
        if (ADAPTIVE) {
            AdaptiveCrossfadePatch.finishFadedPause("fade out complete");
            return;
        }
        Object atad = pauseFadeAtadRef.get();
        int reason = pauseFadeReason;
        if (!(atad instanceof MedialibPlayerAccess medialibPlayer)) {
            logWarn(() -> "Pause fade: medialib player is gone, cannot pause");
            cancelPauseFade("medialib player gone");
            return;
        }
        logDebug(() -> "Pause fade: fade out complete, pausing with reason " + reason);
        pauseFadeBypass = true;
        try {
            medialibPlayer.patch_pauseVideo(reason);
        } finally {
            pauseFadeBypass = false;
        }
        watchSilentPause();
    }

    // Playback can resume without playVideo. After a transient audio focus loss, such as a call
    // or a notification sound, the app restarts its player directly. The paused player is silent,
    // so it would play on at zero volume. The watch notices the position moving and fades in.

    private static final long SILENT_WATCH_FAST_MS = 50;
    private static final long SILENT_WATCH_SLOW_MS = 250;
    /**
     * Transient focus losses are mostly short, so the watch is quick at first.
     */
    private static final long SILENT_WATCH_FAST_PERIOD_MS = 30_000;
    /**
     * How much more a position may move than the time between polls and still count as playing.
     * A seek while paused moves it much further.
     */
    private static final long SILENT_WATCH_SLACK_MS = 100;
    private static long silentWatchStartMs = 0;
    private static long silentWatchLastPollMs = 0;
    private static long silentWatchLastPositionMs = -1;
    private static int silentWatchAdvances = 0;

    /**
     * Watches a player paused at zero volume until it plays again or the fade state is dropped.
     */
    static void watchSilentPause() {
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

                // Two polls in a row moving with the clock: playing, not a seek.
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

    static void resumedWithoutPlayVideo(ExoPlayerAccess player) {
        pauseFadeTrackPlaying = true;
        if (!Settings.CROSSFADE_RESUME_FADE.get() || isCrossfadeOnOtherPlayer() || isAudioRoutedToCast()) {
            endPauseFadeOnResume("resumed without playVideo");
            return;
        }
        logDebug(() -> "Pause fade: playback resumed without playVideo, fading in");
        startPauseFade(player, pauseFadeCoordinator, pauseFadeAtadRef.get(), false, 0);
        // The audio is already playing, so the ramp starts now.
        pauseFadeWaitingForAudio = false;
        pauseFadeStartMs = SystemClock.uptimeMillis();
    }

    /**
     * If a crossfade plays that a fade of the playing player does not reach.
     */
    private static boolean isCrossfadeOnOtherPlayer() {
        return ADAPTIVE ? !SingleOutput.plays() && SkipBridge.audible() : crossfadeInProgress;
    }

    /**
     * Puts the volume back for a resume that does not fade in. The adaptive engine turns a
     * running fade out around instead, so the volume does not jump.
     */
    static void endPauseFadeOnResume(String why) {
        final float level = pauseFadeLevel;
        if (!ADAPTIVE || !pauseFadeRunning || !pauseFadingOut || level <= 0.0f || level >= 1.0f) {
            cancelPauseFade(why);
            return;
        }
        startPauseFade(pauseFadePlayer, pauseFadeCoordinator, pauseFadeAtadRef.get(), false, 0);
        pauseFadeTurned = true;
        pauseFadeDurationMs = Math.round(getPauseFadeDurationMs() * Math.acos(level) / (Math.PI / 2.0));
        logDebug(() -> String.format(Locale.US, "Pause fade: turned around at %.2f (%s)", level, why));
    }

    /**
     * Holds back the pause and fades the volume out first.
     *
     * @return True if the pause is held back.
     */
    private static boolean holdPauseForFade(Object atadInstance, int reason) {
        if (!Settings.CROSSFADE_PAUSE_FADE.get()) return false;
        if (!isFadeablePauseReason(reason)) return false;
        // The fade runs on the main thread, and a crossfade aborts on pause instead.
        if (Looper.myLooper() != Looper.getMainLooper() || crossfadeInProgress) return false;
        if (isAudioRoutedToCast()) return false;

        if (pauseFadeRunning && pauseFadingOut) {
            // A second pause while the first one fades.
            pauseFadeReason = reason;
            return true;
        }
        if (ADAPTIVE && SingleOutput.voicesAlone()) return AdaptiveCrossfadePatch.fadeVoicesOut(reason);

        PlayerCoordinatorAccess[] coordinator = new PlayerCoordinatorAccess[1];
        ExoPlayerAccess player = getPlayingExoPlayer(atadInstance, coordinator);
        if (player == null || isCrossfadeOnOtherPlayer()) return false;

        if (player == pauseFadePlayer && pauseFadeRunning && !pauseFadingOut
                && (pauseFadeWaitingForAudio || pauseFadeLevel < PAUSE_FADE_AUDIBLE_LEVEL)) {
            // Paused before the resumed audio was heard, or right as the fade in began. It is
            // still near silent, so the pause goes through at once and the next resume fades in
            // from zero.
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
        // Nothing to fade, for example a pause the app repeats after the faded one.
        if (player == pauseFadePlayer && pauseFadeLevel <= 0.0f && !pauseFadeRunning) return false;
        // The crossfade's skip to the next song is on its way, which would replace a held pause.
        if (monitorTriggeredSkip || ADAPTIVE && AdaptiveCrossfadePatch.isEndSkipOnItsWay()) return false;

        // The fade ends before the song does. A song that ends during the fade goes on to the
        // next one, which drops the held pause and plays on.
        long maxFadeMs = Long.MAX_VALUE;
        long duration = player.patch_getDuration();
        // The adaptive engine can end the song early.
        if (ADAPTIVE) duration = GaplessTransition.endsAtMs(duration);
        if (duration > 0) {
            long mediaTime = duration - player.patch_getCurrentPosition();
            long remaining = ADAPTIVE
                    ? AdaptiveCrossfadePatch.toPlaybackTimeMs(player, mediaTime)
                    : toPlaybackTimeMs(player, mediaTime);
            maxFadeMs = remaining - PAUSE_FADE_END_MARGIN_MS;
            if (maxFadeMs < MIN_PAUSE_FADE_MS) {
                logDebug(() -> "Pause fade: only " + remaining + "ms of the song left, pausing at once");
                return false;
            }
        }

        startPauseFade(player, coordinator[0], atadInstance, true, reason);
        if (pauseFadeDurationMs > maxFadeMs) {
            long shortened = maxFadeMs;
            logDebug(() -> "Pause fade: shortened to " + shortened + "ms to end before the song");
            pauseFadeDurationMs = maxFadeMs;
        }
        if (ADAPTIVE) SingleOutput.playsOn();
        return true;
    }

    /**
     * Injection point. Returns true to hold back the pause while the volume fades out.
     */
    public static boolean onBeforePauseVideo(Object atadInstance, int reason) {
        if (ADAPTIVE) {
            AdaptiveCrossfadePatch.onBeforePauseVideo(atadInstance, reason);
            return false;
        }
        if (fadesPause(atadInstance, reason)) return true;

        onPauseVideo();
        return false;
    }

    /**
     * @return True if the pause waits until the volume faded out.
     */
    static boolean fadesPause(Object atadInstance, int reason) {
        if (!pauseFadeBypass) {
            try {
                if (holdPauseForFade(atadInstance, reason)) return true;
            } catch (Exception e) {
                logWarn(() -> "Pause fade: could not start, pausing now", e);
            }
            if (ADAPTIVE && pauseFadeRunning && pauseFadingOut) {
                // The app paused already, only the player plays on for the fade. Whatever comes
                // now, such as a seek, must find it paused.
                AdaptiveCrossfadePatch.finishFadedPause("unfaded pause, reason " + reason);
            } else if (pauseFadeRunning) {
                // A pause that does not fade, such as a seek, replaces a running fade.
                cancelPauseFade("unfaded pause, reason " + reason);
            }
        }

        // Seeks also pause internally, but they do not stop playback.
        if (isFadeablePauseReason(reason)) {
            pauseFadeTrackPlaying = false;
        }
        return false;
    }

    static void onStopVideoPauseFade(int reason) {
        if (!pauseFadeVoices) cancelPauseFadeOnMain("stopVideo(" + reason + ")");
        // A skip stops the track with a director reset, but playback goes on.
        if (reason != REASON_DIRECTOR_RESET) {
            pauseFadeTrackPlaying = false;
        }
    }

    static void onLoadVideoPauseFade(Object atadInstance) {
        if (!seekShadowLoading) {
            pauseFadeLastLoadMs = SystemClock.uptimeMillis();
        }
        if (!pauseFadeVoices) cancelPauseFadeOnMain("loadVideo");
        if (pauseFadeFirstLoad) {
            pauseFadeFirstLoad = false;
            if (Settings.CROSSFADE_RESUME_FADE.get()) {
                // Runs after the load, once the player has the track.
                mainHandler.post(() -> startStartupResumeFade(atadInstance));
            }
        }
    }

    /**
     * Fades in on every resume, but not when a crossfade brings in the next track, a new track
     * starts, a track starts over, or playback is already running.
     */
    static void onPlayVideoPauseFade(Object atadInstance) {
        if (Looper.myLooper() != Looper.getMainLooper()) return;

        boolean wasPlaying = pauseFadeTrackPlaying;
        pauseFadeTrackPlaying = true;

        if (!Settings.CROSSFADE_RESUME_FADE.get()) {
            // Puts the volume back after a faded pause.
            endPauseFadeOnResume("play");
            return;
        }
        registerNoisyReceiver();

        if (pauseFadeRunning && pauseFadeStartupResume) {
            // The startup resume already waits for this track to be heard.
            logDebug(() -> "Pause fade: play during the startup resume, still waiting for audio");
            return;
        }

        // Play pressed while a pause fades out: fade back up from the current level.
        boolean reversingFadeOut = pauseFadeRunning && pauseFadingOut;

        PlayerCoordinatorAccess[] coordinator = new PlayerCoordinatorAccess[1];
        ExoPlayerAccess player = getPlayingExoPlayer(atadInstance, coordinator);

        String skipReason = null;
        if (player == null) {
            skipReason = "no ExoPlayer";
        } else if (isCrossfadeOnOtherPlayer()) {
            skipReason = "crossfade in progress";
        } else if (isAudioRoutedToCast()) {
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
            startPauseFade(player, coordinator[0], atadInstance, false, 0);
        } else {
            String reasonFinal = skipReason;
            logDebug(() -> "Pause fade: no resume fade (" + reasonFinal + ")");
            cancelPauseFade("play");
        }
    }

    /**
     * At startup the app reloads the saved track and resumes it without playVideo. Fades it in
     * like any other resume. The tick drops the fade if the track starts from the beginning or
     * never plays.
     */
    private static void startStartupResumeFade(Object atadInstance) {
        try {
            if (!Settings.CROSSFADE_RESUME_FADE.get() || isCrossfadeOnOtherPlayer() || isAudioRoutedToCast()) {
                return;
            }
            PlayerCoordinatorAccess[] coordinator = new PlayerCoordinatorAccess[1];
            ExoPlayerAccess player = getPlayingExoPlayer(atadInstance, coordinator);
            if (player == null) return;

            logDebug(() -> "Pause fade: first load since startup, fading in if it resumes");
            registerNoisyReceiver();
            pauseFadeStartupResume = true;
            startPauseFade(player, coordinator[0], atadInstance, false, 0);
        } catch (Exception e) {
            logWarn(() -> "Pause fade: startup resume failed", e);
            cancelPauseFade("startup resume failed");
        }
    }

    // endregion

    // region Skip without crossfade

    /**
     * A requested skip must go through before this time. Skips are not tied to a call, so the
     * request expires instead of waiting for one that never comes.
     */
    private static volatile long skipWithoutCrossfadeUntilMs = 0;
    private static final long SKIP_WITHOUT_CROSSFADE_WINDOW_MS = 3000;

    /**
     * Makes the next skip, within a few seconds, cut straight to the next track. For skips the
     * person did not ask to hear, such as SoundProof skipping an AI artist: a crossfade would
     * play the skipped track for the whole fade.
     */
    public static void skipNextWithoutCrossfade() {
        skipWithoutCrossfadeUntilMs = SystemClock.uptimeMillis() + SKIP_WITHOUT_CROSSFADE_WINDOW_MS;
        logDebug(() -> "Skip without crossfade requested");
    }

    static boolean isSkipWithoutCrossfadeRequested() {
        return SystemClock.uptimeMillis() < skipWithoutCrossfadeUntilMs;
    }

    /**
     * Lets the requested skip through natively. A running crossfade is ended first, since the
     * track being skipped may be the one that is fading in.
     */
    private static void passSkipWithoutCrossfade(String where) {
        logInfo(() -> where + ": skip without crossfade, passing through natively");
        if (crossfadeInProgress) {
            abortCrossfadeNow();
        }
    }

    // endregion

    // region Cast disclaimer

    /**
     * Set while the held-back cast button click is repeated, so the hook lets it through.
     */
    private static boolean castDisclaimerBypass = false;

    /**
     * Injection point. Returns true to hold back the cast button click while the disclaimer shows.
     */
    public static boolean onCastButtonClick(View castButton) {
        if (castDisclaimerBypass) return false;
        try {
            if (!isCrossfadeEnabled() || isCrossfadePaused || !Settings.CROSSFADE_CAST_DISCLAIMER.get()) {
                return false;
            }
            // A running cast opens its controller, which needs no warning.
            if (isAudioRoutedToCast()) return false;
            // The Casting patch shows its speaker sheet first, and its Google Cast entry clicks again.
            // The disclaimer waits for that click, whichever of the two hooks runs first.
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

    /**
     * Repeats the held-back click, so the device picker the person asked for opens.
     *
     * @param fromSpeakerSheet If the click came from the Google Cast entry of the Casting speaker
     *                         sheet. Clicking again the plain way would show that sheet again.
     */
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
        // Both buttons continue to the device picker the person asked for.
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

    // endregion

    // region Seek crossfade

    /*
     * A seek crossfades from the playing position to the new one with a shadow player: a second
     * player that YouTube Music loads with the same song, read from the media cache it shares with
     * the playing player, so the song is not downloaded again.
     *
     * Touching the time bar arms the shadow: it is swapped in as the coordinator's player and
     * loaded silently while the outgoing player keeps playing. The native seek that follows the
     * release then moves the shadow, so the app updates its UI, MediaSession and logging as for
     * any seek, and the two players crossfade once the shadow plays at the new position. A seek
     * without a touch, such as from the lock screen, arms the shadow at seek time instead.
     */

    private static final String TIME_BAR_CLASS =
            "com.google.android.apps.youtube.music.watchpage.MusicPlaybackControlsTimeBar";
    /**
     * Time after the touch ends in which the release seek arrives. Without it, the touch was
     * not a seek, and the shadow takes over at the playing position.
     */
    private static final long SEEK_RELEASE_GRACE_MS = 500;
    /**
     * A touch held this long is treated as ended.
     */
    private static final long SEEK_ARM_MAX_MS = 30_000;
    /**
     * The app seeks on its own right after a load, to restore a position.
     */
    static final long SEEK_AFTER_LOAD_GUARD_MS = 1_500;
    /**
     * A shadow this far from the target has not applied the seek yet.
     */
    private static final long SEEK_TARGET_TOLERANCE_MS = 1_500;
    /**
     * A jump this short barely changes the sound, so it gets a quick fade that does not phase.
     */
    private static final long SEEK_SMALL_JUMP_MS = 1_500;
    private static final long SEEK_SMALL_JUMP_FADE_MS = 150;
    /**
     * Time a committed shadow has to reach the target before the crossfade starts anyway.
     */
    private static final long SEEK_READY_TIMEOUT_MS = 5_000;
    /**
     * Picking a song on a watch sends a skip and a seek to 0, and the app can run the skip about
     * 60 ms after the seek. The shadow can be ready sooner, so it waits this long for a skip.
     */
    private static final long SEEK_TO_START_HOLD_MS = 200;
    /**
     * Poll interval for a seek shadow, about one frame.
     */
    private static final long SEEK_POLL_MS = 16;

    private static volatile ExoPlayerAccess seekShadowPlayer = null;
    /**
     * Set while the shadow is loaded. That load repeats the playing song, so it is not a new
     * track: it must not block the next seek or count as a track change for the resume fade.
     */
    private static boolean seekShadowLoading = false;
    private static volatile boolean seekAwaitingRelease = false;
    private static volatile long seekTargetMs = -1;
    private static volatile boolean seekTargetReapplied = false;
    private static volatile long seekArmedAtMs = 0;
    private static volatile long seekCommittedAtMs = 0;
    /**
     * Time of the last event the time bar got, and whether its touch ended. A time bar that
     * rejects a touch, such as one just past the end of its track, gets no further events for
     * it, not even the lift, so a shadow armed by that touch would wait for a release that
     * never comes.
     */
    private static volatile long lastTimeBarTouchMs = 0;
    private static volatile boolean seekTouchEnded = false;
    /**
     * A finger on the time bar keeps sending moves. This long without any event, the touch
     * was rejected or lost.
     */
    private static final long SEEK_TOUCH_IDLE_MS = 400;
    /**
     * The crossfade duration while a seek crossfade runs, 0 for track crossfades.
     */
    private static volatile long seekCrossfadeDurationMs = 0;

    private static long getSeekCrossfadeDurationMs() {
        return Settings.CROSSFADE_SEEK_DURATION.get().milliseconds;
    }

    /**
     * @param fromMs -1 if the position before the seek is not known.
     */
    static long getSeekCrossfadeDurationMs(long fromMs, long targetMs) {
        final long duration = getSeekCrossfadeDurationMs();
        final boolean smallJump = fromMs >= 0 && Math.abs(targetMs - fromMs) < SEEK_SMALL_JUMP_MS;
        return smallJump ? Math.min(SEEK_SMALL_JUMP_FADE_MS, duration) : duration;
    }

    /**
     * Set while a promoted shadow fades in, so a further seek crossfades from it.
     */
    private static volatile boolean seekFadeInRunning = false;

    /**
     * A seek during a seek crossfade crossfades again, from the player fading in. Seeks during a
     * track crossfade jump the incoming player, as the app does.
     */
    private static boolean cannotChainSeekCrossfade() {
        return !crossfadeInProgress || !seekFadeInRunning || autoAdvanceCrossfadeActive
                || seekShadowPlayer != null || pendingInPlayer != null || pendingOutPlayer != null
                || crossfadeInPlayer == null;
    }

    private static boolean isSeekShadow(ExoPlayerAccess player) {
        return player != null && player == seekShadowPlayer;
    }

    private static void clearSeekState() {
        seekShadowPlayer = null;
        seekAwaitingRelease = false;
        seekTargetMs = -1;
        seekTargetReapplied = false;
        mainHandler.removeCallbacks(SEEK_RELEASE_CHECK);
    }

    /**
     * Why a seek crossfade cannot start now, or null if it can.
     */
    @Nullable
    private static String seekCrossfadeBlocker() {
        if (!CROSSFADE_ENABLED) return "crossfade off";
        if (!Settings.CROSSFADE_ON_SEEK.get()) return "seek crossfade off";
        if (isCrossfadePaused) return "crossfade paused for the session";
        if (crossfadeInProgress && cannotChainSeekCrossfade()) return "crossfade in progress";
        if (!playerIsPlaying) return "not playing";
        if (pauseFadeRunning) return "pause or resume fade running";
        if (lastLoadDescriptor == null) return "no load request to repeat";
        if (SystemClock.uptimeMillis() - pauseFadeLastLoadMs < SEEK_AFTER_LOAD_GUARD_MS) {
            return "track just loaded";
        }
        if (isAudioRoutedToCast()) return "casting";
        if (isCurrentlyInVideoMode()) return "video mode";
        return null;
    }

    /**
     * Swaps in a silent shadow player loaded with the playing song at the playing position.
     *
     * @return True if a shadow is armed.
     */
    private static boolean armSeekShadow(@Nullable Object atadInstance, String why) {
        String blocker = seekCrossfadeBlocker();
        if (blocker != null) {
            logDebug(() -> "Seek crossfade: not arming (" + why + "): " + blocker);
            return false;
        }
        if (!(atadInstance instanceof MedialibPlayerAccess medialibPlayer)) return false;

        PlayerCoordinatorAccess coordinator = getCoordinatorFromAtad(atadInstance, false);
        if (coordinator == null) return false;
        if (!(coordinator.patch_getExoPlayer() instanceof ExoPlayerAccess current)) return false;
        if (current.patch_getPlaybackState() != STATE_READY) return false;

        // A seek during a seek crossfade starts from the player fading in, which keeps fading
        // in until the new shadow takes over from it.
        boolean chained = crossfadeInProgress;
        if (chained && current != crossfadeInPlayer) return false;

        long position = current.patch_getCurrentPosition();
        ExoPlayerAccess shadow = createNewPlayer(coordinator);
        if (shadow == null) return false;

        if (chained) {
            shadow.patch_setVolume(0.0f);
            pendingInPlayer = shadow;
            pendingLoadIssued = false;
            swapCoordinatorPlayer(coordinator, current, shadow);
        } else {
            beginCrossfade(coordinator, current, shadow);
            swapCoordinatorPlayer(coordinator, current, shadow);
            // The outgoing keeps playing at full volume until the shadow plays at the new position.
            current.patch_setPlayWhenReady(true);
            current.patch_setVolume(outgoingAppVolume);
        }

        seekShadowPlayer = shadow;
        seekAwaitingRelease = true;
        seekTargetMs = position;
        seekTargetReapplied = false;
        seekArmedAtMs = System.currentTimeMillis();
        seekCommittedAtMs = 0;
        seekCrossfadeDurationMs = getSeekCrossfadeDurationMs();

        logDebug(() -> "Seek crossfade: arming shadow @" + System.identityHashCode(shadow)
                + " (" + why + ") at " + position + "ms" + (chained ? ", from a seek crossfade" : ""));
        seekShadowLoading = true;
        try {
            medialibPlayer.patch_loadVideoWith(lastLoadDescriptor);
        } finally {
            seekShadowLoading = false;
        }
        // The load request can start elsewhere, such as at the position the app resumed at.
        shadow.patch_seekTo(position);
        // The load applies the app's volume to its player, which is the shadow now. Heard on top
        // of the outgoing, it would be a bump before the crossfade.
        shadow.patch_setVolume(0.0f);

        pollForNewTrackReady(shadow);
        return true;
    }

    /**
     * The shadow is to play from {@code targetMs} and crossfade in once it does.
     */
    private static void commitSeek(long targetMs) {
        ExoPlayerAccess outgoing = getOutgoingPlayer();
        long from = outgoing == null ? -1 : outgoing.patch_getCurrentPosition();

        seekCrossfadeDurationMs = getSeekCrossfadeDurationMs(from, targetMs);
        seekTargetMs = targetMs;
        seekTargetReapplied = false;
        seekAwaitingRelease = false;
        seekCommittedAtMs = System.currentTimeMillis();
        mainHandler.removeCallbacks(SEEK_RELEASE_CHECK);

        logDebug(() -> "Seek crossfade: seek from " + from + "ms to " + targetMs
                + "ms over " + seekCrossfadeDurationMs + "ms");
    }

    /**
     * A track change while a seek shadow is pending. The app loads the new track onto the shadow,
     * so the seek crossfade becomes a track crossfade from the old song, which plays on where it
     * was. If the settings do not allow that, the app changes the track on the player it had.
     */
    private static void skipDuringSeek() {
        // Lets the second stop of this skip through.
        swapStartTimeMs = System.currentTimeMillis();
        try {
            ExoPlayerAccess outgoing = getOutgoingPlayer();
            final boolean isAutoAdvance = isAutoAdvanceStop(outgoing);
            if (isTrackCrossfadeDisabled(isAutoAdvance)) {
                // Not applied to the old song, or its new position would decide whether the
                // second stop is a skip.
                seekTargetMs = -1;
                if (!returnFromSeekShadow("track change without a crossfade")) {
                    abortCrossfadeNow();
                }
                return;
            }

            logDebug(() -> "Seek crossfade: skip, the new track loads onto the shadow");
            clearSeekState();
            if (isAutoAdvance) {
                monitorTriggeredSkip = false;
                markAutoAdvance(outgoing);
            }
            awaitNextLoad();
        } catch (Exception e) {
            logError(() -> "Seek crossfade: skip failed", e);
            abortCrossfadeNow();
        }
    }

    /**
     * The touch ended without a seek: the shadow is dropped and the song plays on.
     */
    private static final Runnable SEEK_RELEASE_CHECK = () -> {
        ExoPlayerAccess shadow = seekShadowPlayer;
        if (shadow == null || !seekAwaitingRelease || shadow != pendingInPlayer) return;
        // The playing player is already where the song should be. Crossfading the shadow in
        // at the same spot would overlap the same audio a moment apart.
        if (returnFromSeekShadow("touch ended without a seek")) return;
        // That player cannot play on, so the shadow has to take over where it is.
        ExoPlayerAccess outgoing = getOutgoingPlayer();
        if (outgoing != null) commitSeek(outgoing.patch_getCurrentPosition());
    };

    /**
     * Injection point. Touches on the player time bar, before it handles them.
     */
    public static void onTimeBarTouch(View timeBar, MotionEvent event) {
        if (!CROSSFADE_ENABLED || timeBar == null || event == null) return;
        try {
            if (!TIME_BAR_CLASS.equals(timeBar.getClass().getName())) return;
            lastTimeBarTouchMs = System.currentTimeMillis();
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    mainHandler.removeCallbacks(SEEK_RELEASE_CHECK);
                    if (seekShadowPlayer == null) {
                        armSeekShadow(lastAtadRef.get(), "time bar touch");
                    }
                    // Also for a touch on a shadow that is armed already: the lift of the earlier
                    // touch must not stop a rejected new one from being noticed.
                    seekTouchEnded = false;
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    seekTouchEnded = true;
                    if (seekShadowPlayer != null && seekAwaitingRelease) {
                        mainHandler.postDelayed(SEEK_RELEASE_CHECK, SEEK_RELEASE_GRACE_MS);
                    }
                }
                default -> {
                }
            }
        } catch (Exception e) {
            logWarn(() -> "Seek crossfade: time bar touch failed", e);
        }
    }

    /**
     * Injection point. Runs before the native seek, which then moves the coordinator's player.
     */
    public static void onBeforeSeekTo(Object atadInstance, long positionMs) {
        if (!CROSSFADE_ENABLED) return;
        try {
            lastAtadRef = new WeakReference<>(atadInstance);
            // The A-B loop hook of the same method can run after this one. The shadow must go
            // where the native seek goes.
            final long targetMs = LoopVideoPatch.clampSeekPosition(positionMs);
            ExoPlayerAccess shadow = seekShadowPlayer;
            if (shadow != null && crossfadeInProgress && shadow == pendingInPlayer) {
                // The release of an armed touch, or a further seek while the shadow loads.
                commitSeek(targetMs);
                return;
            }
            if (crossfadeInProgress && cannotChainSeekCrossfade()) {
                // The native seek moves the player that is fading in.
                logDebug(() -> "Seek crossfade: seek during a crossfade, jumping the incoming player");
                return;
            }
            if (armSeekShadow(atadInstance, "seek without a touch")) {
                commitSeek(targetMs);
            }
        } catch (Exception e) {
            logError(() -> "Seek crossfade: could not start", e);
            if (!recoverFailedSeek() && crossfadeInProgress) {
                abortCrossfadeNow();
            }
        }
    }

    /**
     * Holds the crossfade until the shadow plays at the target.
     *
     * @return True to keep polling the shadow instead of promoting it.
     */
    private static boolean holdSeekShadow(ExoPlayerAccess shadow) {
        final long now = System.currentTimeMillis();
        if (seekAwaitingRelease) {
            if (now - seekArmedAtMs > SEEK_ARM_MAX_MS) {
                logDebug(() -> "Seek crossfade: touch held too long, ending it");
                SEEK_RELEASE_CHECK.run();
            } else if (!seekTouchEnded && now - lastTimeBarTouchMs > SEEK_TOUCH_IDLE_MS) {
                logDebug(() -> "Seek crossfade: touch rejected or lost by the time bar, ending it");
                SEEK_RELEASE_CHECK.run();
            }
            return true;
        }
        final long sinceCommitMs = now - seekCommittedAtMs;
        // With an A-B loop, a seek to 0 goes to the start of the loop.
        if (sinceCommitMs < SEEK_TO_START_HOLD_MS && seekTargetMs == LoopVideoPatch.clampSeekPosition(0)) {
            return true;
        }
        long position = shadow.patch_getCurrentPosition();
        if (Math.abs(position - seekTargetMs) <= SEEK_TARGET_TOLERANCE_MS) return false;
        if (sinceCommitMs > SEEK_READY_TIMEOUT_MS) {
            logWarn(() -> "Seek crossfade: shadow never reached " + seekTargetMs + "ms, crossfading at " + position);
            return false;
        }
        if (!seekTargetReapplied) {
            // The app applied the load request's start position after the seek.
            seekTargetReapplied = true;
            logDebug(() -> "Seek crossfade: shadow at " + position + "ms, seeking it to " + seekTargetMs);
            shadow.patch_seekTo(seekTargetMs);
        }
        return true;
    }

    /**
     * A shadow that failed to load: the outgoing becomes the coordinator's player again and
     * takes the seek itself, without a crossfade.
     *
     * @return True if a seek shadow was recovered.
     */
    private static boolean recoverFailedSeek() {
        return returnFromSeekShadow("shadow failed to load");
    }

    /**
     * Drops the shadow and makes the player it took over from the coordinator's player again.
     * That is the outgoing, or for a seek during a seek crossfade the player fading in, whose
     * fade in then goes on. A committed seek is applied to it, without a crossfade.
     *
     * @return False if there is no shadow, or the player it took over from cannot play on.
     */
    private static boolean returnFromSeekShadow(String why) {
        ExoPlayerAccess shadow = seekShadowPlayer;
        PlayerCoordinatorAccess coordinator = activeCoordinator;
        if (shadow == null || shadow != pendingInPlayer || coordinator == null) {
            return false;
        }
        ExoPlayerAccess previous = getOutgoingPlayer();
        if (previous == null || isPlaybackHeld(previous)) return false;
        boolean fadingIn = previous == crossfadeInPlayer;
        logInfo(() -> "Seek crossfade: " + why + ", returning to the "
                + (fadingIn ? "player fading in" : "outgoing player"));
        boolean committed = !seekAwaitingRelease;
        long target = seekTargetMs;
        try {
            swapCoordinatorPlayer(coordinator, shadow, previous);
            if (!fadingIn) previous.patch_setVolume(outgoingAppVolume);
            previous.patch_setPlayWhenReady(true);
            if (committed && target >= 0) previous.patch_seekTo(target);
        } catch (Exception e) {
            logWarn(() -> "Seek crossfade: could not return to the playing player", e);
        }
        pendingInPlayer = null;
        detachPlayerListeners(shadow);
        releasePlayer(shadow);
        if (fadingIn && currentFadeInVolume < 1.0f) {
            // Its fade in goes on and ends the crossfade.
            clearSeekState();
        } else {
            pendingOutPlayer = null;
            clearCrossfadeState();
            // A fade in that ended while the shadow loaded left the monitor to this.
            if (fadingIn) startAutoAdvanceMonitor();
        }
        return true;
    }

    // endregion

    /**
     * Pause bookkeeping of the crossfade. Called when a pause goes through.
     */
    private static void onPauseVideo() {
        if (!CROSSFADE_ENABLED) return;

        playerIsPlaying = false;
        long now = System.currentTimeMillis();
        if (now - lastPauseEventMs < EVENT_DEDUP_WINDOW_MS) return;
        lastPauseEventMs = now;

        lastPauseVideoMs = now;
        logDebug(() -> "onPauseVideo [crossfading=" + crossfadeInProgress + " autoAdv=" + autoAdvanceCrossfadeActive + "]");

        if (!crossfadeInProgress) {
            return;
        }

        // A seek that has not crossfaded yet goes back to the player that is heard, at its
        // position. Ending it as a crossfade would keep the shadow, which sits where the touch began.
        if (returnFromSeekShadow("pause") && !crossfadeInProgress) {
            return;
        }

        logDebug(() -> "onPauseVideo: aborting crossfade " + dumpState());
        abortCrossfadeNow();
    }

    /**
     * Injection point.
     */
    public static void onPlayVideo(Object atadInstance) {
        if (ADAPTIVE) {
            AdaptiveCrossfadePatch.onPlayVideo(atadInstance);
            return;
        }
        try {
            onPlayVideoPauseFade(atadInstance);
        } catch (Exception e) {
            logWarn(() -> "Pause fade: resume failed", e);
            cancelPauseFadeOnMain("resume failed");
        }

        if (!CROSSFADE_ENABLED) return;

        playerIsPlaying = true;
        long now = System.currentTimeMillis();
        if (now - lastPlayEventMs < EVENT_DEDUP_WINDOW_MS) return;
        lastPlayEventMs = now;

        if (atadInstance != null) {
            lastAtadRef = new WeakReference<>(atadInstance);
        }

        logDebug(() -> "onPlayVideo [crossfading=" + crossfadeInProgress
                + " atad=" + (atadInstance != null)
                + " nbaAlive=" + (lastNbaRef != null && lastNbaRef.get() != null) + "]");

        // The toggle hook only catches manual toggles, not music videos that start in video mode.
        if (!isCrossfadePaused && isCurrentlyInVideoMode()) {
            logDebug(() -> "onPlayVideo: coercing video -> audio (crossfade active)");
            forceAudioModeIfNeeded();
        }

        if (!crossfadeInProgress) {
            logDebug(() -> "onPlayVideo: starting auto-advance monitor");
            startAutoAdvanceMonitor();
        } else {
            logDebug(() -> "onPlayVideo: crossfade in progress, skipping auto-advance monitor start");
        }
    }

    private static int lastPollState = -1;
    private static long pollIdleStreakStartMs = 0;
    private static long readyDeadlineMs = 0;

    /**
     * A slow load also sits in STATE_IDLE, much longer with the screen locked, so the idle
     * recovery only runs when no load was issued for the transition.
     */
    private static volatile boolean pendingLoadIssued = false;

    /**
     * Replaced by unit tests. The load of the next track only reaches onBeforeLoadVideo once its
     * streams are fetched, which can take several seconds.
     */
    @SuppressWarnings("FieldMayBeFinal")
    private static BooleanSupplier streamFetchCheck = StreamingDataRequest::isPlaybackFetchInProgress;

    /**
     * If the app requested a song since the wait for the pending player started. Without spoofed
     * streams, this is the only sign of a slow load before it reaches onBeforeLoadVideo.
     */
    private static volatile boolean nextSongRequested = false;

    /**
     * Injection point. The app loads the song once it gets the response.
     */
    public static void onPlayerRequest(String videoId) {
        nextSongRequested = true;
    }

    /**
     * A queue that was dismissed or ended never loads, so the pending player is given up early
     * instead of waiting for the full timeout (#1671). A requested song or streams still being
     * fetched are a load on its way, so a slow network does not count as a dismissed queue.
     */
    private static boolean idleLoadFailed(int state, long nowMs) {
        if (state != STATE_IDLE || pendingLoadIssued || nextSongRequested || streamFetchCheck.getAsBoolean()) {
            pollIdleStreakStartMs = 0;
            return false;
        }
        if (pollIdleStreakStartMs == 0) {
            pollIdleStreakStartMs = nowMs;
            return false;
        }
        return nowMs - pollIdleStreakStartMs >= IDLE_LOAD_FAIL_MS;
    }

    private static void restartReadyTimeout() {
        readyDeadlineMs = System.currentTimeMillis() + READY_TIMEOUT_MS;
        lastPollState = -1;
        pollIdleStreakStartMs = 0;
        nextSongRequested = false;
    }

    /**
     * The app loads another track onto the pending player, which is already polled.
     */
    private static void awaitNextLoad() {
        pendingLoadIssued = false;
        restartReadyTimeout();
    }

    private static void pollForNewTrackReady(ExoPlayerAccess newPlayer) {
        restartReadyTimeout();
        postPendingPoll(newPlayer);
    }

    private static void postPendingPoll(ExoPlayerAccess newPlayer) {
        // A seek shadow plays the same song as the outgoing, so the app's volume reaching it is
        // heard at once. It is also ready within moments, and a seek should answer as fast.
        mainHandler.postDelayed(() -> pollPendingPlayer(newPlayer),
                isSeekShadow(newPlayer) ? SEEK_POLL_MS : READY_POLL_MS);
    }

    private static void pollPendingPlayer(ExoPlayerAccess newPlayer) {
        if (!crossfadeInProgress) return;
        if (newPlayer != pendingInPlayer) return;

        // The native playNextInQueue resets the volume to 1.0 after the hook.
        try {
            newPlayer.patch_setVolume(0.0f);
        } catch (Exception e) {
            logWarn(() -> "ready poll: failed to zero volume", e);
        }

        try {
            int state = newPlayer.patch_getPlaybackState();
            // Without a load, a player that took a skip is still ready with the old track.
            if (state == STATE_READY && pendingLoadIssued) {
                if (isSeekShadow(newPlayer) && holdSeekShadow(newPlayer)) {
                    postPendingPoll(newPlayer);
                    return;
                }
                if (newPlayer == repeatSelfRestartPlayer) {
                    repeatSelfRestartPlayer = null;
                    seekRepeatToStart(newPlayer, true);
                }
                logDebug(() -> "Pending track READY, promoting to crossfade");
                onPendingPlayerReady(newPlayer);
                return;
            }

            if (state == STATE_ENDED) {
                logError(() -> "Pending player ENDED unexpectedly, aborting");
                recoverFailedLoad();
                return;
            }

            if (idleLoadFailed(state, System.currentTimeMillis())) {
                logInfo(() -> "Pending player stuck IDLE, queue dismissed/ended; "
                        + "recovering " + dumpState());
                recoverFailedLoad();
                return;
            }

            if (state != lastPollState) {
                logDebug(() -> "Poll: state -> " + state);
                lastPollState = state;
            }

            // A slow or failed stream, not a crossfade error, so no error toast (#1949).
            boolean seekShadowWaiting = isSeekShadow(newPlayer) && (seekAwaitingRelease
                    || System.currentTimeMillis() - seekCommittedAtMs < READY_TIMEOUT_MS);
            if (System.currentTimeMillis() > readyDeadlineMs && !seekShadowWaiting) {
                logWarn(() -> "Timeout waiting for new track " + dumpState());
                recoverFailedLoad();
                return;
            }

            postPendingPoll(newPlayer);
        } catch (Exception e) {
            logError(()-> "Poll error", e);
            recoverFailedLoad();
        }
    }

    /**
     * On auto-advance the outgoing is close to its end, so it plays out instead of being cut
     * when the next track never loads (#2433). After a manual skip it would play on for minutes.
     */
    private static void recoverFailedLoad() {
        if (recoverFailedSeek()) return;
        ExoPlayerAccess outgoing = pendingOutPlayer;
        if (outgoing != null && autoAdvanceCrossfadeActive) {
            pendingOutPlayer = null;
            removeFromFading(outgoing);
            try {
                outgoing.patch_setVolume(outgoingAppVolume);
            } catch (Exception e) {
                logWarn(() -> "recoverFailedLoad: failed to restore outgoing volume", e);
            }
            releaseWhenEnded(outgoing);
        }
        resetCrossfade();
    }

    private static long toPlaybackTimeMs(ExoPlayerAccess player, long mediaTimeMs) {
        return player instanceof ExoPlayerInterface exoPlayer
                ? PlaybackSpeedPatch.toPlaybackTimeMs(exoPlayer, mediaTimeMs)
                : mediaTimeMs;
    }

    private static void releaseWhenEnded(ExoPlayerAccess player) {
        long remaining = 0;
        try {
            remaining = Math.max(0, toPlaybackTimeMs(player,
                    player.patch_getDuration() - player.patch_getCurrentPosition()));
        } catch (Exception e) {
            logWarn(() -> "releaseWhenEnded: failed to read remaining time", e);
        }
        final long deadline = System.currentTimeMillis() + Math.min(remaining, READY_TIMEOUT_MS) + 1000;
        logInfo(() -> "Next track did not load, letting @" + System.identityHashCode(player) + " play out");
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (isReady(player) && System.currentTimeMillis() < deadline) {
                    mainHandler.postDelayed(this, READY_POLL_MS);
                    return;
                }
                releasePlayer(player);
            }
        }, READY_POLL_MS);
    }

    /**
     * The pending player is kept: the coordinator already uses it, and releasing it leaves
     * the coordinator on a dead player until the app is killed (#1671).
     */
    private static void resetCrossfade() {
        resetCrossfade(false);
    }

    /**
     * @param stopKeptPlayer On a dismissal the kept player has to be paused, a failed load has nothing audible.
     */
    private static void resetCrossfade(boolean stopKeptPlayer) {
        cleanupAllPlayers(stopKeptPlayer);
        if (audioModeWasForced) {
            audioModeWasForced = false;
            restoreVideoModeSilently();
        }
    }

    /**
     * Injection point.
     */
    public static void onQueueDismissed() {
        if (ADAPTIVE) {
            AdaptiveCrossfadePatch.onQueueDismissed();
            return;
        }
        if (!CROSSFADE_ENABLED) return;
        dismissWindowUntilMs = SystemClock.uptimeMillis() + DISMISS_WINDOW_MS;
        logInfo(() -> "onQueueDismissed, crossfade suppressed for the dismiss stop " + dumpState());
        if (crossfadeInProgress) {
            // The dismissal arrives as stopVideo(5), which advances instead of halting,
            // so the swapped in player keeps playing unless it is paused here (#1773).
            resetCrossfade(true);
        }
    }

    private static void onPendingPlayerReady(ExoPlayerAccess newPlayer) {
        TransitionSettings curve = Engine.plainFade();
        long seekFade = isSeekShadow(newPlayer) ? seekCrossfadeDurationMs : 0;
        long fadeDuration = seekFade > 0 ? seekFade : getCrossfadeDurationMs();
        seekFadeInRunning = seekFade > 0;
        if (seekFade > 0) {
            // Promoted: the shadow is now the playing player, and later seeks start afresh.
            clearSeekState();
        }

        boolean trackAlreadyEnded = false;
        ExoPlayerAccess outgoing = pendingOutPlayer;
        if (outgoing != null) {
            logDebug(() -> "onPendingPlayerReady (9.x): coordinator listener already migrated at start");

            if (outgoingFadePreStarted) {
                logDebug(() -> "onPendingPlayerReady: outgoing @" + System.identityHashCode(outgoing)
                        + " fade-out already in flight (pre-started at swap time)");
                pendingOutPlayer = null;
                outgoingFadePreStarted = false;
            } else {
                // Otherwise the outgoing track can end before its volume reaches zero.
                long fadeOutDuration = fadeDuration;
                try {
                    long pos = outgoing.patch_getCurrentPosition();
                    long dur = outgoing.patch_getDuration();
                    if (dur > 0 && pos >= 0) {
                        long actualRemaining = toPlaybackTimeMs(outgoing, dur - pos);
                        logDebug(() -> "onPendingPlayerReady: outgoing remaining=" + actualRemaining
                                                + "ms fadeDuration=" + fadeDuration + "ms");
                        if (actualRemaining <= 0) {
                            trackAlreadyEnded = true;
                            logDebug(() -> "Outgoing track ended before READY, "
                                                        + "releasing silently, fade-in only (no overlap possible)");
                        } else if (actualRemaining < fadeDuration) {
                            fadeOutDuration = Math.max(150, actualRemaining);
                            final long fadeOutDurationFinal = fadeOutDuration;
                            logDebug(() -> "Fade-out shortened to " + fadeOutDurationFinal
                                    + "ms to match remaining audio (was " + fadeDuration + "ms)");
                        }
                    }
                } catch (Exception e) {
                    logDebug(() -> "Could not read outgoing remaining time: " + e.getMessage());
                }
                pendingOutPlayer = null;
                if (trackAlreadyEnded) {
                    releasePlayer(outgoing);
                    logDebug(() -> "Original outgoing player @" + System.identityHashCode(outgoing)
                            + " -> released (track ended before READY)");
                } else {
                    fadingOutPlayers.add(new FadingPlayer(outgoing, fadeOutDuration, curve));
                    final long fadeOutDurationFinal = fadeOutDuration;
                    logDebug(() -> "Original outgoing player @" + System.identityHashCode(outgoing)
                            + " -> fade-out list (" + fadeOutDurationFinal + "ms)");
                }
            }
        }

        ExoPlayerAccess prevIncoming = crossfadeInPlayer;
        if (prevIncoming != null && prevIncoming != newPlayer) {
            float vol = currentFadeInVolume;
            long quickDuration = Math.max(200, (long) (QUICK_FADE_MS * vol));
            if (vol > 0.01f) {
                fadingOutPlayers.add(new FadingPlayer(prevIncoming, vol, quickDuration));
                logDebug(() -> "Previous incoming player @"
                        + System.identityHashCode(prevIncoming)
                        + " -> quick fade-out from " + String.format(Locale.US, "%.2f", vol)
                        + " over " + quickDuration + "ms");
            } else {
                releasePlayer(prevIncoming);
                logDebug(() -> "Previous incoming player @"
                        + System.identityHashCode(prevIncoming)
                        + " -> released (vol ~ 0)");
            }
        }

        crossfadeInPlayer = newPlayer;
        pendingInPlayer = null;
        currentFadeInVolume = 0.0f;

        ensureFadingLoopRunning();
        // With nothing left to overlap a slow fade would just be silence.
        animateCrossfade(newPlayer, trackAlreadyEnded || fadingOutPlayers.isEmpty() ? QUICK_FADE_MS : seekFade);
    }

    /**
     * The position at the monitor's last poll, -1 before its first.
     */
    private static long monitorLastPositionMs = -1;

    private static void startAutoAdvanceMonitor() {
        stopAutoAdvanceMonitor();
        monitorLastPositionMs = -1;
        if (!CROSSFADE_ENABLED || !Settings.CROSSFADE_ON_AUTO_ADVANCE.get()) {
            return;
        }
        if (autoAdvanceCrossfadeActive) {
            logDebug(() -> "startAutoAdvanceMonitor: skipped, 9.x volume-fade in progress");
            return;
        }

        autoAdvanceMonitorRunnable = new Runnable() {
            @Override
            public void run() {
                long nextPollMs = MONITOR_POLL_MS;
                try {
                    if (!pollAutoAdvance()) return;
                } catch (Exception e) {
                    logWarn(()-> "Auto-advance monitor error", e);
                    nextPollMs *= 2;
                }
                mainHandler.postDelayed(this, nextPollMs);
            }
        };
        mainHandler.postDelayed(autoAdvanceMonitorRunnable, MONITOR_POLL_MS);
        logDebug(() -> "Auto-advance monitor started");
    }

    /**
     * @return False once the monitor is done, because a crossfade started or none can.
     */
    private static boolean pollAutoAdvance() {
        if (isCrossfadePaused
                || !Settings.CROSSFADE_ON_AUTO_ADVANCE.get()
                || crossfadeInProgress
                || autoAdvanceCrossfadeActive) {
            return false;
        }

        // Keeps polling, so it resumes once casting stops (#1549) or the end of song
        // sleep timer is cleared (#2017).
        // A pause fading out near the end of a song must not start a crossfade.
        // An A-B loop pulls the song back only about once a second, so it would lose
        // a loop end in the last seconds to the crossfade.
        if (isAudioRoutedToCast() || sleepTimerEndOfTrack
                // A resume fading in would jump back to full volume for the fade-out.
                || pauseFadeRunning
                || LoopVideoPatch.isLoopActive()) {
            return true;
        }

        Object atad = lastAtadRef.get();
        PlayerCoordinatorAccess[] coordinatorOut = new PlayerCoordinatorAccess[1];
        ExoPlayerAccess exo = getPlayingExoPlayer(atad, coordinatorOut);
        if (!isReady(exo)) return true;

        final long pos = exo.patch_getCurrentPosition();
        final long dur = exo.patch_getDuration();
        // A paused player is still READY. Its position stands still, and a skip
        // would play the next song after the person paused.
        final long lastPos = monitorLastPositionMs;
        monitorLastPositionMs = pos;
        final boolean positionMoving = lastPos >= 0 && pos > lastPos;
        if (dur <= 0) return true;

        // Player positions are media time. Fade durations and the next-track
        // load buffer are measured in elapsed time.
        final long remaining = toPlaybackTimeMs(exo, dur - pos);
        final long triggerMs = getCrossfadeDurationMs() + AUTO_ADVANCE_TRIGGER_BUFFER_MS;

        if (remaining % 5000 < MONITOR_POLL_MS) {
            logDebug(() -> "Auto-advance monitor: pos=" + pos + "ms dur=" + dur
                    + "ms remaining=" + remaining + "ms trigger@" + triggerMs + "ms");
        }

        if (toPlaybackTimeMs(exo, dur) <= triggerMs) return true;

        // A seek can land right at the end, such as SponsorBlock skipping an outro.
        // The song then ends by itself before the skip is handled, and both would
        // advance the queue, skipping a song. With too little left it ends natively.
        if (remaining > 0 && remaining < MIN_AUTO_ADVANCE_REMAINING_MS) {
            if (!tooLateForCrossfadeLogged) {
                tooLateForCrossfadeLogged = true;
                logDebug(() -> "Auto-advance: only " + remaining + "ms left, letting the song end natively");
            }
            return true;
        }
        tooLateForCrossfadeLogged = false;

        if (remaining > triggerMs || remaining <= 0 || !positionMoving) return true;

        logDebug(() -> "Auto-advance: monitor trigger at pos=" + pos + "ms dur=" + dur
                + "ms remaining=" + remaining + "ms outgoing=@" + System.identityHashCode(exo));
        stopAutoAdvanceMonitor();

        // The skip ignores repeat-one. If the self crossfade cannot start,
        // it still loops the song, only without a crossfade.
        if (repeatSingleActive) {
            logInfo(() -> "Auto-advance: REPEAT_SINGLE, crossfading song onto itself");
            if (startRepeatSelfCrossfade(atad, coordinatorOut[0], exo)) return false;
            logWarn(() -> "REPEAT_SINGLE self-crossfade could not engage, falling back to a skip");
        }

        // Calling playNextInQueue or stopVideo(5) directly does not advance
        // the queue on 9.x, only the MediaSession skip handler does.
        monitorTriggeredSkip = true;
        queueAdvancedByMonitor = true;
        if (!MediaSessionPatch.skipToNext()) {
            monitorTriggeredSkip = false;
            queueAdvancedByMonitor = false;
            logWarn(() -> "Auto-advance: could not skip to the next song");
        }
        return false;
    }

    private static void stopAutoAdvanceMonitor() {
        if (autoAdvanceMonitorRunnable != null) {
            mainHandler.removeCallbacks(autoAdvanceMonitorRunnable);
            autoAdvanceMonitorRunnable = null;
        }
    }

    /**
     * The player of a repeat-one reload, checked again once ready, in case the app applies the
     * request's start position after the first seek.
     */
    private static volatile ExoPlayerAccess repeatSelfRestartPlayer = null;
    /**
     * A repeat that is this far in has kept the cached start position.
     */
    private static final long REPEAT_RESTART_TOLERANCE_MS = 1500;

    /**
     * @param onlyIfPutBack Seeks only if the position is no longer at the start, for the check
     *                      once the player is ready.
     */
    private static void seekRepeatToStart(ExoPlayerAccess player, boolean onlyIfPutBack) {
        try {
            long position = player.patch_getCurrentPosition();
            if (onlyIfPutBack && position <= REPEAT_RESTART_TOLERANCE_MS) return;
            logDebug(() -> "repeat-single: seeking to the start " + (onlyIfPutBack ? "when ready" : "after reload")
                    + " (position " + position + "ms)");
            player.patch_seekTo(0);
        } catch (Exception e) {
            logWarn(() -> "repeat-single: could not seek to the start", e);
        }
    }

    /**
     * Same swap as an auto-advance, but the current track is reloaded instead of advancing
     * the queue. Returns false when it cannot start, so the caller falls back to a skip.
     */
    private static boolean startRepeatSelfCrossfade(Object atad,
            PlayerCoordinatorAccess coordinator, ExoPlayerAccess currentExo) {
        Object descriptor = lastLoadDescriptor;
        if (descriptor == null) {
            logWarn(() -> "repeat-single: no cached load descriptor");
            return false;
        }
        if (!(atad instanceof MedialibPlayerAccess)) {
            logWarn(() -> "repeat-single: atad is not a MedialibPlayerAccess");
            return false;
        }
        try {
            ExoPlayerAccess newExo = createNewPlayer(coordinator);
            if (newExo == null) {
                logError(() -> "repeat-single: factory failed to create player");
                return false;
            }
            beginCrossfade(coordinator, currentExo, newExo);
            // The outgoing ends during the fade like on auto-advance, but the queue does not advance.
            markAutoAdvance(currentExo);
            swapCoordinatorPlayer(coordinator, currentExo, newExo);

            currentExo.patch_setPlayWhenReady(true);
            currentExo.patch_setVolume(outgoingAppVolume);
            outgoingAwaitingLoad = currentExo;

            logInfo(() -> "repeat-single: re-issuing loadVideo (same song) onto @"
                    + System.identityHashCode(newExo) + " descriptor=@"
                    + System.identityHashCode(descriptor));
            ((MedialibPlayerAccess) atad).patch_loadVideoWith(descriptor);

            // The cached request can be a resume that starts mid-song, such as the reload at
            // app startup, so repeat-one would loop back to that point instead of the start.
            repeatSelfRestartPlayer = newExo;
            seekRepeatToStart(newExo, false);

            pollForNewTrackReady(newExo);
            return true;
        } catch (Exception e) {
            logError(() -> "startRepeatSelfCrossfade error", e);
            cleanupAllPlayers();
            // State was already changed, so the skip must not run as well.
            return true;
        }
    }

    private static void abortCrossfadeNow() {
        if (!crossfadeInProgress) return;
        logDebug(() -> "ABORT: " + dumpState());

        ExoPlayerAccess inp = crossfadeInPlayer;
        ExoPlayerAccess pending = pendingInPlayer;
        ExoPlayerAccess pendOut = pendingOutPlayer;
        PlayerCoordinatorAccess coord = activeCoordinator;

        ExoPlayerAccess bestPlayer;
        if (isReady(pending) || (pending != null && isPlaybackHeld(getOutgoingPlayer()))) {
            bestPlayer = pending;
        } else if (isReady(inp)) {
            bestPlayer = inp;
        } else {
            // The coordinator may be left with only the pending player, which must not be released.
            bestPlayer = pendOut != null ? pendOut : pending;
        }

        if (bestPlayer != null && coord != null) {
            logDebug(() -> "abortCrossfadeNow: snapping to player @"
                    + System.identityHashCode(bestPlayer));
            try {
                bestPlayer.patch_setVolume(coord.patch_getVolume());
                bestPlayer.patch_setPlayWhenReady(true);
                coord.patch_setExoPlayer(bestPlayer);
                VideoSurfaceAccess surface =
                        (VideoSurfaceAccess) coord.patch_getVideoSurface();
                if (surface != null) surface.patch_setPlayerReference(bestPlayer);
            } catch (Exception e) {
                logWarn(()-> "abortCrossfadeNow: snap failed: " + e.getMessage());
            }
        }

        removeFromFading(pendOut);
        if (inp != bestPlayer) releasePlayer(inp);
        if (pending != bestPlayer) releasePlayer(pending);
        if (pendOut != bestPlayer) releasePlayer(pendOut);

        releaseAllFadingPlayers();
        clearCrossfadeState();

        if (audioModeWasForced) {
            audioModeWasForced = false;
            restoreVideoModeSilently();
        }
    }

    private static boolean isReady(ExoPlayerAccess player) {
        if (player == null) return false;
        try {
            return player.patch_getPlaybackState() == STATE_READY;
        } catch (Exception e) {
            Logger.printInfo(() -> "isReady failure", e);
            return false;
        }
    }

    /**
     * Crossfade volumes are applied on top of the app's own volume, to keep its volume normalization.
     */
    private static float appVolume() {
        PlayerCoordinatorAccess coordinator = activeCoordinator;
        return coordinator == null ? 1.0f : coordinator.patch_getVolume();
    }

    private static void clearCrossfadeState() {
        clearSeekState();
        seekCrossfadeDurationMs = 0;
        seekFadeInRunning = false;
        crossfadeInPlayer = null;
        pendingInPlayer = null;
        pendingOutPlayer = null;
        activeCoordinator = null;
        crossfadeInProgress = false;
        autoAdvanceCrossfadeActive = false;
        queueAdvancedByMonitor = false;
        monitorTriggeredSkip = false;
        outgoingFadePreStarted = false;
        outgoingAwaitingLoad = null;
        currentFadeInVolume = 0.0f;
    }

    private static void animateCrossfade(final ExoPlayerAccess inPlayer, final long durationOverrideMs) {
        // The native playNextInQueue runs after the hook and can reset the volume to 1.0.
        try {
            inPlayer.patch_setVolume(0.0f);
        } catch (Exception e) {
            logWarn(()-> "fade-in pre-start: failed to zero volume: " + e.getMessage());
        }

        try {
            inPlayer.patch_setPlayWhenReady(true);
        } catch (Exception e) {
            logWarn(() -> "fade-in pre-start: failed to start playback", e);
        }

        // The incoming starts without playVideo, so onPlayVideo never resets this. A stale false
        // after a swipe dismissal silences the next outgoing and leaves a gap.
        playerIsPlaying = true;

        final long startTime = System.currentTimeMillis();
        final long duration = (durationOverrideMs > 0) ? durationOverrideMs : getCrossfadeDurationMs();
        final TransitionSettings curve = Engine.plainFade();

        logDebug(() -> "Crossfade fade-in started for @" + System.identityHashCode(inPlayer)
                + ", duration=" + duration + "ms"
                + ", fading-out players=" + fadingOutPlayers.size());

        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (!crossfadeInProgress) return;
                if (inPlayer != crossfadeInPlayer) return;

                long elapsed = System.currentTimeMillis() - startTime;
                float t = Math.min(1.0f, (float) elapsed / duration);

                float inVol = (float) curve.fadeInLevel(t);
                currentFadeInVolume = inVol;

                try {
                    inPlayer.patch_setVolume(inVol * appVolume());
                    if (elapsed % 500 < TICK_MS) {
                        int inState = inPlayer.patch_getPlaybackState();
                        logDebug(() -> String.format(Locale.US,
                                "fade-in: t=%.2f inVol=%.2f(st=%d) fadingOut=%d",
                                t, inVol, inState, fadingOutPlayers.size()));
                    }
                } catch (Exception e) {
                    logError(()-> "Fade-in tick error", e);
                }

                if (t < 1.0f) {
                    mainHandler.postDelayed(this, TICK_MS);
                } else {
                    logDebug(() -> "Fade-in complete for @" + System.identityHashCode(inPlayer));
                    inVideoMode = false;
                    currentFadeInVolume = 1.0f;
                    try {
                        inPlayer.patch_setVolume(appVolume());
                    } catch (Exception e) {
                        logWarn(() -> "Fade-in complete: failed to restore volume", e);
                    }

                    if (pendingInPlayer == null) {
                        clearCrossfadeState();

                        // Video mode is not restored: the loaded stream is audio only and the
                        // video view would stay black. Pausing crossfade restores it.
                        audioModeWasForced = false;

                        startAutoAdvanceMonitor();
                    } else {
                        logDebug(() -> "Fade-in complete but pending player exists, "
                                                + "waiting for it to reach READY");
                    }
                }
            }
        });
    }

    private static ExoPlayerAccess createPlayerViaFactory(
            PlayerFactoryAccess factory,
            PlayerCoordinatorAccess coordinator,
            Object loadControl) {
        try {
            Object player = factory.patch_createPlayer(coordinator, loadControl, 0);
            if (player != null) {
                playersCreated++;
                logDebug(() -> "Factory created player @"
                        + System.identityHashCode(player)
                        + " [created=" + playersCreated
                        + " released=" + playersReleased
                        + " outstanding="
                        + (playersCreated - playersReleased) + "]");
            }
            return (ExoPlayerAccess) player;
        } catch (Exception e) {
            logError(()-> "createPlayerViaFactory failed", e);
            return null;
        }
    }

    static boolean isFromTaskRemoval() {
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
            if ("onTaskRemoved".equals(frame.getMethodName())) return true;
        }
        return false;
    }

    private static PlayerCoordinatorAccess getCoordinatorFromAtad(Object atadInstance) {
        return getCoordinatorFromAtad(atadInstance, true);
    }

    /**
     * @param log False for the monitor, which calls this on every poll.
     */
    static PlayerCoordinatorAccess getCoordinatorFromAtad(Object atadInstance, boolean log) {
        try {
            Object player = getInnermostPlayer(atadInstance);
            if (player == null) {
                if (log) logError(() -> "atad player chain is null");
                return null;
            }

            if (player instanceof PlayerCoordinatorAccess coordinator) {
                if (log) logDebug(() -> "Player coordinator: " + coordinator.getClass().getName());
                return coordinator;
            }
            if (log) {
                // Streams that ExoPlayer cannot play fall back to the Android framework
                // MediaPlayer, which has no coordinator. Crossfade is skipped for that track (#5540).
                logInfo(() -> "Innermost class is not a PlayerCoordinatorAccess, skipping crossfade: "
                        + player.getClass().getName());
            }
            return null;
        } catch (Exception e) {
            if (log) logError(() -> "getCoordinatorFromAtad error", e);
            return null;
        }
    }

    /**
     * Follows the delegates of a medialib player to the player that plays.
     */
    @Nullable
    static Object getInnermostPlayer(Object atadInstance) {
        Object player = ((MedialibPlayerAccess) atadInstance).patch_getPlayerChain();
        while (player instanceof DelegateAccess decorator) {
            Object delegate = decorator.patch_getDelegate();
            if (delegate == null || delegate == player) break;
            player = delegate;
        }
        return player;
    }

    private static void detachPlayerListeners(ExoPlayerAccess player) {
        try {
            Object listenerSet = player.patch_getListenerSet();
            if (listenerSet instanceof CopyOnWriteArraySet) {
                ((CopyOnWriteArraySet<?>) listenerSet).clear();
                logDebug(() -> "Detached @" + System.identityHashCode(player)
                        + " from UI listeners (cleared listener set)");
            }
        } catch (Exception e) {
            logWarn(()-> "Could not detach player from UI listeners", e);
        }
    }

    private static void releasePlayer(ExoPlayerAccess p) {
        if (p == null) return;

        playersReleased++;
        logDebug(() -> "releasePlayer: @" + System.identityHashCode(p)
                + " [created=" + playersCreated + " released=" + playersReleased
                + " outstanding=" + (playersCreated - playersReleased) + "]");

        SharedCallbackAccess callback = activeSharedCallback;
        Object savedCqb = null, savedDlt = null;
        if (callback != null) {
            savedCqb = callback.patch_getCqb();
            savedDlt = callback.patch_getDlt();
        }

        try {
            p.patch_setDltCallback(null);
        } catch (Exception e) {
            logWarn(() -> "releasePlayer: failed to clear dlt callback", e);
        }

        // Done only now, so the outgoing keeps reporting pause and seek events during the fade.
        try {
            p.patch_detachCwhFromEventDispatch();
            logDebug(() -> "releasePlayer: 9.x detached cwh from event dispatch on @"
                    + System.identityHashCode(p));
        } catch (Exception e) {
            logDebug(() -> "releasePlayer: 9.x cwh event dispatch detach failed: " + e.getMessage());
        }

        try {
            final int session = p.patch_getAudioSessionId();
            if (session != 0) {
                Context context = Utils.getContext();
                Intent intent = new Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION);
                intent.putExtra(AudioEffect.EXTRA_AUDIO_SESSION, session);
                intent.putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.getPackageName());
                context.sendBroadcast(intent);
            }
        } catch (Exception e) {
            logWarn(() -> "releasePlayer: failed to close the audio effect session", e);
        }

        suppressCwhU = true;
        try {
            p.patch_release();
        } catch (Exception e) {
            logDebug(() -> "releasePlayer: release() threw: " + e.getMessage());
        } finally {
            suppressCwhU = false;
        }
        closeHeldPlaybacks(p);

        if (callback != null) {
            Object postCqb = callback.patch_getCqb();
            Object postDlt = callback.patch_getDlt();
            if (savedCqb != null && postCqb == null) {
                callback.patch_setCqb(savedCqb);
                logDebug(() -> "releasePlayer: restored shared cqb");
            }
            if (savedDlt != null && postDlt == null) {
                callback.patch_setDlt(savedDlt);
                logDebug(() -> "releasePlayer: restored shared dlt");
            }
        }
    }

    /**
     * The outgoing can be both pending and fading, and must be released only once.
     */
    private static void removeFromFading(ExoPlayerAccess player) {
        if (player == null) return;
        synchronized (fadingOutPlayers) {
            fadingOutPlayers.removeIf(fp -> fp.player == player);
        }
    }

    private static void releaseAllFadingPlayers() {
        synchronized (fadingOutPlayers) {
            for (FadingPlayer fp : fadingOutPlayers) {
                try {
                    fp.player.patch_setVolume(0.0f);
                } catch (Exception e) {
                    logWarn(() -> "releaseAllFadingPlayers: failed to zero volume", e);
                }
                releasePlayer(fp.player);
            }
            fadingOutPlayers.clear();
        }
        fadingLoopRunning = false;
    }

    private static void cleanupAllPlayers() {
        cleanupAllPlayers(false);
    }

    /**
     * @param stopKeptPlayer Pauses the kept player, so a dismissed track stops. Other callers
     *        leave it ready for the next load.
     */
    private static void cleanupAllPlayers(boolean stopKeptPlayer) {
        // Not logError: cleanup is routine on every dismissal, and logError shows an error toast.
        logInfo(() -> "CLEANUP (reset crossfade state): " + dumpState());
        removeFromFading(pendingOutPlayer);
        releaseAllFadingPlayers();
        // The coordinator already uses this player, so it is kept (#1671). Its volume was
        // zeroed for the fade, and left at 0 the next track would play silently.
        ExoPlayerAccess pin = pendingInPlayer;
        if (pin != null) {
            try {
                pin.patch_setVolume(appVolume());
                if (stopKeptPlayer) {
                    pin.patch_setPlayWhenReady(false);
                    logInfo(() -> "cleanupAllPlayers: paused kept coordinator player @"
                            + System.identityHashCode(pin) + " (dismiss, stop dismissed track)");
                } else {
                    logInfo(() -> "cleanupAllPlayers: restored kept coordinator player @"
                            + System.identityHashCode(pin) + " volume (#1671 silent-playback guard)");
                }
            } catch (Exception e) {
                logWarn(() -> "cleanupAllPlayers: failed to restore kept coordinator player", e);
            }
        }
        pendingInPlayer = null;
        releasePlayer(pendingOutPlayer);
        ExoPlayerAccess cip = crossfadeInPlayer;
        if (cip != null && pin != null) {
            // The coordinator has moved on to the pending player.
            releasePlayer(cip);
        } else if (cip != null) {
            // Also owned by the coordinator, and mid fade-in its volume can still be below 1.0.
            try {
                cip.patch_setVolume(appVolume());
                if (stopKeptPlayer) cip.patch_setPlayWhenReady(false);
            } catch (Exception e) {
                logWarn(() -> "cleanupAllPlayers: failed to restore crossfade-in player", e);
            }
        }
        if (autoAdvanceCrossfadeActive) {
            logWarn(()-> "cleanupAllPlayers: clearing autoAdvanceCrossfadeActive mid-fade " + dumpState());
        }
        clearCrossfadeState();
    }

    private static void ensureFadingLoopRunning() {
        if (fadingLoopRunning) return;
        if (fadingOutPlayers.isEmpty()) return;
        fadingLoopRunning = true;
        mainHandler.post(CrossfadePatch::tickFadingLoop);
    }

    private static void tickFadingLoop() {
        synchronized (fadingOutPlayers) {
            Iterator<FadingPlayer> it = fadingOutPlayers.iterator();
            while (it.hasNext()) {
                FadingPlayer fp = it.next();
                float vol = fp.currentVolume();
                int playerState = -1;
                try {
                    playerState = fp.player.patch_getPlaybackState();
                } catch (Exception e) {
                    logWarn(() -> "fade-out: failed to read playback state", e);
                }
                try {
                    fp.player.patch_setVolume(Math.max(0.0f, vol));
                    long elapsed = System.currentTimeMillis() - fp.startTimeMs;
                    if (elapsed % 500 < TICK_MS) {
                        final int playerStateFinal = playerState;
                        logDebug(() -> String.format(Locale.US,
                                "fade-out: @%d vol=%.2f state=%d elapsed=%dms",
                                System.identityHashCode(fp.player), vol, playerStateFinal, elapsed));
                    }
                } catch (Exception e) {
                    final int playerStateFinal = playerState;
                    logWarn(()-> "fade-out setVolume threw: " + e.getMessage()
                            + " player=@" + System.identityHashCode(fp.player)
                            + " state=" + playerStateFinal);
                }

                if (fp.isComplete()) {
                    try {
                        fp.player.patch_setVolume(0.0f);
                    } catch (Exception e) {
                        logWarn(() -> "fade-out complete: failed to zero volume", e);
                    }
                    ExoPlayerAccess toRelease = fp.player;
                    mainHandler.postDelayed(() -> releasePlayer(toRelease), RELEASE_DRAIN_DELAY_MS);
                    it.remove();
                }
            }
        }

        if (!fadingOutPlayers.isEmpty()) {
            mainHandler.postDelayed(CrossfadePatch::tickFadingLoop, TICK_MS);
        } else {
            fadingLoopRunning = false;
            logDebug(() -> "Fading loop stopped, all fade-outs complete");
        }
    }

    /**
     * Injection point. Playback goes on in the foreground service, so neither the monitor
     * nor a running crossfade is stopped here (#1311, #1442).
     */
    public static void onActivityStop() {
        activityRunning = false;
        logInfo(() -> "onActivityStop");
        if (ADAPTIVE) Engine.onActivityStop();
    }

    /**
     * Injection point. crossfadeInPlayer is not released, the coordinator owns it across
     * activity recreation, unless it has moved on to a pending player.
     */
    public static void onActivityDestroy() {
        activityRunning = false;
        if (!crossfadeInProgress
                && pendingInPlayer == null
                && pendingOutPlayer == null
                && fadingOutPlayers.isEmpty()) {
            logInfo(() -> "onActivityDestroy, no in-flight crossfade state to release");
            return;
        }
        logInfo(() -> "onActivityDestroy, releasing in-flight crossfade state " + dumpState());
        stopAutoAdvanceMonitor();
        removeFromFading(pendingOutPlayer);
        releaseAllFadingPlayers();
        ExoPlayerAccess pi = pendingInPlayer;
        if (pi != null) {
            releasePlayer(crossfadeInPlayer);
            releasePlayer(pi);
        }
        releasePlayer(pendingOutPlayer);
        clearCrossfadeState();
    }

    /**
     * Injection point.
     */
    public static void onActivityStart() {
        activityRunning = true;
        logInfo(() -> "onActivityStart, " + Engine.describe());
        if (ADAPTIVE) {
            AdaptiveCrossfadePatch.onActivityStart();
            return;
        }

        // Pausing is per session, and the process is not always killed on swipe.
        // A recreated Activity can still be playing the video the user switched to.
        if (isCrossfadePaused && !EnableAudioVideoSwitchPatch.hasSelectedVideo()) {
            logDebug(() -> "onActivityStart: auto-resetting isCrossfadePaused to false");
            isCrossfadePaused = false;
        }

        // A recreated activity otherwise has no handler until another hook runs.
        tryAttachLongPressHandler();

        startAutoAdvanceMonitor();
    }

    private static volatile long lastCastCheckMs = 0;
    private static volatile boolean lastCastResult = false;
    private static final long CAST_CHECK_TTL_MS = 250;
    /**
     * Shown once per process, not on every track change while casting.
     */
    private static volatile boolean castUnstableToastShown = false;

    /**
     * The player swap flickers the MediaSession state, which receivers get as pause and
     * play commands, and strict ones drop the connection (#1549).
     */
    static boolean isAudioRoutedToCast() {
        // The Casting patch streams the audio of one player to the speaker, not through a cast route.
        // A crossfade would cut the end of every song there, and the speaker ignores the player
        // volume, so no fade is heard either.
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
                // A remote route decodes on the receiver, which is what breaks. Local decoding
                // (speaker, Bluetooth, wired, USB) is fine. MediaRouter2 is not on the classpath.
                MediaRouter mr = (MediaRouter) ctx.getSystemService(Context.MEDIA_ROUTER_SERVICE);
                // The adaptive engine mixes on the phone, so it also has to stop for the app's own
                // Google Cast route, which is not one for live audio.
                if (ADAPTIVE && CastFixesPatch.isCasting()) {
                    probe.append("cast route ");
                    casting = true;
                } else if (mr != null) {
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
                // MediaRouter does not reflect every remote output.
                if (!casting) {
                    AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
                    if (am != null) {
                        // noinspection WrongConstant
                        for (AudioDeviceInfo info : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                            int type = info.getType();
                            probe.append("dev{type=").append(type)
                                    .append(",id=").append(info.getId()).append("} ");
                            // No TYPE_REMOTE_SUBMIX: Android Auto and screen recording use it but
                            // decode locally. TODO: this also lets Samsung mirroring (#1549) through.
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
            // Otherwise crossfade would stop working with no visible reason.
            if (casting && !castUnstableToastShown) {
                castUnstableToastShown = true;
                try {
                    Utils.showToastShort(str("morphe_music_crossfade_cast_unstable_toast"));
                } catch (Exception e) {
                    logWarn(() -> "Cast routing: failed to show toast", e);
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

        logDebug(() -> "Session " + (isPaused ? "PAUSED" : "RESUMED")
                + " [inVideo=" + isCurrentlyInVideoMode()
                + " inProgress=" + crossfadeInProgress + "]");

        if (ADAPTIVE) {
            AdaptiveCrossfadePatch.onSessionPauseChanged();
        } else if (isPaused) {
            // Skips the silent video restore in abortCrossfadeNow, the user switches back with the toggle.
            audioModeWasForced = false;
            abortCrossfadeNow();
            stopAutoAdvanceMonitor();
        } else {
            startAutoAdvanceMonitor();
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
                logWarn(() -> "Haptic feedback failed", e);
            }

            Utils.showToastShort(str(isCrossfadePaused
                    ? "morphe_music_crossfade_paused_toast"
                    : "morphe_music_crossfade_resumed_toast"));
        }
    }

    /**
     * Injection point.
     */
    public static void onNbaCreated(Object nba) {
        lastNbaRef = new WeakReference<>(nba);
        logDebug(() -> "onNbaCreated: nba captured @" + System.identityHashCode(nba)
                + " class=" + nba.getClass().getSimpleName());
    }

    /**
     * Crossfade plays in audio mode only, unless the user paused it.
     */
    static boolean isCrossfadeActive() {
        return CROSSFADE_ENABLED && !isCrossfadePaused;
    }

    /**
     * Injection point.
     */
    public static boolean shouldBlockVideoToggle(Object nba) {
        if (!CROSSFADE_ENABLED) return false;
        lastNbaRef = new WeakReference<>(nba);
        tryAttachLongPressHandler();
        try {
            AudioVideoModeAccess toggle = (AudioVideoModeAccess) nba;
            boolean isAudioMode = toggle.patch_isAudioMode();

            logDebug(() -> "videoToggle: isAudioMode=" + isAudioMode
                    + " paused=" + isCrossfadePaused
                    + " inVideoMode(before)=" + inVideoMode);

            // Silent audio switches left subscribers out of sync, so the native toggle to
            // video can be a no-op for them and has to be replaced by a broadcast.
            if (isCrossfadePaused) {
                if (isAudioMode) {
                    try {
                        ((AudioVideoModeAccess) nba).patch_restoreVideoMode();
                        inVideoMode = true;
                        audioModeWasForced = false;
                        manualToggleSuppressionUntil = System.currentTimeMillis() + 500;
                        logDebug(() -> "videoToggle -> INTERCEPTED (audio->video while paused), applied broadcast restoreVideoMode");
                        return true;
                    } catch (Exception e) {
                        logWarn(()-> "videoToggle intercept failed, allowing natural toggle: " + e.getMessage());
                        return false;
                    }
                }
                manualToggleSuppressionUntil = System.currentTimeMillis() + 500;
                logDebug(() -> "videoToggle -> ALLOW (video->audio while paused)");
                return false;
            }

            if (isAudioMode) {
                logDebug(() -> "videoToggle -> BLOCK (audio->video while crossfade active)");
                Utils.showToastShort(str("morphe_music_crossfade_video_mode_disabled_toast"));
                return true;
            }

            inVideoMode = false;
            manualToggleSuppressionUntil = System.currentTimeMillis() + 500;
            logDebug(() -> "videoToggle -> ALLOW (video->audio, suppressing crossfade for 500ms)");
            return false;
        } catch (Exception e) {
            logWarn(()-> "Could not check video toggle state", e);
            return false;
        }
    }

    private static Object findNbaInChain() {
        Object atad = lastAtadRef != null ? lastAtadRef.get() : null;
        if (atad == null) return null;
        try {
            MedialibPlayerAccess player = (MedialibPlayerAccess) atad;
            Object chain = player.patch_getPlayerChain();
            int depth = 0;
            while (chain != null) {
                if (chain instanceof AudioVideoModeAccess) {
                    final int depthFinal = depth;
                    Object chainFinal = chain;
                    logDebug(() -> "findNbaInChain: found nba @" + System.identityHashCode(chainFinal)
                            + " class=" + chainFinal.getClass().getSimpleName()
                            + " at depth=" + depthFinal);
                    lastNbaRef = new WeakReference<>(chain);
                    return chain;
                }
                if (!(chain instanceof DelegateAccess)) break;
                Object next = ((DelegateAccess) chain).patch_getDelegate();
                if (next == null || next == chain) break;
                chain = next;
                depth++;
            }
        } catch (Exception e) {
            logDebug(() -> "findNbaInChain error: " + e.getMessage());
        }
        logWarn(()-> "findNbaInChain: nba not found in delegate chain, audio/video mode unknown");
        return null;
    }

    private static void forceAudioModeIfNeeded() {
        Object nba = lastNbaRef.get();
        if (nba == null) {
            nba = findNbaInChain();
        }
        if (nba == null) {
            logWarn(()-> "forceAudioModeIfNeeded: nba not found, cannot force audio mode. "
                    + "Video mode may be active. " + dumpState());
            return;
        }
        try {
            AudioVideoModeAccess toggle = (AudioVideoModeAccess) nba;
            if (!toggle.patch_isAudioMode()) {
                toggle.patch_forceAudioModeSilent();
                inVideoMode = false;
                audioModeWasForced = true;
                logDebug(() -> "Silently forced audio mode (no reactive broadcast to nmi)");
            }
        } catch (Exception e) {
            logWarn(()-> "Could not force audio mode: " + e.getMessage());
        }
    }

    private static void restoreVideoModeSilently() {
        Object nba = lastNbaRef.get();
        if (nba == null) return;
        try {
            ((AudioVideoModeAccess) nba).patch_restoreVideoModeSilent();
            inVideoMode = true;
            logDebug(() -> "Silently restored video mode preference (ready for next crossfade)");
        } catch (Exception e) {
            logWarn(()-> "Could not restore video mode: " + e.getMessage());
        }
    }

    private static boolean isCurrentlyInVideoMode() {
        Object nba = lastNbaRef != null ? lastNbaRef.get() : null;
        if (nba == null) {
            nba = findNbaInChain();
        }
        if (nba != null) {
            try {
                AudioVideoModeAccess toggle = (AudioVideoModeAccess) nba;
                boolean isAudio = toggle.patch_isAudioMode();
                inVideoMode = !isAudio;
                return !isAudio;
            } catch (Exception e) {
                logDebug(() -> "Could not query live video mode: " + e.getMessage());
            }
        }
        logWarn(()-> "isCurrentlyInVideoMode: nba not in chain, returning cached inVideoMode=" + inVideoMode
                + " (may be stale)");
        return inVideoMode;
    }

    private static int getCrossfadeDurationMs() {
        return Settings.CROSSFADE_DURATION.get().milliseconds;
    }

    /**
     * In its own class, so nothing is resolved until session control is first used.
     */
    private static final class ShuffleButtons {
        /**
         * The app versions have different shuffle buttons. Contains only the IDs that exist.
         */
        private static final int[] IDS = Stream.of(
                "queue_shuffle_button",
                "queue_shuffle",
                "playback_queue_shuffle_button_view",
                "overlay_queue_shuffle_button_view"
        ).mapToInt(ResourceUtils::getIdIdentifier).filter(id -> id != 0).toArray();

        static final View.OnLongClickListener LONG_CLICK_LISTENER = view -> {
            // The listener stays attached after session control is turned off.
            if (isSessionControlDisabled()) return false;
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

    /**
     * The hooks that attach the handler fire in quick bursts.
     */
    private static volatile boolean pendingLongPressAttach = false;

    private static boolean isSessionControlDisabled() {
        return !isCrossfadeEnabled() || !Settings.CROSSFADE_SESSION_CONTROL.get();
    }

    static void tryAttachLongPressHandler() {
        if (isSessionControlDisabled()) return;
        if (pendingLongPressAttach) return;
        pendingLongPressAttach = true;

        mainHandler.post(() -> {
            pendingLongPressAttach = false;
            tryAttachLongPressNow();
            registerLongPressLayoutListener();
        });
    }

    private static void tryAttachLongPressNow() {
        // The layout listener outlives changes to the session control setting.
        if (isSessionControlDisabled()) return;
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

    /**
     * Re-attaches on every layout and never removes itself, because the UI can rebind
     * the button's handlers at any time.
     */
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
            longPressLayoutListener = CrossfadePatch::tryAttachLongPressNow;
            longPressLayoutListenerHost = new WeakReference<>(decorView);
            decorView.getViewTreeObserver().addOnGlobalLayoutListener(longPressLayoutListener);
            logDebug(() -> "Long-press attach: registered GlobalLayoutListener");
        } catch (Exception e) {
            logWarn(() -> "registerLongPressLayoutListener failure", e);
        }
    }

    /**
     * Attaches to every shuffle button in the view tree and to the parent of each button.
     */
    private static void attachShuffleLongPress(View view, View decorView) {
        if (ShuffleButtons.isShuffleButton(view)) {
            // A long click listener survives the app rebinding its touch handler and keeps the normal tap.
            view.setOnLongClickListener(ShuffleButtons.LONG_CLICK_LISTENER);
            if (view.getParent() instanceof View parent && parent != decorView) {
                parent.setOnLongClickListener(ShuffleButtons.LONG_CLICK_LISTENER);
            }
            logDebug(() -> "Long-press attach: " + view);
        }
    }

}
