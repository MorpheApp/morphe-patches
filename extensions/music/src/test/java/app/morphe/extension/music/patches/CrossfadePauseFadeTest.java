/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static app.morphe.extension.music.patches.CrossfadeTestEnv.*;

import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.List;

import app.morphe.extension.music.settings.Settings;

/**
 * Fade out on pause: which pauses fade, how the volume falls, and that the held-back pause
 * always reaches the app exactly once.
 */
public class CrossfadePauseFadeTest {

    private Rig rig;

    @BeforeClass
    public static void bootstrapSettings() {
        bootstrap();
    }

    @Before
    public void setUp() {
        resetState();
        setSettings(true, true);
        rig = new Rig();
        // The track is playing.
        set("pauseFadeTrackPlaying", true);
    }

    @Test
    public void userPauseIsHeldBackUntilTheFadeOutEnds() {
        rig.medialib.pause(REASON_GENERIC_PAUSE);

        assertTrue("A fade out is running", running());
        assertTrue("The app has not paused yet", rig.medialib.pausesReachingApp.isEmpty());
    }

    @Test
    public void fadeOutFollowsTheEqualPowerCurveOnTopOfTheAppVolume() {
        rig.medialib.pause(REASON_GENERIC_PAUSE);

        rampElapsed(FADE_MS / 2);
        tick();
        // cos(pi/4) of the app volume, which keeps its volume normalization.
        assertEquals(APP_VOLUME * (float) Math.cos(Math.PI / 4), rig.exo.volume, EPSILON);

        rampElapsed(FADE_MS * 3 / 4);
        tick();
        assertEquals(APP_VOLUME * (float) Math.cos(3 * Math.PI / 8), rig.exo.volume, EPSILON);
    }

    @Test
    public void volumeOnlyFallsDuringTheFadeOut() {
        rig.medialib.pause(REASON_GENERIC_PAUSE);
        float previous = rig.exo.volume;
        for (long ms = 0; ms <= FADE_MS; ms += 50) {
            rampElapsed(ms);
            tick();
            assertTrue("Volume rose at " + ms + "ms", rig.exo.volume <= previous + EPSILON);
            previous = rig.exo.volume;
        }
    }

    @Test
    public void heldPauseReachesTheAppOnceWithItsReasonWhenTheFadeEnds() {
        rig.medialib.pause(REASON_GENERIC_PAUSE);
        finishRamp();

        assertEquals(List.of(REASON_GENERIC_PAUSE), rig.medialib.pausesReachingApp);
        assertEquals("Silent after the fade", 0.0f, rig.exo.volume, EPSILON);
        assertFalse(running());
    }

    @Test
    public void everyPauseAPersonAsksForFades() {
        int[] reasons = {
                REASON_USER_INTENT,
                REASON_AUDIO_FOCUS,
                REASON_GENERIC_PAUSE,
                REASON_STILL_WATCHING_PROMPT,
                REASON_SLEEP_TIMER_END,
        };
        for (int reason : reasons) {
            resetState();
            set("pauseFadeTrackPlaying", true);
            Rig r = new Rig();

            r.medialib.pause(reason);
            assertTrue("Reason " + reason + " should fade", r.medialib.pausesReachingApp.isEmpty());
            finishRamp();
            assertEquals(List.of(reason), r.medialib.pausesReachingApp);
        }
    }

    @Test
    public void internalPausesGoThroughAtOnce() {
        int[] reasons = {REASON_PLAYBACK_INTERRUPTED, REASON_SEEK, REASON_PLAYER_SWITCH, 1, 3, 14, 41};
        for (int reason : reasons) {
            resetState();
            set("pauseFadeTrackPlaying", true);
            Rig r = new Rig();

            r.medialib.pause(reason);
            assertEquals("Reason " + reason + " should not fade",
                    List.of(reason), r.medialib.pausesReachingApp);
            assertFalse(running());
            assertEquals(APP_VOLUME, r.exo.volume, EPSILON);
        }
    }

    @Test
    public void pauseGoesThroughAtOnceWhenTheSettingIsOff() {
        setSettings(false, true);

        rig.medialib.pause(REASON_GENERIC_PAUSE);

        assertEquals(List.of(REASON_GENERIC_PAUSE), rig.medialib.pausesReachingApp);
        assertTrue("Volume untouched", rig.exo.volumes.isEmpty());
    }

    @Test
    public void secondPauseDuringTheFadeIsSwallowed() {
        rig.medialib.pause(REASON_GENERIC_PAUSE);
        rampElapsed(100);
        tick();
        rig.medialib.pause(REASON_GENERIC_PAUSE);

        assertTrue(rig.medialib.pausesReachingApp.isEmpty());
        finishRamp();
        assertEquals("Only one pause reaches the app", List.of(REASON_GENERIC_PAUSE),
                rig.medialib.pausesReachingApp);
    }

    @Test
    public void seekDuringTheFadeCancelsItAndRestoresTheVolume() {
        rig.medialib.pause(REASON_GENERIC_PAUSE);
        rampElapsed(200);
        tick();
        assertTrue(rig.exo.volume < APP_VOLUME);

        rig.medialib.pause(REASON_SEEK);

        assertFalse(running());
        assertEquals(APP_VOLUME, rig.exo.volume, EPSILON);
        assertEquals("Only the seek's own pause reached the app", List.of(REASON_SEEK),
                rig.medialib.pausesReachingApp);
    }

    @Test
    public void stopDuringTheFadeDropsTheHeldPauseAndRestoresTheVolume() {
        rig.medialib.pause(REASON_GENERIC_PAUSE);
        rampElapsed(200);
        tick();

        CrossfadePatch.onBeforeStopVideo(rig.medialib, 2);

        assertFalse(running());
        assertEquals(APP_VOLUME, rig.exo.volume, EPSILON);
        assertTrue(rig.medialib.pausesReachingApp.isEmpty());
    }

    @Test
    public void newTrackDuringTheFadeDropsTheHeldPause() {
        rig.medialib.pause(REASON_GENERIC_PAUSE);
        rampElapsed(200);
        tick();

        CrossfadePatch.onBeforeLoadVideo(rig.medialib, new Object());

        assertFalse(running());
        assertEquals(APP_VOLUME, rig.exo.volume, EPSILON);
        assertTrue(rig.medialib.pausesReachingApp.isEmpty());
    }

    @Test
    public void pauseDuringACrossfadeGoesThroughAtOnce() {
        set("crossfadeInProgress", true);

        rig.medialib.pause(REASON_GENERIC_PAUSE);

        assertEquals(List.of(REASON_GENERIC_PAUSE), rig.medialib.pausesReachingApp);
        assertFalse(running());
    }

    @Test
    public void pauseOfAStoppedOrEndedPlayerGoesThroughAtOnce() {
        for (int state : new int[]{STATE_IDLE, STATE_ENDED}) {
            resetState();
            Rig r = new Rig();
            r.exo.state = state;

            r.medialib.pause(REASON_GENERIC_PAUSE);

            assertEquals(List.of(REASON_GENERIC_PAUSE), r.medialib.pausesReachingApp);
        }
    }

    @Test
    public void bufferingPlayerStillFades() {
        rig.exo.state = STATE_BUFFERING;

        rig.medialib.pause(REASON_GENERIC_PAUSE);

        assertTrue(running());
        assertTrue(rig.medialib.pausesReachingApp.isEmpty());
    }

    @Test
    public void trackWithoutExoPlayerPausesAtOnce() {
        // The Android framework MediaPlayer fallback has no coordinator at the end of the chain.
        rig.medialib.chain = new Object();

        rig.medialib.pause(REASON_GENERIC_PAUSE);

        assertEquals(List.of(REASON_GENERIC_PAUSE), rig.medialib.pausesReachingApp);
        assertFalse(running());
    }

    @Test
    public void repeatedPauseAfterAFadedPauseGoesThroughAtOnce() {
        rig.medialib.pause(REASON_GENERIC_PAUSE);
        finishRamp();

        // The app can repeat a pause. Nothing is audible, so it must not fade silence.
        rig.medialib.pause(REASON_GENERIC_PAUSE);

        assertEquals(List.of(REASON_GENERIC_PAUSE, REASON_GENERIC_PAUSE), rig.medialib.pausesReachingApp);
        assertFalse(running());
    }

    @Test
    public void fadeOutFromHalfVolumeTakesHalfTheTime() {
        // A pause in the middle of a fade in.
        set("pauseFadePlayer", rig.exo);
        set("pauseFadeCoordinator", rig.coordinator);
        set("pauseFadeLevel", 0.5f);

        rig.medialib.pause(REASON_GENERIC_PAUSE);
        rampElapsed(FADE_MS / 2);
        tick();
        // The silence is held for a tick, then the pause goes through.
        tick();

        assertEquals("Done after half the duration", List.of(REASON_GENERIC_PAUSE),
                rig.medialib.pausesReachingApp);
        assertEquals(0.0f, rig.exo.volume, EPSILON);
    }

    @Test
    public void pauseRightAsTheFadeInStartsGoesThroughAtOnce() {
        // Resumed from a pause, the audio started, and the ramp is barely up.
        set("pauseFadeTrackPlaying", false);
        CrossfadePatch.onPlayVideo(rig.medialib);
        rig.exo.position += 100;
        tick();
        rampElapsed(40);
        tick();
        assertTrue((float) get("pauseFadeLevel") < 0.05f);

        rig.medialib.pause(REASON_GENERIC_PAUSE);

        assertEquals("No fade of near silence", List.of(REASON_GENERIC_PAUSE),
                rig.medialib.pausesReachingApp);
        assertFalse(running());
        assertEquals(0.0f, rig.exo.volume, EPSILON);
    }

    @Test
    public void pauseFadeWorksWhileCrossfadeItselfIsOff() {
        // Crossfade needs a spoof client without SABR, the pause fade does not.
        assertFalse((boolean) get("CROSSFADE_ENABLED"));

        rig.medialib.pause(REASON_GENERIC_PAUSE);
        finishRamp();

        assertEquals(List.of(REASON_GENERIC_PAUSE), rig.medialib.pausesReachingApp);
    }

    // region Pause near the end of the song

    @Test
    public void pauseNearTheEndFadesOutBeforeTheSongEnds() {
        // 500 ms left: the fade ends 300 ms before the song, instead of running past its end.
        rig.exo.position = rig.exo.duration - 500;

        rig.medialib.pause(REASON_GENERIC_PAUSE);

        assertTrue(running());
        assertEquals(200L, (long) get("pauseFadeDurationMs"));
    }

    @Test
    public void pauseInTheLastMomentsOfTheSongPausesAtOnce() {
        rig.exo.position = rig.exo.duration - 350;

        rig.medialib.pause(REASON_GENERIC_PAUSE);

        assertFalse(running());
        assertEquals(List.of(REASON_GENERIC_PAUSE), rig.medialib.pausesReachingApp);
    }

    @Test
    public void pauseWhileTheCrossfadeSkipIsOnItsWayPausesAtOnce() {
        set("monitorTriggeredSkip", true);

        rig.medialib.pause(REASON_GENERIC_PAUSE);

        assertFalse("A held pause would be replaced by the skip", running());
        assertEquals(List.of(REASON_GENERIC_PAUSE), rig.medialib.pausesReachingApp);
    }

    @Test
    public void pauseFadesAgainOnceTheCrossfadeSkipArrived() {
        // MEDIA_NEXT from the monitor can reach stopVideo(5) without passing through playNext.
        set("CROSSFADE_ENABLED", true);
        set("lastAtadRef", new java.lang.ref.WeakReference<Object>(rig.medialib));
        set("monitorTriggeredSkip", true);
        set("queueAdvancedByMonitor", true);
        app.morphe.extension.music.settings.Settings.CROSSFADE_ON_AUTO_ADVANCE.save(false);
        try {
            CrossfadePatch.onBeforeStopVideo(rig.medialib, 5);
        } finally {
            app.morphe.extension.music.settings.Settings.CROSSFADE_ON_AUTO_ADVANCE.resetToDefault();
            set("CROSSFADE_ENABLED", false);
        }
        assertFalse((Boolean) get("monitorTriggeredSkip"));

        rig.medialib.pause(REASON_GENERIC_PAUSE);

        assertTrue("Every pause after the song changed went through without a fade", running());
    }

    @Test
    public void pauseFadesAgainAfterTheCrossfadeEnds() {
        set("monitorTriggeredSkip", true);

        call("clearCrossfadeState", new Class<?>[]{});
        rig.medialib.pause(REASON_GENERIC_PAUSE);

        assertTrue(running());
    }

    // endregion

    // region End of song monitor

    private Runnable startMonitor() {
        set("CROSSFADE_ENABLED", true);
        app.morphe.extension.music.settings.Settings.CROSSFADE_ON_AUTO_ADVANCE.save(true);
        set("lastAtadRef", new java.lang.ref.WeakReference<Object>(rig.medialib));
        call("startAutoAdvanceMonitor", new Class<?>[]{});
        return (Runnable) get("autoAdvanceMonitorRunnable");
    }

    private void pollAt(Runnable monitor, long remainingMs) {
        rig.exo.position = rig.exo.duration - remainingMs;
        monitor.run();
    }

    private boolean monitorTriggered() {
        return get("autoAdvanceMonitorRunnable") == null;
    }

    @Test
    public void monitorStartsTheCrossfadeWhilePlaying() {
        Runnable monitor = startMonitor();

        pollAt(monitor, 2_000);
        pollAt(monitor, 1_900);

        assertTrue(monitorTriggered());
    }

    @Test
    public void pausedSongNearItsEndIsNotSkipped() {
        // The pause fade ended inside the crossfade window. The player is paused but still ready.
        Runnable monitor = startMonitor();

        pollAt(monitor, 2_000);
        pollAt(monitor, 2_000);
        pollAt(monitor, 2_000);

        assertFalse("A skip would play the next song after the pause", monitorTriggered());
    }

    @Test
    public void resumeFadingInHoldsTheCrossfadeOff() {
        Runnable monitor = startMonitor();
        set("pauseFadeRunning", true);
        set("pauseFadingOut", false);

        pollAt(monitor, 2_000);
        pollAt(monitor, 1_900);

        assertFalse("The fade-out would start from full volume", monitorTriggered());
    }

    // endregion

    // region Timing of the pause against the fade

    @Test
    public void silenceIsHeldBeforeThePause() {
        rig.medialib.pause(REASON_GENERIC_PAUSE);

        rampElapsed(FADE_MS);
        tick();
        assertEquals("Silent at the end of the fade", 0.0f, rig.exo.volume, EPSILON);
        assertTrue("The pause waits until the silence is heard", rig.medialib.pausesReachingApp.isEmpty());

        tick();
        assertEquals(List.of(REASON_GENERIC_PAUSE), rig.medialib.pausesReachingApp);
    }

    @Test
    public void playDuringTheHeldSilenceFadesBackInWithoutPausing() {
        rig.medialib.pause(REASON_GENERIC_PAUSE);
        rampElapsed(FADE_MS);
        tick();

        CrossfadePatch.onPlayVideo(rig.medialib);
        finishRamp();

        assertTrue(rig.medialib.pausesReachingApp.isEmpty());
        assertEquals(APP_VOLUME, rig.exo.volume, EPSILON);
    }

    private void pauseFully() {
        rig.medialib.pause(REASON_AUDIO_FOCUS);
        finishRamp();
        assertEquals(1, rig.medialib.pausesReachingApp.size());
    }

    @Test
    public void playbackResumedWithoutPlayVideoFadesIn() {
        // A transient audio focus loss, such as a call: the app restarts its player directly.
        pauseFully();

        silentWatchPoll();
        rig.exo.position += 50;
        silentWatchPoll();
        rig.exo.position += 50;
        silentWatchPoll();

        assertTrue("Fading in, not left playing at zero volume", running());
        assertFalse("The audio is already playing", waitingForAudio());
        finishRamp();
        assertEquals(APP_VOLUME, rig.exo.volume, EPSILON);
    }

    @Test
    public void pausedPlayerIsNotTakenForPlaying() {
        pauseFully();

        for (int i = 0; i < 5; i++) silentWatchPoll();

        assertFalse(running());
        assertEquals(0.0f, rig.exo.volume, EPSILON);
    }

    @Test
    public void seekWhilePausedIsNotTakenForPlaying() {
        pauseFully();

        silentWatchPoll();
        rig.exo.position += 30_000;
        silentWatchPoll();
        rig.exo.position += 20_000;
        silentWatchPoll();

        assertFalse(running());
    }

    @Test
    public void playbackResumedWithoutPlayVideoGetsItsVolumeBackWhenResumeFadeIsOff() {
        pauseFully();
        Settings.CROSSFADE_RESUME_FADE.save(false);

        silentWatchPoll();
        rig.exo.position += 50;
        silentWatchPoll();
        rig.exo.position += 50;
        silentWatchPoll();

        assertEquals(APP_VOLUME, rig.exo.volume, EPSILON);
    }

    @Test
    public void fadeInStartsWhereTheAudioStarted() {
        pauseFully();
        CrossfadePatch.onPlayVideo(rig.medialib);
        assertTrue(waitingForAudio());

        // The audio has played 60 ms by the time the position shows it.
        rig.exo.position += 60;
        tick();

        assertEquals(-60L, (long) get("pauseFadeStartMs"));
    }

    // endregion
}
