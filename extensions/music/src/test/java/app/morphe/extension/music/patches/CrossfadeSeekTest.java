/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static app.morphe.extension.music.patches.CrossfadeTestEnv.*;

import android.view.MotionEvent;
import android.view.View;

import com.google.android.apps.youtube.music.watchpage.MusicPlaybackControlsTimeBar;

import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.Collection;
import java.util.List;

import app.morphe.extension.music.patches.CrossfadePatch.ExoPlayerAccess;
import app.morphe.extension.music.settings.Settings;

/**
 * Seek crossfade: a touch on the time bar arms a silent shadow player with the same song, the
 * seek that follows moves it, and the two crossfade once the shadow plays at the new position.
 * The outgoing keeps playing until then, so the seek never cuts or stalls the audio.
 */
public class CrossfadeSeekTest {

    private static final Object LOAD_REQUEST = new Object();
    private static final long SEEK_FADE_MS = 500;
    private static final long TRACK_FADE_MS = 7_000;

    private Rig rig;
    private FakePlayerFactory factory;

    @BeforeClass
    public static void bootstrapSettings() {
        bootstrap();
    }

    @Before
    public void setUp() {
        resetState();
        setSettings(true, true);
        Settings.CROSSFADE_ON_SEEK.save(true);
        Settings.CROSSFADE_SEEK_DURATION.save(CrossfadePatch.SeekCrossfadeDuration.MILLISECONDS_500);
        Settings.CROSSFADE_DURATION.save(CrossfadePatch.CrossFadeDuration.MILLISECONDS_7000);
        Settings.CROSSFADE_ON_SKIP.save(true);
        Settings.CROSSFADE_ON_AUTO_ADVANCE.save(true);
        set("CROSSFADE_ENABLED", true);

        rig = new Rig();
        rig.coordinator.withPlayerFactory();
        factory = rig.coordinator.session.factory;
        rig.exo.position = 90_000;
        // The song was loaded long ago, and playback runs.
        set("lastLoadDescriptor", LOAD_REQUEST);
        set("lastAtadRef", new java.lang.ref.WeakReference<Object>(rig.medialib));
    }

    // region Helpers

    private static MotionEvent touchDown() {
        // The Android stubs report ACTION_DOWN (0) for any event.
        try {
            Field unsafeField = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
            unsafeField.setAccessible(true);
            Object unsafe = unsafeField.get(null);
            return (MotionEvent) unsafe.getClass()
                    .getMethod("allocateInstance", Class.class).invoke(unsafe, MotionEvent.class);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private void touchTimeBar() {
        CrossfadePatch.onTimeBarTouch(new MusicPlaybackControlsTimeBar(), touchDown());
    }

    private FakeExo shadow() {
        return (FakeExo) get("seekShadowPlayer");
    }

    private boolean hold(ExoPlayerAccess player) {
        return (boolean) call("holdSeekShadow", new Class<?>[]{ExoPlayerAccess.class}, player);
    }

    private void releaseWithoutSeek() {
        ((Runnable) get("SEEK_RELEASE_CHECK")).run();
    }

    private boolean crossfadeInProgress() {
        return (boolean) get("crossfadeInProgress");
    }

    // endregion

    // region Arming

    @Test
    public void touchArmsASilentShadowWhileTheSongKeepsPlaying() {
        touchTimeBar();

        FakeExo shadow = shadow();
        assertSame("One shadow from YouTube Music's factory", factory.created.get(0), shadow);
        assertTrue(crossfadeInProgress());
        assertTrue((boolean) get("seekAwaitingRelease"));

        // The shadow is the app's player now, loaded with the same request, and silent.
        assertSame(shadow, rig.coordinator.exo);
        assertEquals(List.of(LOAD_REQUEST), rig.medialib.loads);
        assertEquals(0.0f, shadow.volume, EPSILON);

        // The song keeps playing on the outgoing at full volume.
        assertTrue(rig.exo.playWhenReady);
        assertEquals(APP_VOLUME, rig.exo.volume, EPSILON);
        assertFalse(rig.exo.released);
    }

    @Test
    public void shadowStaysSilentWhenTheLoadAppliesTheAppVolume() {
        // The app sets its volume on its player, which is the shadow once swapped in.
        rig.medialib.afterLoad = () -> ((FakeExo) rig.coordinator.exo).patch_setVolume(APP_VOLUME);

        touchTimeBar();

        assertEquals("No bump on top of the outgoing", 0.0f, shadow().volume, EPSILON);
    }

    @Test
    public void shadowStartsAtThePlayingPosition() {
        touchTimeBar();

        // The load request may resume elsewhere, so the shadow is seeked to where the song is.
        assertEquals(List.of(90_000L), shadow().seeks);
        assertEquals(90_000L, (long) get("seekTargetMs"));
    }

    @Test
    public void secondTouchWhileArmedDoesNotMakeAnotherShadow() {
        touchTimeBar();
        touchTimeBar();

        assertEquals(1, factory.created.size());
        assertEquals(1, rig.medialib.loads.size());
    }

    @Test
    public void touchOnAnotherViewDoesNotArm() {
        CrossfadePatch.onTimeBarTouch(new View(null), touchDown());

        assertNull(get("seekShadowPlayer"));
        assertTrue(factory.created.isEmpty());
    }

    @Test
    public void nothingArmsWhenASeekCrossfadeCannotRun() {
        String[] cases = {
                "crossfade off", "seek crossfade off", "crossfade paused", "not playing",
                "crossfade running", "pause fade running", "no load request", "just loaded",
                "SABR", "player not ready"};
        for (String blocked : cases) {
            setUp();
            switch (blocked) {
                case "crossfade off" -> set("CROSSFADE_ENABLED", false);
                case "seek crossfade off" -> Settings.CROSSFADE_ON_SEEK.save(false);
                case "crossfade paused" -> set("isCrossfadePaused", true);
                case "not playing" -> set("playerIsPlaying", false);
                case "crossfade running" -> set("crossfadeInProgress", true);
                case "pause fade running" -> set("pauseFadeRunning", true);
                case "no load request" -> set("lastLoadDescriptor", null);
                case "just loaded" -> set("pauseFadeLastLoadMs", 0L);
                case "SABR" -> set("sabrStreamCheck", (java.util.function.BooleanSupplier) () -> true);
                case "player not ready" -> rig.exo.state = STATE_BUFFERING;
                default -> throw new AssertionError(blocked);
            }

            touchTimeBar();
            CrossfadePatch.onBeforeSeekTo(rig.medialib, 150_000);

            assertTrue(blocked + ": no shadow", factory.created.isEmpty());
            assertSame(blocked + ": the playing player stays", rig.exo, rig.coordinator.exo);
            assertEquals(blocked + ": no extra load", 0, rig.medialib.loads.size());
        }
    }

    @Test
    public void failedPlayerCreationLeavesPlaybackAlone() {
        rig.coordinator.session = null;

        touchTimeBar();

        assertNull(get("seekShadowPlayer"));
        assertFalse(crossfadeInProgress());
        assertSame(rig.exo, rig.coordinator.exo);
    }

    // endregion

    // region Seeking

    @Test
    public void seekAfterTheTouchCommitsTheShadowToTheTarget() {
        touchTimeBar();

        CrossfadePatch.onBeforeSeekTo(rig.medialib, 150_000);

        assertFalse((boolean) get("seekAwaitingRelease"));
        assertEquals(150_000L, (long) get("seekTargetMs"));
        assertEquals(SEEK_FADE_MS, (long) get("seekCrossfadeDurationMs"));
        assertEquals("Still one shadow", 1, factory.created.size());
    }

    @Test
    public void seekWithoutATouchArmsAndCommitsAtOnce() {
        // A lock screen or Bluetooth seek has no touch first.
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 30_000);

        assertEquals(1, factory.created.size());
        assertFalse((boolean) get("seekAwaitingRelease"));
        assertEquals(30_000L, (long) get("seekTargetMs"));
    }

    @Test
    public void shortJumpGetsAQuickFade() {
        touchTimeBar();

        CrossfadePatch.onBeforeSeekTo(rig.medialib, 91_000);

        assertEquals(150L, (long) get("seekCrossfadeDurationMs"));
    }

    @Test
    public void seekCrossfadeDurationFollowsTheSetting() {
        Settings.CROSSFADE_SEEK_DURATION.save(CrossfadePatch.SeekCrossfadeDuration.MILLISECONDS_1000);
        touchTimeBar();

        CrossfadePatch.onBeforeSeekTo(rig.medialib, 150_000);

        assertEquals(1_000L, (long) get("seekCrossfadeDurationMs"));
    }

    @Test
    public void anotherSeekWhileTheShadowLoadsRetargetsIt() {
        touchTimeBar();
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 150_000);

        CrossfadePatch.onBeforeSeekTo(rig.medialib, 200_000);

        assertEquals(1, factory.created.size());
        assertEquals(200_000L, (long) get("seekTargetMs"));
    }

    @Test
    public void shadowLoadDoesNotCountAsANewTrack() {
        touchTimeBar();

        // Otherwise the next seek within 1.5 s would be taken for the app's restore seek.
        assertEquals(-1_000_000L, (long) get("pauseFadeLastLoadMs"));
    }

    @Test
    public void backToBackSeeksBothCrossfade() {
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 150_000);
        FakeExo first = shadow();
        first.state = STATE_READY;
        first.position = 150_000;
        call("onPendingPlayerReady", new Class<?>[]{ExoPlayerAccess.class}, first);
        // The first crossfade ends.
        call("clearCrossfadeState", new Class<?>[]{});

        // A second seek right after, from the lock screen.
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 40_000);

        assertEquals("A second shadow", 2, factory.created.size());
        assertEquals(40_000L, (long) get("seekTargetMs"));
    }

    @Test
    public void appLoadRightBeforeASeekStillBlocksIt() {
        // The app's own load, such as a new track, then its restore seek.
        CrossfadePatch.onBeforeLoadVideo(rig.medialib, LOAD_REQUEST);

        CrossfadePatch.onBeforeSeekTo(rig.medialib, 40_000);

        assertTrue(factory.created.isEmpty());
    }

    @Test
    public void seekDuringATrackCrossfadeIsLeftToTheApp() {
        set("crossfadeInProgress", true);

        CrossfadePatch.onBeforeSeekTo(rig.medialib, 150_000);

        assertTrue(factory.created.isEmpty());
        assertNull(get("seekShadowPlayer"));
    }

    // endregion

    // region Holding the shadow until it plays at the target

    @Test
    public void armedShadowIsHeldUntilTheRelease() {
        touchTimeBar();
        FakeExo shadow = shadow();
        shadow.state = STATE_READY;

        assertTrue("Held while the finger is down", hold(shadow));
    }

    @Test
    public void shadowAtTheTargetIsPromoted() {
        touchTimeBar();
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 150_000);
        FakeExo shadow = shadow();
        shadow.state = STATE_READY;
        shadow.position = 150_200;

        assertFalse(hold(shadow));
    }

    @Test
    public void shadowThatJumpedBackToTheResumePositionIsSeekedAgainOnce() {
        touchTimeBar();
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 150_000);
        FakeExo shadow = shadow();
        shadow.state = STATE_READY;
        // The app applied the load request's resume position after the seek.
        shadow.position = 28_000;
        int seeksBefore = shadow.seeks.size();

        assertTrue(hold(shadow));
        assertEquals(150_000L, (long) shadow.seeks.get(shadow.seeks.size() - 1));

        // Put back once more: still held, but not seeked in a loop.
        shadow.position = 28_000;
        assertTrue(hold(shadow));
        assertEquals("Seeked once to the target", seeksBefore + 1, shadow.seeks.size());

        // Once there, it crossfades in.
        shadow.position = 150_000;
        assertFalse(hold(shadow));
    }

    @Test
    public void shadowThatNeverReachesTheTargetCrossfadesAnywayAfterTheTimeout() {
        touchTimeBar();
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 150_000);
        FakeExo shadow = shadow();
        shadow.position = 28_000;
        set("seekCommittedAtMs", System.currentTimeMillis() - 6_000);

        assertFalse("Never stuck on the outgoing", hold(shadow));
    }

    @Test
    public void touchTheTimeBarRejectedIsEndedOnceItGoesQuiet() {
        // A touch just past the end of the track: the time bar rejects it and gets no lift.
        touchTimeBar();
        FakeExo shadow = shadow();
        set("lastTimeBarTouchMs", System.currentTimeMillis() - 500);

        hold(shadow);

        assertFalse("Not left armed, holding off crossfades", (boolean) get("seekAwaitingRelease"));
        assertFalse(crossfadeInProgress());
        assertSame("The song plays on where it is", rig.exo, rig.coordinator.exo);
        assertTrue(rig.exo.seeks.isEmpty());
    }

    @Test
    public void newTouchOnAnArmedShadowIsStillWatchedForRejection() {
        touchTimeBar();
        FakeExo shadow = shadow();
        // The first touch lifted, then a second one came that the time bar rejected.
        set("seekTouchEnded", true);
        touchTimeBar();
        set("lastTimeBarTouchMs", System.currentTimeMillis() - 500);

        hold(shadow);

        assertFalse("Not left waiting 30 seconds", (boolean) get("seekAwaitingRelease"));
        assertFalse(crossfadeInProgress());
    }

    @Test
    public void fingerHeldOnTheTimeBarStaysArmed() {
        touchTimeBar();
        FakeExo shadow = shadow();
        // Moves keep arriving while the finger is down.
        set("lastTimeBarTouchMs", System.currentTimeMillis() - 100);

        assertTrue(hold(shadow));
        assertTrue((boolean) get("seekAwaitingRelease"));
    }

    @Test
    public void liftedTouchWaitsForItsSeekRatherThanGoingQuiet() {
        touchTimeBar();
        FakeExo shadow = shadow();
        set("seekTouchEnded", true);
        set("lastTimeBarTouchMs", System.currentTimeMillis() - 450);

        // The release check after the lift decides, so the seek it brings is not missed.
        assertTrue(hold(shadow));
        assertTrue((boolean) get("seekAwaitingRelease"));
    }

    @Test
    public void touchHeldTooLongIsTreatedAsEnded() {
        touchTimeBar();
        FakeExo shadow = shadow();
        set("seekArmedAtMs", System.currentTimeMillis() - 31_000);

        hold(shadow);

        assertFalse((boolean) get("seekAwaitingRelease"));
    }

    // endregion

    // region Release without a seek

    @Test
    public void releaseWithoutASeekKeepsThePlayingPlayer() {
        touchTimeBar();
        FakeExo shadow = shadow();
        rig.exo.position = 92_000;

        releaseWithoutSeek();

        // No crossfade of the same audio a moment apart: the song just plays on.
        assertSame(rig.exo, rig.coordinator.exo);
        assertTrue("Not moved", rig.exo.seeks.isEmpty());
        assertEquals(APP_VOLUME, rig.exo.volume, EPSILON);
        assertTrue(rig.exo.playWhenReady);
        assertFalse(rig.exo.released);
        assertTrue(shadow.released);
        assertFalse(crossfadeInProgress());
        assertNull(get("seekShadowPlayer"));
    }

    @Test
    public void releaseCheckAfterTheSeekDoesNothing() {
        touchTimeBar();
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 150_000);

        releaseWithoutSeek();

        assertEquals(150_000L, (long) get("seekTargetMs"));
    }

    // endregion

    // region Failure

    @Test
    public void failedShadowReturnsToTheOutgoingAndStillSeeks() {
        touchTimeBar();
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 150_000);
        FakeExo shadow = shadow();

        call("recoverFailedLoad", new Class<?>[]{});

        assertSame("The outgoing is the app's player again", rig.exo, rig.coordinator.exo);
        assertEquals("The person's seek still happens", 150_000L,
                (long) rig.exo.seeks.get(rig.exo.seeks.size() - 1));
        assertEquals(APP_VOLUME, rig.exo.volume, EPSILON);
        assertTrue(rig.exo.playWhenReady);
        assertTrue("The broken shadow is released", shadow.released);
        assertFalse(crossfadeInProgress());
        assertNull(get("seekShadowPlayer"));
    }

    @Test
    public void failedArmedShadowReturnsWithoutSeeking() {
        touchTimeBar();

        call("recoverFailedLoad", new Class<?>[]{});

        assertSame(rig.exo, rig.coordinator.exo);
        assertTrue("No seek, the finger never let go on a position", rig.exo.seeks.isEmpty());
        assertFalse(crossfadeInProgress());
    }

    // endregion

    // region Crossfade

    @Test
    public void promotedShadowCrossfadesWithTheSeekDuration() {
        touchTimeBar();
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 150_000);
        FakeExo shadow = shadow();
        shadow.state = STATE_READY;
        shadow.position = 150_000;

        call("onPendingPlayerReady", new Class<?>[]{ExoPlayerAccess.class}, shadow);

        Collection<?> fading = (Collection<?>) get("fadingOutPlayers");
        assertEquals(1, fading.size());
        Object fadingOut = fading.iterator().next();
        assertSame("The outgoing fades out", rig.exo, field(fadingOut, "player"));
        assertEquals("Over the seek duration, not the track crossfade",
                SEEK_FADE_MS, (long) field(fadingOut, "fadeDurationMs"));
        assertSame(shadow, get("crossfadeInPlayer"));
        assertNull("Later seeks start afresh", get("seekShadowPlayer"));
    }

    @Test
    public void seekCrossfadeDurationsAreShortAndOrdered() {
        int previous = 0;
        for (CrossfadePatch.SeekCrossfadeDuration duration : CrossfadePatch.SeekCrossfadeDuration.values()) {
            assertTrue(duration.milliseconds > previous);
            assertTrue(duration + " keeps seeking responsive", duration.milliseconds <= 1_000);
            previous = duration.milliseconds;
        }
    }

    // region Pause during a seek

    @Test
    public void pauseWhileTheShadowIsArmedReturnsToThePlayingPosition() {
        touchTimeBar();
        FakeExo shadow = shadow();
        // The song played on while the finger was down.
        rig.exo.position = 95_000;

        rig.medialib.pause(REASON_GENERIC_PAUSE);

        assertSame("Paused where it was heard, not where the touch began", rig.exo, rig.coordinator.exo);
        assertTrue(rig.exo.seeks.isEmpty());
        assertTrue(shadow.released);
        assertFalse(crossfadeInProgress());
    }

    @Test
    public void pauseAfterTheSeekKeepsTheSeek() {
        touchTimeBar();
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 150_000);

        rig.medialib.pause(REASON_GENERIC_PAUSE);

        assertSame(rig.exo, rig.coordinator.exo);
        assertEquals(150_000L, (long) rig.exo.seeks.get(rig.exo.seeks.size() - 1));
        assertFalse(crossfadeInProgress());
    }

    // endregion

    // region Loading

    @Test
    public void shadowLoadCountsAsIssuedForTheIdleRecovery() {
        touchTimeBar();

        // A slow load sits idle, and must not be taken for a dismissed queue.
        assertTrue((boolean) get("pendingLoadIssued"));
    }

    // endregion

    // region Seek during a seek crossfade

    private FakeExo promoteFirstSeek() {
        touchTimeBar();
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 150_000);
        FakeExo first = shadow();
        first.state = STATE_READY;
        first.position = 150_000;
        call("onPendingPlayerReady", new Class<?>[]{ExoPlayerAccess.class}, first);
        set("currentFadeInVolume", 0.5f);
        return first;
    }

    @Test
    public void seekDuringASeekCrossfadeCrossfadesAgain() {
        FakeExo first = promoteFirstSeek();

        CrossfadePatch.onBeforeSeekTo(rig.medialib, 200_000);

        assertEquals("A second shadow", 2, factory.created.size());
        FakeExo second = shadow();
        assertSame(second, get("pendingInPlayer"));
        assertSame(second, rig.coordinator.exo);
        assertEquals(200_000L, (long) get("seekTargetMs"));
        assertFalse("The player fading in keeps playing until the new shadow takes over", first.released);

        call("onPendingPlayerReady", new Class<?>[]{ExoPlayerAccess.class}, second);

        assertSame(second, get("crossfadeInPlayer"));
        boolean firstFadesOut = false;
        for (Object fading : (Collection<?>) get("fadingOutPlayers")) {
            if (field(fading, "player") == first) firstFadesOut = true;
        }
        assertTrue("The first shadow fades out from where its fade in was", firstFadesOut);
    }

    @Test
    public void touchWithoutASeekDuringASeekCrossfadeReturnsToThePlayerFadingIn() {
        FakeExo first = promoteFirstSeek();

        touchTimeBar();
        FakeExo second = shadow();
        releaseWithoutSeek();

        assertSame(first, rig.coordinator.exo);
        assertTrue(second.released);
        assertFalse(first.released);
        assertTrue("Its fade in goes on", crossfadeInProgress());
        assertSame(first, get("crossfadeInPlayer"));
        assertNull(get("pendingInPlayer"));
    }

    @Test
    public void seekDuringATrackCrossfadeFadeInIsLeftToTheApp() {
        set("crossfadeInProgress", true);
        set("crossfadeInPlayer", rig.exo);
        set("activeCoordinator", rig.coordinator);

        CrossfadePatch.onBeforeSeekTo(rig.medialib, 150_000);

        assertTrue(factory.created.isEmpty());
    }

    // endregion

    // region Skip while the shadow is pending

    /**
     * What the app does on a skip: two stops for the track change, then one that empties the player.
     */
    private void skipStops() {
        CrossfadePatch.onBeforeStopVideo(rig.medialib, REASON_DIRECTOR_RESET);
        CrossfadePatch.onBeforeStopVideo(rig.medialib, REASON_DIRECTOR_RESET);
        CrossfadePatch.onBeforeStopVideo(rig.medialib, 1);
    }

    private void newTrackLoadsAndPlays(FakeExo player) {
        rig.medialib.patch_loadVideoWith(new Object());
        player.state = STATE_READY;
        player.position = 0;
        pollPending(player);
    }

    private void assertTrackCrossfadeOnto(FakeExo shadow) {
        assertEquals("No other player", 1, factory.created.size());
        assertSame(shadow, rig.coordinator.exo);
        assertSame("The new track fades in", shadow, get("crossfadeInPlayer"));
        Collection<?> fading = (Collection<?>) get("fadingOutPlayers");
        assertEquals(1, fading.size());
        Object fadingOut = fading.iterator().next();
        assertSame("The old song fades out", rig.exo, field(fadingOut, "player"));
        assertEquals("Over the track crossfade, not the seek duration",
                TRACK_FADE_MS, (long) field(fadingOut, "fadeDurationMs"));
        assertTrue("From where it was", rig.exo.seeks.isEmpty());
    }

    @Test
    public void trackPickedOnAWatchGetsTheTrackCrossfade() {
        // The watch sends a seek to 0 along with the skip, and the app can run the seek first.
        for (boolean activityRunning : new boolean[]{true, false}) {
            setUp();
            set("activityRunning", activityRunning);
            CrossfadePatch.onBeforeSeekTo(rig.medialib, 0);
            FakeExo shadow = shadow();

            skipStops();
            newTrackLoadsAndPlays(shadow);

            assertTrackCrossfadeOnto(shadow);
        }
    }

    @Test
    public void seekToTheStartWaitsForASkipThatComesWithIt() {
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 0);
        FakeExo shadow = shadow();
        shadow.state = STATE_READY;
        shadow.position = 0;
        assertTrue("A skip can still follow", hold(shadow));

        set("seekCommittedAtMs", System.currentTimeMillis() - 250);
        assertFalse(hold(shadow));
    }

    @Test
    public void seekToTheStartOfALoopWaitsForASkipToo() {
        Settings.AB_LOOP.save(true);
        CrossfadeBehaviorTest.setLoopRange(30_000, 200_000);
        try {
            CrossfadePatch.onBeforeSeekTo(rig.medialib, 0);
            FakeExo shadow = shadow();
            shadow.state = STATE_READY;
            shadow.position = 30_000;
            assertTrue(hold(shadow));
        } finally {
            CrossfadeBehaviorTest.setLoopRange(-1, -1);
            Settings.AB_LOOP.save(false);
        }
    }

    @Test
    public void skipOntoALongArmedShadowGetsTheFullTimeToLoad() {
        touchTimeBar();
        FakeExo shadow = shadow();
        set("readyDeadlineMs", System.currentTimeMillis() - 20_000);

        skipStops();
        shadow.state = STATE_BUFFERING;
        pollPending(shadow);

        assertSame("Not given up", shadow, get("pendingInPlayer"));
        newTrackLoadsAndPlays(shadow);
        assertTrackCrossfadeOnto(shadow);
    }

    @Test
    public void skipLongAfterTheSeekStillReusesTheShadow() {
        set("activityRunning", true);
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 0);
        FakeExo shadow = shadow();
        // A slow load, past the window in which a second stop belongs to the first.
        set("swapStartTimeMs", System.currentTimeMillis() - 2_000);

        skipStops();
        newTrackLoadsAndPlays(shadow);

        assertTrackCrossfadeOnto(shadow);
    }

    @Test
    public void skipWhileTheShadowIsArmedGetsTheTrackCrossfade() {
        touchTimeBar();
        FakeExo shadow = shadow();

        // The finger is still on the time bar, the skip comes from elsewhere.
        skipStops();
        newTrackLoadsAndPlays(shadow);

        assertTrackCrossfadeOnto(shadow);

        // The lift then seeks the new track natively.
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 150_000);
        assertEquals(1, factory.created.size());
        assertNull(get("seekShadowPlayer"));
    }

    @Test
    public void shadowStillOnTheOldSongIsNotCrossfadedInAfterASkip() {
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 150_000);
        FakeExo shadow = shadow();
        shadow.state = STATE_READY;
        shadow.position = 150_000;

        CrossfadePatch.onBeforeStopVideo(rig.medialib, REASON_DIRECTOR_RESET);
        pollPending(shadow);

        assertSame("Waits for the new track", shadow, get("pendingInPlayer"));
        assertTrue(((Collection<?>) get("fadingOutPlayers")).isEmpty());
    }

    @Test
    public void seekIsNotAppliedToTheNewTrack() {
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 150_000);
        FakeExo shadow = shadow();
        int seeksBefore = shadow.seeks.size();

        skipStops();
        newTrackLoadsAndPlays(shadow);

        assertEquals(seeksBefore, shadow.seeks.size());
        assertTrackCrossfadeOnto(shadow);
    }

    @Test
    public void seekAfterTheSkipIsLeftToTheApp() {
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 0);
        FakeExo shadow = shadow();

        CrossfadePatch.onBeforeStopVideo(rig.medialib, REASON_DIRECTOR_RESET);
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 0);

        assertNull(get("seekShadowPlayer"));
        newTrackLoadsAndPlays(shadow);
        assertTrackCrossfadeOnto(shadow);
    }

    @Test
    public void skipWithCrossfadeOnSkipOffDoesNotCrossfade() {
        for (boolean activityRunning : new boolean[]{true, false}) {
            // The second stop must not take a seek near the end for the end of the song.
            for (long target : new long[]{0, 298_000}) {
                setUp();
                set("activityRunning", activityRunning);
                Settings.CROSSFADE_ON_SKIP.save(false);
                CrossfadePatch.onBeforeSeekTo(rig.medialib, target);
                FakeExo shadow = shadow();

                skipStops();

                assertSame("The app changes the track on its own player", rig.exo, rig.coordinator.exo);
                assertTrue(shadow.released);
                assertFalse(crossfadeInProgress());
                assertEquals(1, factory.created.size());
            }
        }
    }

    @Test
    public void skipDuringASecondSeekWithCrossfadeOnSkipOffDoesNotCrossfade() {
        FakeExo first = promoteFirstSeek();
        set("activityRunning", true);
        Settings.CROSSFADE_ON_SKIP.save(false);
        // The first seek is longer ago than the window for a second stop.
        set("swapStartTimeMs", System.currentTimeMillis() - 300);
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 0);

        skipStops();

        assertEquals("No player for the second stop", 2, factory.created.size());
        assertSame(first, rig.coordinator.exo);
        assertNull(get("pendingInPlayer"));
    }

    @Test
    public void trackChangeAtTheEndFollowsTheAutoAdvanceSetting() {
        rig.exo.position = rig.exo.duration - 2_000;
        touchTimeBar();
        skipStops();
        assertTrue("Its end must not advance the queue again", rig.exo.detached);
        assertTrue(crossfadeInProgress());

        for (boolean seeked : new boolean[]{false, true}) {
            setUp();
            Settings.CROSSFADE_ON_AUTO_ADVANCE.save(false);
            rig.exo.position = rig.exo.duration - 2_000;
            touchTimeBar();
            if (seeked) CrossfadePatch.onBeforeSeekTo(rig.medialib, 0);
            skipStops();
            assertSame(rig.exo, rig.coordinator.exo);
            assertFalse(crossfadeInProgress());
        }
    }

    @Test
    public void skipDuringASecondSeekGetsTheTrackCrossfade() {
        FakeExo first = promoteFirstSeek();
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 0);
        FakeExo second = shadow();

        skipStops();
        newTrackLoadsAndPlays(second);

        assertEquals(2, factory.created.size());
        assertSame(second, get("crossfadeInPlayer"));
        assertFalse("No longer a seek crossfade", (boolean) get("seekFadeInRunning"));
        assertFalse("Fades out first", first.released);
    }

    // endregion

    private static Object field(Object owner, String name) {
        try {
            Field field = owner.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(owner);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    // endregion
}
