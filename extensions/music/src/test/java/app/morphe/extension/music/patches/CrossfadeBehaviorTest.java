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

import java.lang.reflect.Field;
import java.util.List;
import java.util.Set;

import app.morphe.extension.music.patches.CrossfadePatch.FadeCurve;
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
        Settings.AB_LOOP.save(false);
        setLoopRange(-1, -1);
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

    @Test
    public void everyCurveStartsAtFullAndEndsSilentForTheOutgoingTrack() {
        for (FadeCurve curve : FadeCurve.values()) {
            assertEquals(curve + " out(0)", 1.0f, curve.out(0), EPSILON);
            assertEquals(curve + " out(1)", 0.0f, curve.out(1), EPSILON);
            assertEquals(curve + " in(0)", 0.0f, curve.in(0), EPSILON);
            assertEquals(curve + " in(1)", 1.0f, curve.in(1), EPSILON);
        }
    }

    @Test
    public void everyCurveMovesOneWay() {
        for (FadeCurve curve : FadeCurve.values()) {
            float previousOut = 1.0f;
            float previousIn = 0.0f;
            for (int i = 1; i <= 100; i++) {
                float t = i / 100f;
                assertTrue(curve + " out rose at " + t, curve.out(t) <= previousOut + EPSILON);
                assertTrue(curve + " in fell at " + t, curve.in(t) >= previousIn - EPSILON);
                previousOut = curve.out(t);
                previousIn = curve.in(t);
            }
        }
    }

    @Test
    public void equalPowerKeepsTheTotalPowerConstant() {
        // No dip or bump in loudness halfway through the crossfade.
        for (int i = 0; i <= 100; i++) {
            float t = i / 100f;
            float out = FadeCurve.EQUAL_POWER.out(t);
            float in = FadeCurve.EQUAL_POWER.in(t);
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

    private static void setLoopRange(long start, long end) {
        try {
            Field startField = LoopVideoPatch.class.getDeclaredField("rangeStartMs");
            Field endField = LoopVideoPatch.class.getDeclaredField("rangeEndMs");
            startField.setAccessible(true);
            endField.setAccessible(true);
            startField.set(null, start);
            endField.set(null, end);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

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
    public void issuedLoadIsNeverGivenUpEarly() {
        set("pendingLoadIssued", true);
        assertFalse(idleLoadFailed(1_000));
        assertFalse(idleLoadFailed(9_000));
    }

    // endregion
}
