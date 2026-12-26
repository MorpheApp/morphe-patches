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

import java.io.Closeable;
import java.lang.reflect.Field;
import java.util.Collection;
import java.util.List;
import java.util.Map;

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
        set("CROSSFADE_ENABLED", true);

        rig = new Rig();
        rig.coordinator.withPlayerFactory();
        factory = rig.coordinator.session.factory();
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
            return (MotionEvent) unsafeField.getType()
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
                "player not ready"};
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

    // region SABR playbacks

    /**
     * The playback of a SABR stream. Like the app's, its close runs the hook first.
     */
    private static final class FakePlayback implements Closeable {
        int closed;

        @Override
        public void close() {
            if (!CrossfadePatch.onBeforeClosePlayback(this)) closed++;
        }
    }

    /**
     * Loads end the playback the outgoing plays from.
     */
    private FakePlayback closeOnLoad() {
        FakePlayback playback = new FakePlayback();
        rig.medialib.afterLoad = () -> {
            rig.medialib.afterLoad = null;
            playback.close();
        };
        return playback;
    }

    private static boolean nothingHeld() {
        return ((Map<?, ?>) get("heldPlaybacks")).isEmpty();
    }

    @Test
    public void playbackClosesAtOnceWithoutACrossfade() {
        FakePlayback playback = new FakePlayback();

        playback.close();

        assertEquals(1, playback.closed);
        assertTrue(nothingHeld());
    }

    @Test
    public void playbackOfTheOutgoingStaysOpenUntilItsPlayerIsReleased() {
        FakePlayback playback = closeOnLoad();
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 150_000);
        FakeExo shadow = shadow();
        shadow.state = STATE_READY;
        shadow.position = 150_000;
        call("onPendingPlayerReady", new Class<?>[]{ExoPlayerAccess.class}, shadow);
        assertEquals("Still fading out", 0, playback.closed);

        call("releasePlayer", new Class<?>[]{ExoPlayerAccess.class}, rig.exo);

        assertEquals(1, playback.closed);
        assertTrue(nothingHeld());
    }

    @Test
    public void playbackIsHeldForThePlayerFadingInOnAChainedSkip() {
        FakeExo fadingIn = new FakeExo();
        set("crossfadeInPlayer", fadingIn);
        set("pendingInPlayer", new FakeExo());
        FakePlayback playback = new FakePlayback();

        playback.close();
        call("releasePlayer", new Class<?>[]{ExoPlayerAccess.class}, rig.exo);
        assertEquals("Another player", 0, playback.closed);

        call("releasePlayer", new Class<?>[]{ExoPlayerAccess.class}, fadingIn);
        assertEquals(1, playback.closed);
    }

    @Test
    public void releaseWithoutASeekMovesToTheShadowWhenThePlaybackWasClosed() {
        FakePlayback playback = closeOnLoad();
        touchTimeBar();
        rig.exo.position = 92_000;

        releaseWithoutSeek();

        assertSame("The outgoing would run dry", shadow(), rig.coordinator.exo);
        assertFalse(rig.exo.released);
        assertEquals("Still fading out", 0, playback.closed);
        assertEquals(92_000L, (long) get("seekTargetMs"));
        assertFalse((boolean) get("seekAwaitingRelease"));
    }

    @Test
    public void shadowIsKeptWhenTheOutgoingCannotPlayOn() {
        for (String end : new String[]{"pause", "failed load", "skip without a crossfade"}) {
            setUp();
            Settings.CROSSFADE_ON_SKIP.save(false);
            FakePlayback playback = closeOnLoad();
            CrossfadePatch.onBeforeSeekTo(rig.medialib, 150_000);
            FakeExo shadow = shadow();

            switch (end) {
                case "pause" -> rig.medialib.pause(REASON_GENERIC_PAUSE);
                case "failed load" -> call("recoverFailedLoad", new Class<?>[]{});
                default -> skip();
            }

            assertSame(end, shadow, rig.coordinator.exo);
            assertFalse(end, shadow.released);
            assertTrue(end, rig.exo.released);
            assertEquals(end, APP_VOLUME, shadow.volume, EPSILON);
            assertEquals(end, 1, playback.closed);
            assertTrue(end, nothingHeld());
            assertFalse(end, crossfadeInProgress());
        }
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
    private void skip() {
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
            // With a slow load, past the window in which a second stop belongs to the first.
            for (long msSinceSeek : new long[]{60, 2_000}) {
                setUp();
                set("activityRunning", activityRunning);
                CrossfadePatch.onBeforeSeekTo(rig.medialib, 0);
                FakeExo shadow = shadow();
                set("swapStartTimeMs", System.currentTimeMillis() - msSinceSeek);

                skip();
                newTrackLoadsAndPlays(shadow);

                assertTrackCrossfadeOnto(shadow);
            }
        }
    }

    @Test
    public void seekToTheStartWaitsForASkipThatComesWithIt() {
        // With an A-B loop, the seek goes to the start of the loop.
        for (long start : new long[]{0, 30_000}) {
            setUp();
            if (start > 0) {
                Settings.AB_LOOP.save(true);
                setLoopRange(start, 200_000);
            }
            CrossfadePatch.onBeforeSeekTo(rig.medialib, 0);
            FakeExo shadow = shadow();
            shadow.state = STATE_READY;
            shadow.position = start;
            assertTrue("A skip can still follow", hold(shadow));

            set("seekCommittedAtMs", System.currentTimeMillis() - 250);
            assertFalse(hold(shadow));
        }
    }

    @Test
    public void skipWithTheFingerOnTheTimeBarGetsTheTrackCrossfade() {
        touchTimeBar();
        FakeExo shadow = shadow();
        // Held for longer than a load may take.
        set("readyDeadlineMs", System.currentTimeMillis() - 20_000);

        skip();
        shadow.state = STATE_BUFFERING;
        pollPending(shadow);
        assertSame("The new track gets the full time to load", shadow, get("pendingInPlayer"));

        // The lift then seeks the new track natively.
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 150_000);
        assertNull(get("seekShadowPlayer"));

        newTrackLoadsAndPlays(shadow);
        assertTrackCrossfadeOnto(shadow);
    }

    @Test
    public void shadowStillOnTheOldSongIsNotCrossfadedInAfterASkip() {
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 150_000);
        FakeExo shadow = shadow();
        shadow.state = STATE_READY;
        shadow.position = 150_000;
        int seeksBefore = shadow.seeks.size();

        CrossfadePatch.onBeforeStopVideo(rig.medialib, REASON_DIRECTOR_RESET);
        pollPending(shadow);

        assertSame("Waits for the new track", shadow, get("pendingInPlayer"));
        assertTrue(((Collection<?>) get("fadingOutPlayers")).isEmpty());

        newTrackLoadsAndPlays(shadow);
        assertTrackCrossfadeOnto(shadow);
        assertEquals("The seek is not applied to the new track", seeksBefore, shadow.seeks.size());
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

                skip();

                assertSame("The app changes the track on its own player", rig.exo, rig.coordinator.exo);
                assertTrue(shadow.released);
                assertFalse(crossfadeInProgress());
                assertEquals(1, factory.created.size());
            }
        }
    }

    @Test
    public void trackChangeAtTheEndFollowsTheAutoAdvanceSetting() {
        for (boolean enabled : new boolean[]{true, false}) {
            setUp();
            Settings.CROSSFADE_ON_AUTO_ADVANCE.save(enabled);
            Settings.CROSSFADE_ON_SKIP.save(!enabled);
            rig.exo.position = rig.exo.duration - 2_000;
            touchTimeBar();

            skip();

            assertEquals(enabled, crossfadeInProgress());
            assertSame(enabled ? factory.created.get(0) : rig.exo, rig.coordinator.exo);
        }
    }

    @Test
    public void autoAdvanceDuringASeekAdvancesTheQueueOnce() {
        // The time bar is touched after the monitor asked for the next song, before its skip arrives.
        rig.exo.position = rig.exo.duration - TRACK_FADE_MS;
        set("queueAdvancedByMonitor", true);
        set("monitorTriggeredSkip", true);
        touchTimeBar();
        FakeExo shadow = shadow();

        skip();
        newTrackLoadsAndPlays(shadow);

        // The old song reaches its end during the crossfade.
        assertTrue("Its end is not reported to the queue", rig.exo.detached);
        assertTrue(CrossfadePatch.onBeforePlayNext(rig.coordinator));
        assertTrue(CrossfadePatch.onBeforeStopVideo(rig.medialib, REASON_DIRECTOR_RESET));
        assertTrackCrossfadeOnto(shadow);
    }

    @Test
    public void skipDuringASecondSeekFollowsTheSkipSetting() {
        for (boolean enabled : new boolean[]{true, false}) {
            setUp();
            set("activityRunning", true);
            Settings.CROSSFADE_ON_SKIP.save(enabled);
            FakeExo first = promoteFirstSeek();
            // The first seek is longer ago than the window for a second stop.
            set("swapStartTimeMs", System.currentTimeMillis() - 300);
            CrossfadePatch.onBeforeSeekTo(rig.medialib, 0);
            FakeExo second = shadow();

            skip();

            assertEquals("No player for the second stop", 2, factory.created.size());
            assertFalse(first.released);
            if (enabled) {
                newTrackLoadsAndPlays(second);
                assertSame(second, get("crossfadeInPlayer"));
                assertFalse("No longer a seek crossfade", (boolean) get("seekFadeInRunning"));
            } else {
                assertSame(first, rig.coordinator.exo);
                assertNull(get("pendingInPlayer"));
            }
        }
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
