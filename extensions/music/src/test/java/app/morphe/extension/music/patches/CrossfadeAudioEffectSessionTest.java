/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6866
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static app.morphe.extension.music.patches.CrossfadeTestEnv.*;

import android.content.Intent;
import android.media.audiofx.AudioEffect;

import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import app.morphe.extension.music.patches.CrossfadePatch.ExoPlayerAccess;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.TestEnvironment;
import app.morphe.extension.shared.Utils;

/**
 * Audio effect sessions during a crossfade. Equalizer apps attach to a session when the app opens
 * it and let go when it is closed, so a session must stay open while its player is heard, and must
 * not stay open after that.
 */
public class CrossfadeAudioEffectSessionTest {

    private static final int OUTGOING_SESSION = 7;

    private Rig rig;
    private List<FakeExo> created;
    /**
     * The sessions an equalizer holds.
     */
    private final Set<Integer> open = new LinkedHashSet<>();
    /**
     * The session the app announced last, which it closes when it announces the next one.
     */
    private int announced;

    @BeforeClass
    public static void bootstrapSettings() {
        bootstrap();
    }

    @Before
    public void setUp() {
        resetState();
        setSettings(true, true);
        Settings.CROSSFADE_ON_SKIP.save(true);
        Settings.CROSSFADE_ON_SEEK.save(true);
        set("CROSSFADE_ENABLED", true);
        set("activityRunning", true);
        set("dismissWindowUntilMs", 0L);

        rig = new Rig();
        rig.coordinator.withPlayerFactory();
        created = rig.coordinator.session.factory().created;
        rig.exo.audioSession = OUTGOING_SESSION;
        set("lastLoadDescriptor", new Object());
        set("lastAtadRef", new java.lang.ref.WeakReference<Object>(rig.medialib));

        TestEnvironment.broadcasts.clear();
        announced = OUTGOING_SESSION;
        open.add(OUTGOING_SESSION);
    }

    // region Helpers

    /**
     * The app announces a session: it closes the one it announced before and opens the new one.
     */
    private void announce(int session) {
        if (session == announced) return;
        appCloses(announced);
        open.add(session);
        announced = session;
    }

    private void appCloses(int session) {
        Intent intent = new Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION);
        intent.putExtra(AudioEffect.EXTRA_AUDIO_SESSION, session);
        CrossfadePatch.closeAudioEffectSession(Utils.getContext(), intent);
        readBroadcasts();
    }

    private void readBroadcasts() {
        for (Intent intent : TestEnvironment.broadcasts) {
            assertEquals(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION, intent.getAction());
            open.remove(intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, -1));
        }
        TestEnvironment.broadcasts.clear();
    }

    private Set<Integer> openSessions() {
        readBroadcasts();
        return open;
    }

    private FakeExo current() {
        return (FakeExo) rig.coordinator.exo;
    }

    /**
     * A skip stops the player twice, and the next track then loads onto the coordinator's player.
     */
    private void skip() {
        CrossfadePatch.onBeforeStopVideo(rig.medialib, REASON_DIRECTOR_RESET);
        CrossfadePatch.onBeforeStopVideo(rig.medialib, REASON_DIRECTOR_RESET);
        CrossfadePatch.onBeforeLoadVideo(rig.medialib, new Object());
        announce(current().audioSession);
        // The next skip comes later than the second stop of this one.
        set("swapStartTimeMs", 0L);
    }

    private void ready(FakeExo player) {
        player.state = STATE_READY;
        call("onPendingPlayerReady", new Class<?>[]{ExoPlayerAccess.class}, player);
    }

    private long livePlayers() {
        return created.stream().filter(player -> !player.released).count() + (rig.exo.released ? 0 : 1);
    }

    private void releaseFadedOut() {
        call("releaseAllFadingPlayers", new Class<?>[0]);
    }

    // endregion

    // region Skips

    @Test
    public void skipsBeforeTheTrackIsReadyLoadOntoTheSamePlayer() {
        for (int i = 0; i < 8; i++) {
            skip();
            assertEquals("Outgoing and pending", Set.of(OUTGOING_SESSION, current().audioSession), openSessions());
        }
        assertEquals(1, created.size());
        assertEquals(0.0f, current().volume, EPSILON);
    }

    @Test
    public void chainOfSkipsNeverHoldsMoreSessionsThanLivePlayers() {
        for (int i = 0; i < 8; i++) {
            skip();
            // Every other track gets ready before the next skip.
            if (i % 2 == 0) {
                ready(current());
                set("currentFadeInVolume", 0.5f);
            }
            assertEquals("After skip " + i, livePlayers(), openSessions().size());
            // The quick fade of the earlier tracks ends.
            if (i % 4 == 3) releaseFadedOut();
        }
        releaseFadedOut();
        assertEquals(livePlayers(), openSessions().size());
    }

    @Test
    public void skipsWhileTheFadeInHasOnlyBegunLoadOntoTheSamePlayer() {
        for (int i = 0; i < 8; i++) {
            skip();
            ready(current());
            set("currentFadeInVolume", 0.3f);
            assertTrue("After skip " + i, openSessions().size() <= 2);
        }
        assertEquals(1, created.size());

        skip();
        assertEquals("Silent until the next track is ready", 0.0f, current().volume, EPSILON);
        assertSame(current(), get("pendingInPlayer"));
        assertEquals(null, get("crossfadeInPlayer"));
    }

    @Test
    public void skipOfATrackAlreadyLoudGetsItsOwnPlayer() {
        skip();
        FakeExo fadingIn = current();
        ready(fadingIn);
        set("currentFadeInVolume", 0.6f);

        skip();

        assertEquals(2, created.size());
        assertSame("Still heard until the next track is ready", fadingIn, get("crossfadeInPlayer"));
    }

    @Test
    public void pauseAfterReusingTheTrackFadingInKeepsTheOnlyPlayer() {
        skip();
        ready(current());
        skip();
        current().state = STATE_BUFFERING;

        rig.medialib.pause(REASON_GENERIC_PAUSE);

        assertFalse("The app has no other player", current().released);
        assertEquals(Set.of(current().audioSession), openSessions());
    }

    @Test
    public void chainedSkipStartsTheReadyTimeoutOver() {
        skip();
        set("readyDeadlineMs", 0L);
        set("pollIdleStreakStartMs", 1L);

        CrossfadePatch.onBeforeStopVideo(rig.medialib, REASON_DIRECTOR_RESET);

        assertTrue((long) get("readyDeadlineMs") > System.currentTimeMillis());
        assertEquals(0L, get("pollIdleStreakStartMs"));
        assertFalse("The load of the next track is still to come", (boolean) get("pendingLoadIssued"));
    }

    @Test
    public void skipDuringASeekLoadsOntoTheShadowAsANormalTrack() {
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 150_000);
        FakeExo shadow = current();
        set("swapStartTimeMs", 0L);

        skip();

        assertSame(shadow, current());
        assertEquals(null, get("seekShadowPlayer"));
        assertEquals(1, created.size());
    }

    // endregion

    // region Outgoing track

    @Test
    public void outgoingSessionStaysOpenUntilItsPlayerIsReleased() {
        skip();
        assertTrue("While the next track loads", openSessions().contains(OUTGOING_SESSION));

        ready(current());
        assertTrue("While it fades out", openSessions().contains(OUTGOING_SESSION));

        // The fade in can end first.
        call("clearCrossfadeState", new Class<?>[0]);
        assertTrue("While it still fades out", openSessions().contains(OUTGOING_SESSION));

        releaseFadedOut();
        assertTrue(rig.exo.released);
        assertEquals(Set.of(current().audioSession), openSessions());
    }

    @Test
    public void closeOfAReleasedPlayerNamesTheAppAndItsSession() {
        call("releasePlayer", new Class<?>[]{ExoPlayerAccess.class}, rig.exo);

        assertEquals(1, TestEnvironment.broadcasts.size());
        Intent close = TestEnvironment.broadcasts.get(0);
        assertEquals(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION, close.getAction());
        assertEquals(OUTGOING_SESSION, close.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, 0));
        assertEquals(Utils.getContext().getPackageName(), close.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME));
    }

    // endregion

    // region Return to an older player

    @Test
    public void abortBackToTheOutgoingKeepsItsSessionOpen() {
        skip();
        FakeExo pending = current();

        rig.medialib.pause(REASON_GENERIC_PAUSE);

        assertSame(rig.exo, rig.coordinator.exo);
        assertTrue(pending.released);
        assertEquals(Set.of(OUTGOING_SESSION), openSessions());
    }

    @Test
    public void abortBackToTheTrackFadingInKeepsItsSessionOpen() {
        skip();
        FakeExo fadingIn = current();
        ready(fadingIn);
        set("currentFadeInVolume", 0.8f);
        skip();

        rig.medialib.pause(REASON_GENERIC_PAUSE);

        assertSame(fadingIn, rig.coordinator.exo);
        assertEquals(Set.of(fadingIn.audioSession), openSessions());
    }

    @Test
    public void returnedSeekShadowLeavesThePlayingSessionOpen() {
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 150_000);
        announce(current().audioSession);

        call("returnFromSeekShadow", new Class<?>[]{String.class}, "test");

        assertSame(rig.exo, rig.coordinator.exo);
        assertEquals(Set.of(OUTGOING_SESSION), openSessions());
    }

    @Test
    public void returnedSecondSeekShadowLeavesTheFirstOneOpen() {
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 150_000);
        FakeExo first = current();
        announce(first.audioSession);
        ready(first);
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 200_000);
        announce(current().audioSession);

        call("returnFromSeekShadow", new Class<?>[]{String.class}, "test");
        releaseFadedOut();
        call("clearCrossfadeState", new Class<?>[0]);

        assertSame(first, rig.coordinator.exo);
        assertEquals(Set.of(first.audioSession), openSessions());
    }

    // endregion

    // region Cleanup

    @Test
    public void failedLoadInAChainReleasesTheTrackFadingIn() {
        skip();
        FakeExo fadingIn = current();
        ready(fadingIn);
        set("currentFadeInVolume", 0.8f);
        skip();

        call("recoverFailedLoad", new Class<?>[0]);

        assertTrue("The app no longer controls it", fadingIn.released);
        assertFalse(current().released);
        assertEquals(Set.of(current().audioSession), openSessions());
    }

    @Test
    public void destroyedActivityInAChainLeavesNoSessionOpen() {
        skip();
        ready(current());
        skip();

        CrossfadePatch.onActivityDestroy();

        assertEquals(0, livePlayers());
        assertEquals(Set.of(), openSessions());
    }

    // endregion

    // region Sessions the crossfade does not own

    @Test
    public void closeOfAnotherSessionGoesOutAtOnce() {
        open.add(50);
        skip();

        appCloses(50);

        assertFalse(openSessions().contains(50));
    }

    @Test
    public void closeGoesOutAtOnceWithoutACrossfade() {
        appCloses(OUTGOING_SESSION);

        assertEquals(Set.of(), openSessions());
    }

    @Test
    public void playerWithoutASessionClosesNothing() {
        rig.exo.audioSession = 0;
        call("releasePlayer", new Class<?>[]{ExoPlayerAccess.class}, rig.exo);
        assertTrue(TestEnvironment.broadcasts.isEmpty());
    }

    @Test
    public void seekShadowLoadedBeforeItHasASessionDoesNotCloseSessionZero() {
        CrossfadePatch.onBeforeSeekTo(rig.medialib, 150_000);
        // Some equalizers take a close of session 0 for every session of the app.
        announce(0);
        announce(current().audioSession);
        ready(current());
        releaseFadedOut();
        call("clearCrossfadeState", new Class<?>[0]);

        assertEquals(Set.of(0, current().audioSession), openSessions());
    }

    // endregion
}
