/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.view.Surface;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.music.patches.CrossfadePatch.ExoPlayerAccess;
import app.morphe.extension.music.patches.CrossfadePatch.MedialibPlayerAccess;
import app.morphe.extension.music.patches.CrossfadePatch.PlayerCoordinatorAccess;
import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.settings.Settings;

/**
 * Fakes and helpers for the Crossfade unit tests.
 *
 * <p>Unit tests run against the Android stubs with default return values, so {@code Handler}
 * posts do nothing and {@code SystemClock.uptimeMillis()} is always 0. The tests run the fade
 * tick themselves and move time by setting the fade start fields to negative values: with the
 * clock at 0, a start of {@code -ms} means {@code ms} have passed.
 */
final class CrossfadeTestEnv {

    static final int STATE_IDLE = 1;
    static final int STATE_BUFFERING = 2;
    static final int STATE_READY = 3;
    static final int STATE_ENDED = 4;

    // Stoppage reasons, from the app's STOPPAGE_* names.
    static final int REASON_USER_INTENT = 2;
    static final int REASON_AUDIO_FOCUS = 4;
    static final int REASON_DIRECTOR_RESET = 5;
    static final int REASON_PLAYBACK_INTERRUPTED = 8;
    static final int REASON_SEEK = 10;
    static final int REASON_GENERIC_PAUSE = 19;
    static final int REASON_PLAYER_SWITCH = 20;
    static final int REASON_STILL_WATCHING_PROMPT = 43;
    static final int REASON_SLEEP_TIMER_END = 44;

    /**
     * The default pause and resume fade duration.
     */
    static final long FADE_MS = 400;
    static final float APP_VOLUME = 0.8f;
    static final float EPSILON = 0.0001f;

    private CrossfadeTestEnv() {
    }

    /**
     * ExoPlayer with the state, position and volume the fade reads and writes.
     */
    static class FakeExo implements ExoPlayerAccess {
        int state = STATE_READY;
        long position = 60_000;
        float volume = APP_VOLUME;
        final List<Float> volumes = new ArrayList<>();
        final List<Long> seeks = new ArrayList<>();

        @Override public int patch_getPlaybackState() { return state; }
        @Override public long patch_getCurrentPosition() { return position; }
        long duration = 300_000;
        @Override public long patch_getDuration() { return duration; }
        @Override public void patch_setVolume(float v) { volume = v; volumes.add(v); }
        boolean playWhenReady = true;
        boolean released;
        @Override public void patch_setPlayWhenReady(boolean play) { playWhenReady = play; }
        @Override public void patch_setVideoSurface(Surface surface) { }
        @Override public void patch_seekTo(long positionMs) { seeks.add(positionMs); position = positionMs; }
        int audioSession;
        @Override public int patch_getAudioSessionId() { return audioSession; }
        @Override public void patch_release() { released = true; }
        @Override public Object patch_getListenerSet() { return null; }
        @Override public void patch_setDltCallback(Object dlt) { }
        @Override public void patch_addDirectListener(Object listener) { }
        @Override public void patch_removeDirectListener(Object listener) { }
        boolean detached;
        @Override public void patch_detachCwhFromEventDispatch() { detached = true; }
    }

    /**
     * Player coordinator. Its volume is the app's own volume, including normalization.
     */
    static final class FakeCoordinator implements PlayerCoordinatorAccess {
        Object exo;
        float appVolume = APP_VOLUME;
        /**
         * Null until {@link #withPlayerFactory()}, so tests that do not create players fail fast.
         */
        FakeSession session;
        Object loadControl;
        FakeSharedState sharedState;
        FakeSharedCallback sharedCallback;

        FakeCoordinator(Object exo) { this.exo = exo; }

        FakeCoordinator withPlayerFactory() {
            sharedCallback = new FakeSharedCallback();
            session = new FakeSession(new FakePlayerFactory(sharedCallback));
            loadControl = new Object();
            sharedState = new FakeSharedState();
            return this;
        }

        @Override public Object patch_getExoPlayer() { return exo; }
        @Override public void patch_setExoPlayer(Object player) { exo = player; }
        @Override public void patch_setPlayerWithBindings(Object player) { exo = player; }
        @Override public Object patch_getSession() { return session; }
        @Override public Object patch_getLoadControl() { return loadControl; }
        @Override public Object patch_getSharedState() { return sharedState; }
        @Override public Object patch_getSharedCallback() { return sharedCallback; }
        @Override public Object patch_getVideoSurface() { return null; }
        @Override public Object patch_getCoordinatorListener() { return null; }
        @Override public float patch_getVolume() { return appVolume; }
    }

    static final class FakeSession implements CrossfadePatch.SessionAccess {
        final FakePlayerFactory factory;
        FakeSession(FakePlayerFactory factory) { this.factory = factory; }
        @Override public Object patch_getFactory() { return factory; }
    }

    /**
     * YouTube Music's player factory. A new player starts buffering, as after a load.
     */
    static final class FakePlayerFactory implements CrossfadePatch.PlayerFactoryAccess {
        final FakeSharedCallback callback;
        final List<FakeExo> created = new ArrayList<>();
        FakePlayerFactory(FakeSharedCallback callback) { this.callback = callback; }

        @Override
        public Object patch_createPlayer(Object coordinator, Object loadControl, int flags) {
            FakeExo player = new FakeExo();
            player.state = STATE_BUFFERING;
            player.position = 0;
            player.audioSession = 100 + created.size();
            // The real factory attaches the new player to the shared AnalyticsCollector.
            callback.cqb = new Object();
            created.add(player);
            return player;
        }
    }

    static final class FakeSharedState implements CrossfadePatch.SharedStateAccess {
        Object timeline = new Object();
        @Override public Object patch_getTimeline() { return timeline; }
        @Override public void patch_setTimeline(Object t) { timeline = t; }
    }

    static final class FakeSharedCallback implements CrossfadePatch.SharedCallbackAccess {
        Object cqb = new Object();
        Object dlt;
        @Override public Object patch_getCqb() { return cqb; }
        @Override public void patch_setCqb(Object c) { cqb = c; }
        @Override public Object patch_getDlt() { return dlt; }
        @Override public void patch_setDlt(Object d) { dlt = d; }
    }

    /**
     * Medialib player. Like the real bridge, {@link #patch_pauseVideo} calls the hooked pauseVideo,
     * so the hook runs again and must let the held-back pause through.
     */
    static final class FakeMedialibPlayer implements MedialibPlayerAccess {
        Object chain;
        /**
         * Pauses that reached the app, which happens when the hook lets them through.
         */
        final List<Integer> pausesReachingApp = new ArrayList<>();

        FakeMedialibPlayer(Object chain) { this.chain = chain; }

        /**
         * A pause that starts in the app, such as the pause button.
         */
        void pause(int reason) {
            if (!CrossfadePatch.onBeforePauseVideo(this, reason)) {
                pausesReachingApp.add(reason);
            }
        }

        @Override public Object patch_getPlayerChain() { return chain; }
        @Override public void patch_playNextInQueue() { }
        final List<Object> loads = new ArrayList<>();
        /**
         * What the app does on a load after the hook, such as applying its volume.
         */
        Runnable afterLoad;
        @Override public void patch_loadVideoWith(Object descriptor) {
            loads.add(descriptor);
            CrossfadePatch.onBeforeLoadVideo(this, descriptor);
            if (afterLoad != null) afterLoad.run();
        }
        @Override public void patch_pauseVideo(int reason) { pause(reason); }
    }

    /**
     * One playing track: a medialib player whose chain ends at a coordinator with an ExoPlayer.
     */
    static final class Rig {
        final FakeExo exo = new FakeExo();
        final FakeCoordinator coordinator = new FakeCoordinator(exo);
        final FakeMedialibPlayer medialib = new FakeMedialibPlayer(coordinator);

        float level() {
            return exo.volume / coordinator.appVolume;
        }
    }

    static void bootstrap() {
        LyricsTestEnv.bootstrap();
    }

    /**
     * Runs one poll of the pending player, as the main handler would. The poll is an anonymous
     * class, found by the method that posts it.
     */
    static void pollPending(ExoPlayerAccess player) {
        try {
            for (int i = 1; ; i++) {
                Class<?> type = Class.forName(CrossfadePatch.class.getName() + "$" + i);
                Method method = type.getEnclosingMethod();
                if (method == null || !method.getName().equals("pollForNewTrackReady")) continue;
                Constructor<?> constructor = type.getDeclaredConstructors()[0];
                constructor.setAccessible(true);
                Object[] args = new Object[constructor.getParameterCount()];
                for (int p = 0; p < args.length; p++) {
                    // Times, which only have to be in the future.
                    args[p] = constructor.getParameterTypes()[p] == long.class ? Long.MAX_VALUE : player;
                }
                ((Runnable) constructor.newInstance(args)).run();
                return;
            }
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("No ready poll", e);
        }
    }

    static void setSettings(boolean pauseFade, boolean resumeFade) {
        Settings.CROSSFADE_PAUSE_FADE.save(pauseFade);
        Settings.CROSSFADE_RESUME_FADE.save(resumeFade);
        Settings.CROSSFADE_PAUSE_FADE_DURATION.save(CrossfadePatch.PauseFadeDuration.MILLISECONDS_400);
    }

    /**
     * Puts the pause fade state back to how it is at app start, minus the first-load startup
     * resume, which tests turn on themselves.
     */
    static void resetState() {
        set("pauseFadeBypass", false);
        set("pauseFadePlayer", null);
        set("pauseFadeCoordinator", null);
        set("pauseFadeRunning", false);
        set("pauseFadingOut", false);
        set("pauseFadeStartMs", 0L);
        set("pauseFadeStartLevel", 1.0f);
        set("pauseFadeLevel", 1.0f);
        set("pauseFadeWaitingForAudio", false);
        set("pauseFadeResumePositionMs", 0L);
        set("pauseFadeWaitStartMs", 0L);
        set("pauseFadeTrackPlaying", false);
        // The clock is always 0, so a last load at 0 would look like one that just happened.
        set("pauseFadeLastLoadMs", -1_000_000L);
        set("pauseFadeFirstLoad", false);
        set("pauseFadeStartupResume", false);
        set("pauseFadeSilenceReached", false);
        set("silentWatchLastPositionMs", -1L);
        set("silentWatchAdvances", 0);
        set("crossfadeInProgress", false);
        set("activityRunning", false);
        set("castDisclaimerBypass", false);
        set("repeatSelfRestartPlayer", null);
        set("skipWithoutCrossfadeUntilMs", 0L);
        // Crossfade itself and the seek crossfade, off unless a test turns them on.
        set("CROSSFADE_ENABLED", false);
        set("crossfadeInProgress", false);
        set("isCrossfadePaused", false);
        set("playerIsPlaying", true);
        set("lastLoadDescriptor", null);
        set("pendingInPlayer", null);
        set("pendingOutPlayer", null);
        set("crossfadeInPlayer", null);
        set("activeCoordinator", null);
        set("seekShadowPlayer", null);
        set("seekShadowLoading", false);
        set("lastTimeBarTouchMs", 0L);
        set("seekTouchEnded", false);
        set("seekAwaitingRelease", false);
        set("seekTargetMs", -1L);
        set("seekTargetReapplied", false);
        set("seekArmedAtMs", 0L);
        set("seekCommittedAtMs", 0L);
        set("seekCrossfadeDurationMs", 0L);
        set("seekFadeInRunning", false);
        // Pause and play events this close together count as one.
        set("lastPauseEventMs", 0L);
        set("lastPlayEventMs", 0L);
        set("monitorTriggeredSkip", false);
        set("autoAdvanceCrossfadeActive", false);
        set("queueAdvancedByMonitor", false);
        set("activityRunning", false);
        set("pendingLoadIssued", false);
        set("currentFadeInVolume", 0.0f);
        set("autoAdvanceMonitorRunnable", null);
        set("sabrStreamCheck", (java.util.function.BooleanSupplier) () -> false);
        set("streamFetchCheck", (java.util.function.BooleanSupplier) () -> false);
        set("pollIdleStreakStartMs", 0L);
        ((java.util.Collection<?>) get("fadingOutPlayers")).clear();
    }

    /**
     * Runs one tick of the pause fade, as the main handler would.
     */
    static void tick() {
        ((Runnable) get("PAUSE_FADE_TICK")).run();
    }

    /**
     * Makes {@code ms} pass since the ramp started.
     */
    static void rampElapsed(long ms) {
        set("pauseFadeStartMs", -ms);
    }

    /**
     * Makes {@code ms} pass since the fade in started waiting for audio.
     */
    static void waitElapsed(long ms) {
        set("pauseFadeWaitStartMs", -ms);
    }

    /**
     * Runs the ramp to its end.
     */
    static void finishRamp() {
        rampElapsed(FADE_MS);
        tick();
        // A fade out holds the silence for a tick before the pause.
        if (running()) tick();
    }

    /**
     * Runs one poll of the watch on a silent pause, as the main handler would.
     */
    static void silentWatchPoll() {
        ((Runnable) get("SILENT_PAUSE_WATCH")).run();
    }

    static boolean running() {
        return (boolean) get("pauseFadeRunning");
    }

    static boolean waitingForAudio() {
        return (boolean) get("pauseFadeWaitingForAudio");
    }

    static void set(String name, Object value) {
        try {
            Field field = CrossfadePatch.class.getDeclaredField(name);
            field.setAccessible(true);
            field.set(null, value);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("No CrossfadePatch field " + name, e);
        }
    }

    static Object get(String name) {
        try {
            Field field = CrossfadePatch.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(null);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("No CrossfadePatch field " + name, e);
        }
    }

    static Object call(String name, Class<?>[] types, Object... args) {
        try {
            Method method = CrossfadePatch.class.getDeclaredMethod(name, types);
            method.setAccessible(true);
            return method.invoke(null, args);
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw new AssertionError("CrossfadePatch." + name + " threw", e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("No CrossfadePatch method " + name, e);
        }
    }
}
