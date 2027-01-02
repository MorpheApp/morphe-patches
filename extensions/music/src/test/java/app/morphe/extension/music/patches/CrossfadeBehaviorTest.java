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

import android.view.View;

import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.List;
import java.util.Set;

import app.morphe.extension.music.crossfade.plan.TransitionSettings;
import app.morphe.extension.music.crossfade.plan.TransitionSettings.FadeCurve;
import app.morphe.extension.music.patches.casting.CastingPatch;
import app.morphe.extension.music.settings.Settings;

/**
 * Crossfade behavior outside the pause fade: repeat-one restarts, skips that must not
 * crossfade, how it gives way to other patches, the casting disclaimer, the fade curves, and
 * which pauses count as asked for.
 */
public class CrossfadeBehaviorTest {

    @BeforeClass
    public static void bootstrapSettings() {
        bootstrap();
    }

    @Before
    public void setUp() {
        resetState();
        setSettings(true, true);
        Settings.CASTING.save(false);
    }

    // region Repeat-one

    @Test
    public void repeatReloadAlwaysSeeksToTheStart() {
        FakeExo exo = new FakeExo();
        // The cached load request can resume mid-song, such as after a cold start.
        exo.position = 28_000;

        call("seekRepeatToStart", new Class<?>[]{CrossfadePatch.ExoPlayerAccess.class, boolean.class},
                exo, false);

        assertEquals(List.of(0L), exo.seeks);
    }

    @Test
    public void repeatSeeksAgainWhenReadyOnlyIfThePositionWasPutBack() {
        FakeExo exo = new FakeExo();
        exo.position = 300;
        call("seekRepeatToStart", new Class<?>[]{CrossfadePatch.ExoPlayerAccess.class, boolean.class},
                exo, true);
        assertTrue("Already at the start", exo.seeks.isEmpty());

        exo.position = 28_001;
        call("seekRepeatToStart", new Class<?>[]{CrossfadePatch.ExoPlayerAccess.class, boolean.class},
                exo, true);
        assertEquals(List.of(0L), exo.seeks);
    }

    // endregion

    // region Skip without crossfade

    @Test
    public void skipWithoutCrossfadeIsRequestedForAFewSeconds() {
        CrossfadePatch.skipNextWithoutCrossfade();
        assertTrue(skipRequested());

        // The clock is 0, so a deadline in the past is an expired request.
        set("skipWithoutCrossfadeUntilMs", -1L);
        assertFalse("Expires if no skip comes", skipRequested());
    }

    @Test
    public void skipWithoutCrossfadeIsNotRequestedByDefault() {
        assertFalse(skipRequested());
    }

    private static boolean skipRequested() {
        return (boolean) call("isSkipWithoutCrossfadeRequested", new Class<?>[0]);
    }

    // endregion

    // region Other patches

    @Test
    public void abLoopTakesOverTheEndOfTheSongOnlyWhileALoopIsSet() {
        Settings.AB_LOOP.save(true);
        assertFalse("No loop set", LoopVideoPatch.isLoopActive());

        setLoopRange(10_000, 290_000);
        assertTrue(LoopVideoPatch.isLoopActive());

        Settings.AB_LOOP.save(false);
        assertFalse("Patch setting off", LoopVideoPatch.isLoopActive());
    }

    @Test
    public void castingCountsAsCastingOnlyWhenOnAndConnected() {
        assertFalse(CastingPatch.isStreamingToSpeaker());
        Settings.CASTING.save(true);
        assertFalse("Not connected to a speaker", CastingPatch.isStreamingToSpeaker());
        assertFalse("So crossfade is not treated as casting",
                (boolean) call("isAudioRoutedToCast", new Class<?>[0]));
    }

    // endregion

    // region Casting disclaimer

    @Test
    public void castButtonIsNeverBlockedWhileCrossfadeIsOff() {
        assertFalse((boolean) get("CROSSFADE_ENABLED"));

        assertFalse(CrossfadePatch.onCastButtonClick(new CountingButton()));
    }

    @Test
    public void heldBackClickGoesThroughTheHookWhenRepeated() {
        CountingButton button = new CountingButton();

        CrossfadePatch.continueToCastDialog(button, false);

        assertEquals(1, button.clicks);
        assertTrue("The repeated click skips the disclaimer", button.bypassDuringClick);
        assertFalse("Casting opens its speaker sheet for a plain click", button.castingOpeningDuringClick);
        assertFalse("Bypass cleared afterwards", (boolean) get("castDisclaimerBypass"));
    }

    @Test
    public void clickFromTheSpeakerSheetGoesBackThroughItsCastDialogPath() {
        CountingButton button = new CountingButton();

        CrossfadePatch.continueToCastDialog(button, true);

        assertEquals(1, button.clicks);
        assertTrue(button.bypassDuringClick);
        // Otherwise the Casting patch shows its speaker sheet again, and the Cast dialog never opens.
        assertTrue("Casting lets the click open the Cast dialog", button.castingOpeningDuringClick);
        assertFalse(CastingPatch.isOpeningCastDialog());
    }

    @Test
    public void bypassedClickIsNeverHeldBack() {
        set("castDisclaimerBypass", true);

        assertFalse(CrossfadePatch.onCastButtonClick(new CountingButton()));
    }

    /**
     * Records the hook state at the moment of the click.
     */
    private static final class CountingButton extends View {
        int clicks;
        boolean bypassDuringClick;
        boolean castingOpeningDuringClick;

        CountingButton() {
            super(null);
        }

        @Override
        public boolean performClick() {
            clicks++;
            bypassDuringClick = (boolean) get("castDisclaimerBypass");
            castingOpeningDuringClick = CastingPatch.isOpeningCastDialog();
            return true;
        }
    }

    // endregion

    // region Fade curves

    private static float out(FadeCurve curve, float t) {
        return (float) fade(curve).fadeOutLevel(t);
    }

    private static float in(FadeCurve curve, float t) {
        return (float) fade(curve).fadeInLevel(t);
    }

    private static TransitionSettings fade(FadeCurve curve) {
        TransitionSettings fade = new TransitionSettings();
        fade.curve = curve;
        return fade;
    }

    @Test
    public void theCurvesThisEngineAlwaysHadAreUnchanged() {
        for (int i = 0; i <= 100; i++) {
            float t = i / 100f;
            float sine = (float) Math.sin(t * Math.PI / 2.0), smooth = 3.0f * t * t - 2.0f * t * t * t;
            assertEquals((float) Math.cos(t * Math.PI / 2.0), out(FadeCurve.EQUAL_POWER, t), EPSILON);
            assertEquals(1.0f - t * t * t, out(FadeCurve.EASE_OUT_CUBIC, t), EPSILON);
            assertEquals((1.0f - t) * (1.0f - t), out(FadeCurve.EASE_OUT_QUAD, t), EPSILON);
            assertEquals(1.0f - smooth, out(FadeCurve.SMOOTHSTEP, t), EPSILON);
            assertEquals(sine, in(FadeCurve.EQUAL_POWER, t), EPSILON);
            assertEquals(sine, in(FadeCurve.EASE_OUT_CUBIC, t), EPSILON);
            assertEquals(sine, in(FadeCurve.EASE_OUT_QUAD, t), EPSILON);
            assertEquals(smooth, in(FadeCurve.SMOOTHSTEP, t), EPSILON);
        }
    }

    @Test
    public void everyCurveStartsAtFullAndEndsSilentForTheOutgoingTrack() {
        for (FadeCurve curve : FadeCurve.values()) {
            assertEquals(curve + " out(0)", 1.0f, out(curve, 0), EPSILON);
            assertEquals(curve + " out(1)", 0.0f, out(curve, 1), EPSILON);
            assertEquals(curve + " in(0)", 0.0f, in(curve, 0), EPSILON);
            assertEquals(curve + " in(1)", 1.0f, in(curve, 1), EPSILON);
        }
    }

    @Test
    public void everyCurveMovesOneWay() {
        for (FadeCurve curve : FadeCurve.values()) {
            float previousOut = 1.0f;
            float previousIn = 0.0f;
            for (int i = 1; i <= 100; i++) {
                float t = i / 100f;
                assertTrue(curve + " out rose at " + t, out(curve, t) <= previousOut + EPSILON);
                assertTrue(curve + " in fell at " + t, in(curve, t) >= previousIn - EPSILON);
                previousOut = out(curve, t);
                previousIn = in(curve, t);
            }
        }
    }

    @Test
    public void equalPowerKeepsTheTotalPowerConstant() {
        // No dip or bump in loudness halfway through the crossfade.
        for (int i = 0; i <= 100; i++) {
            float t = i / 100f;
            float out = out(FadeCurve.EQUAL_POWER, t);
            float in = in(FadeCurve.EQUAL_POWER, t);
            assertEquals("At " + t, 1.0f, out * out + in * in, 0.001f);
        }
    }

    // endregion

    // region Pause reasons

    @Test
    public void onlyPausesAPersonAskedForFade() {
        Set<Integer> fading = Set.of(
                REASON_USER_INTENT,
                REASON_AUDIO_FOCUS,
                REASON_GENERIC_PAUSE,
                REASON_STILL_WATCHING_PROMPT,
                REASON_SLEEP_TIMER_END);
        for (int reason = 0; reason <= 50; reason++) {
            boolean fades = (boolean) call("isFadeablePauseReason", new Class<?>[]{int.class}, reason);
            assertEquals("Reason " + reason, fading.contains(reason), fades);
        }
    }

    @Test
    public void pauseFadeDurationsAreShortAndOrdered() {
        int previous = 0;
        for (CrossfadePatch.PauseFadeDuration duration : CrossfadePatch.PauseFadeDuration.values()) {
            assertTrue(duration + " is longer than the one before", duration.milliseconds > previous);
            // The play button shows the old state until the fade ends.
            assertTrue(duration + " keeps the button responsive", duration.milliseconds <= 1_500);
            previous = duration.milliseconds;
        }
        assertEquals(FADE_MS, CrossfadePatch.PauseFadeDuration.MILLISECONDS_400.milliseconds);
    }

    // endregion

    // region Natural end or skip

    private static boolean isAtTrackEnd(long position, long duration) {
        return (boolean) call("isAtTrackEnd", new Class<?>[]{long.class, long.class}, position, duration);
    }

    @Test
    public void stopPastTheEndIsTheTrackEnding() {
        // Seen on a natural end: position 5 ms past the duration.
        assertTrue(isAtTrackEnd(292_005, 292_000));
        assertTrue(isAtTrackEnd(292_000, 292_000));
    }

    @Test
    public void stopInTheLastSecondsIsTheTrackEnding() {
        assertTrue(isAtTrackEnd(288_000, 292_000));
    }

    @Test
    public void stopMidSongIsASkip() {
        assertFalse(isAtTrackEnd(100_000, 292_000));
        assertFalse(isAtTrackEnd(287_000, 292_000));
    }

    @Test
    public void unknownDurationIsASkip() {
        assertFalse(isAtTrackEnd(5_000, 0));
        assertFalse(isAtTrackEnd(5_000, -1));
    }

    // endregion

    // region Repeat-one failure

    @Test
    public void repeatSeekOnAReleasedPlayerDoesNotThrow() {
        FakeExo exo = new FakeExo() {
            @Override
            public void patch_seekTo(long positionMs) {
                throw new IllegalStateException("player released");
            }
        };
        exo.position = 28_000;

        call("seekRepeatToStart", new Class<?>[]{CrossfadePatch.ExoPlayerAccess.class, boolean.class},
                exo, false);
    }

    // endregion

    // region Next track load

    private static boolean idleLoadFailed(long nowMs) {
        return (boolean) call("idleLoadFailed", new Class<?>[]{int.class, long.class}, 1 /* IDLE */, nowMs);
    }

    @Test
    public void dismissedQueueIsGivenUpAfterTwoSeconds() {
        assertFalse(idleLoadFailed(1_000));
        assertFalse(idleLoadFailed(2_900));
        assertTrue(idleLoadFailed(3_000));
    }

    @Test
    public void slowStreamFetchIsNotTakenForADismissedQueue() {
        // The next song's streams took 3.2 s to fetch, and its load only follows the fetch.
        set("streamFetchCheck", (java.util.function.BooleanSupplier) () -> true);
        assertFalse(idleLoadFailed(1_000));
        assertFalse(idleLoadFailed(3_000));
        assertFalse(idleLoadFailed(4_200));

        // Once the fetch is done, a load that still does not come counts from then.
        set("streamFetchCheck", (java.util.function.BooleanSupplier) () -> false);
        assertFalse(idleLoadFailed(4_300));
        assertFalse(idleLoadFailed(6_200));
        assertTrue(idleLoadFailed(6_300));
    }

    @Test
    public void requestedSongIsNotTakenForADismissedQueue() {
        // On a slow network the load came 5.3 s after the request.
        CrossfadePatch.onPlayerRequest("video");
        assertFalse(idleLoadFailed(1_000));
        assertFalse(idleLoadFailed(6_300));

        // The next skip waits for a request of its own.
        call("awaitNextLoad", new Class<?>[]{});
        assertFalse(idleLoadFailed(7_000));
        assertTrue(idleLoadFailed(9_000));
    }

    @Test
    public void issuedLoadIsNeverGivenUpEarly() {
        set("pendingLoadIssued", true);
        assertFalse(idleLoadFailed(1_000));
        assertFalse(idleLoadFailed(9_000));
    }

    // endregion
}
