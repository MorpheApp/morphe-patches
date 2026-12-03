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

/**
 * Fade in on resume: every resume fades in, but never a crossfade between tracks, a new track,
 * a track that starts over, or a play while already playing. The ramp waits for the resumed
 * player to be heard, so it is not over before the audio, which comes later over Bluetooth.
 */
public class CrossfadeResumeFadeTest {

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
    }

    /**
     * Plays a paused track, then lets its position move as the audio starts.
     */
    private void resumeAndStartAudio() {
        CrossfadePatch.onPlayVideo(rig.medialib);
        rig.exo.position += 100;
        tick();
    }

    private void pauseWithFade() {
        set("pauseFadeTrackPlaying", true);
        rig.medialib.pause(REASON_GENERIC_PAUSE);
        finishRamp();
    }

    @Test
    public void resumeAfterAFadedPauseFadesIn() {
        pauseWithFade();

        resumeAndStartAudio();
        rampElapsed(FADE_MS / 2);
        tick();
        float middle = rig.level();
        finishRamp();

        assertTrue("Partly up halfway: " + middle, middle > 0.0f && middle < 1.0f);
        assertEquals(APP_VOLUME, rig.exo.volume, EPSILON);
        assertFalse(running());
    }

    @Test
    public void resumeAfterAnUnfadedPauseAlsoFadesIn() {
        setSettings(false, true);
        set("pauseFadeTrackPlaying", true);
        rig.medialib.pause(REASON_GENERIC_PAUSE);

        CrossfadePatch.onPlayVideo(rig.medialib);

        assertTrue(running());
        assertEquals("Silent before the first buffer", 0.0f, rig.exo.volume, EPSILON);
    }

    @Test
    public void firstPlayAfterAColdStartFadesIn() {
        // Nothing has played since the process started.
        CrossfadePatch.onPlayVideo(rig.medialib);

        assertTrue(running());
        assertEquals(0.0f, rig.exo.volume, EPSILON);
    }

    @Test
    public void fadeInHoldsSilenceUntilTheAudioStarts() {
        pauseWithFade();
        CrossfadePatch.onPlayVideo(rig.medialib);

        // The player is still starting: ready, but the position has not moved yet.
        waitElapsed(300);
        tick();
        assertTrue(waitingForAudio());
        assertEquals(0.0f, rig.exo.volume, EPSILON);

        // Buffering does not count as playing, even when the position moves.
        rig.exo.state = STATE_BUFFERING;
        rig.exo.position += 200;
        tick();
        assertTrue(waitingForAudio());

        rig.exo.state = STATE_READY;
        rig.exo.position += 100;
        tick();
        assertFalse("Ramping once the audio starts", waitingForAudio());
    }

    @Test
    public void appVolumeChangeWhileWaitingIsSilencedAgain() {
        pauseWithFade();
        CrossfadePatch.onPlayVideo(rig.medialib);

        // The app sets its volume while it starts the player.
        rig.exo.patch_setVolume(APP_VOLUME);
        tick();

        assertEquals(0.0f, rig.exo.volume, EPSILON);
    }

    @Test
    public void fadeInIsGentleAtTheStart() {
        pauseWithFade();
        resumeAndStartAudio();

        rampElapsed(FADE_MS / 4);
        tick();

        // Quadratic: a quarter of the way in is 1/16 of full volume. Equal power would be
        // at 38% already, which sounds like no fade from silence.
        assertEquals(1.0f / 16, rig.level(), EPSILON);
    }

    @Test
    public void volumeOnlyRisesDuringTheFadeIn() {
        pauseWithFade();
        resumeAndStartAudio();
        float previous = rig.exo.volume;
        // The ramp started where the audio did, a little before it was seen.
        long startedAt = -(long) get("pauseFadeStartMs");
        for (long ms = startedAt; ms <= FADE_MS; ms += 50) {
            rampElapsed(ms);
            tick();
            assertTrue("Volume fell at " + ms + "ms", rig.exo.volume >= previous - EPSILON);
            previous = rig.exo.volume;
        }
    }

    @Test
    public void audioThatNeverStartsGetsItsVolumeBackAfterTheTimeout() {
        pauseWithFade();
        CrossfadePatch.onPlayVideo(rig.medialib);

        waitElapsed(2_000);
        tick();
        assertFalse(waitingForAudio());
        finishRamp();

        assertEquals("Never left silent", APP_VOLUME, rig.exo.volume, EPSILON);
    }

    @Test
    public void playDuringTheFadeOutReversesItWithoutPausing() {
        set("pauseFadeTrackPlaying", true);
        rig.medialib.pause(REASON_GENERIC_PAUSE);
        rampElapsed(FADE_MS / 2);
        tick();
        float level = rig.level();

        CrossfadePatch.onPlayVideo(rig.medialib);
        assertFalse("Audio is already playing, no wait", waitingForAudio());
        tick();
        assertEquals("Goes up from where it was", level, rig.level(), EPSILON);

        finishRamp();
        assertEquals(APP_VOLUME, rig.exo.volume, EPSILON);
        assertTrue("The held pause was dropped", rig.medialib.pausesReachingApp.isEmpty());
    }

    @Test
    public void playWhileAlreadyPlayingDoesNotFade() {
        set("pauseFadeTrackPlaying", true);

        CrossfadePatch.onPlayVideo(rig.medialib);

        assertFalse(running());
        assertTrue("No dip in volume", rig.exo.volumes.isEmpty());
    }

    @Test
    public void newTrackDoesNotFadeIn() {
        pauseWithFade();

        CrossfadePatch.onBeforeLoadVideo(rig.medialib, new Object());
        CrossfadePatch.onPlayVideo(rig.medialib);

        assertFalse(running());
        assertEquals("Faded pause volume restored", APP_VOLUME, rig.exo.volume, EPSILON);
    }

    @Test
    public void trackStartingOverDoesNotFadeIn() {
        pauseWithFade();
        rig.exo.position = 0;

        CrossfadePatch.onPlayVideo(rig.medialib);

        assertFalse(running());
        assertEquals(APP_VOLUME, rig.exo.volume, EPSILON);
    }

    @Test
    public void endedTrackDoesNotFadeIn() {
        pauseWithFade();
        rig.exo.state = STATE_ENDED;

        CrossfadePatch.onPlayVideo(rig.medialib);

        assertFalse(running());
    }

    @Test
    public void crossfadeBetweenTracksIsNotTouched() {
        pauseWithFade();
        set("crossfadeInProgress", true);

        CrossfadePatch.onPlayVideo(rig.medialib);

        assertFalse(running());
    }

    @Test
    public void resumeWithTheSettingOffRestoresTheVolumeAtOnce() {
        pauseWithFade();
        setSettings(true, false);

        CrossfadePatch.onPlayVideo(rig.medialib);

        assertFalse(running());
        assertEquals("Not left silent by the faded pause", APP_VOLUME, rig.exo.volume, EPSILON);
    }

    @Test
    public void pauseBeforeTheResumedAudioIsHeardGoesThroughAtOnce() {
        pauseWithFade();
        CrossfadePatch.onPlayVideo(rig.medialib);
        assertTrue(waitingForAudio());

        rig.medialib.pause(REASON_GENERIC_PAUSE);

        assertEquals("Still silent, so no fade", 2, rig.medialib.pausesReachingApp.size());
        assertFalse(running());

        // The next resume fades in from silence again.
        CrossfadePatch.onPlayVideo(rig.medialib);
        assertTrue(waitingForAudio());
        assertEquals(0.0f, rig.exo.volume, EPSILON);
    }

    @Test
    public void stopMakesTheNextPlayAResume() {
        set("pauseFadeTrackPlaying", true);
        CrossfadePatch.onBeforeStopVideo(rig.medialib, 2);

        CrossfadePatch.onPlayVideo(rig.medialib);

        assertTrue(running());
    }

    @Test
    public void skipDoesNotMakeThePlayingTrackCountAsPaused() {
        set("pauseFadeTrackPlaying", true);
        CrossfadePatch.onBeforeStopVideo(rig.medialib, REASON_DIRECTOR_RESET);

        CrossfadePatch.onPlayVideo(rig.medialib);

        assertFalse(running());
    }

    @Test
    public void seekWhilePlayingDoesNotMakeTheTrackCountAsPaused() {
        set("pauseFadeTrackPlaying", true);
        rig.medialib.pause(REASON_SEEK);

        CrossfadePatch.onPlayVideo(rig.medialib);

        assertFalse(running());
    }

    // region Startup resume

    @Test
    public void startupResumeMidSongFadesIn() {
        set("pauseFadeFirstLoad", true);
        rig.exo.position = 98_000;

        call("startStartupResumeFade", new Class<?>[]{Object.class}, rig.medialib);
        assertEquals(0.0f, rig.exo.volume, EPSILON);

        // Cold buffering takes longer than a normal resume.
        waitElapsed(650);
        tick();
        assertTrue(waitingForAudio());
        rig.exo.position += 50;
        tick();
        assertFalse(waitingForAudio());
        finishRamp();

        assertEquals(APP_VOLUME, rig.exo.volume, EPSILON);
        assertTrue("Counts as playing", (boolean) get("pauseFadeTrackPlaying"));
    }

    @Test
    public void startupLoadFromTheStartIsNotFaded() {
        rig.exo.position = 0;

        call("startStartupResumeFade", new Class<?>[]{Object.class}, rig.medialib);
        rig.exo.position = 72;
        tick();

        assertFalse(running());
        assertEquals(APP_VOLUME, rig.exo.volume, EPSILON);
    }

    @Test
    public void startupLoadThatNeverPlaysGetsItsVolumeBack() {
        rig.exo.position = 98_000;

        call("startStartupResumeFade", new Class<?>[]{Object.class}, rig.medialib);
        waitElapsed(8_000);
        tick();

        assertFalse(running());
        assertEquals(APP_VOLUME, rig.exo.volume, EPSILON);
    }

    @Test
    public void startupResumeWaitsLongerThanANormalResume() {
        rig.exo.position = 98_000;

        call("startStartupResumeFade", new Class<?>[]{Object.class}, rig.medialib);
        waitElapsed(5_000);
        tick();

        assertTrue("Still waiting after 5 seconds of cold buffering", waitingForAudio());
    }

    @Test
    public void playDuringTheStartupResumeKeepsWaitingForAudio() {
        rig.exo.position = 98_000;
        call("startStartupResumeFade", new Class<?>[]{Object.class}, rig.medialib);

        CrossfadePatch.onPlayVideo(rig.medialib);

        assertTrue(running());
        assertTrue(waitingForAudio());
    }

    @Test
    public void onlyTheFirstLoadSinceStartupCanBeAStartupResume() {
        set("pauseFadeFirstLoad", true);
        CrossfadePatch.onBeforeLoadVideo(rig.medialib, new Object());
        assertFalse((boolean) get("pauseFadeFirstLoad"));

        // A later load, such as a repeat-one reload, does not start one.
        CrossfadePatch.onBeforeLoadVideo(rig.medialib, new Object());
        assertFalse(running());
    }

    @Test
    public void startupResumeIsSkippedWithTheSettingOff() {
        setSettings(true, false);
        rig.exo.position = 98_000;

        call("startStartupResumeFade", new Class<?>[]{Object.class}, rig.medialib);

        assertFalse(running());
        assertTrue(rig.exo.volumes.isEmpty());
    }

    // endregion
}
