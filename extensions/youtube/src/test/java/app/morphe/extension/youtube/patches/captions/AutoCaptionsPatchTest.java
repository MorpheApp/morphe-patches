/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static app.morphe.extension.youtube.patches.captions.CaptionVisibility.AutoCaptionsStyle.BOTH_DISABLED;
import static app.morphe.extension.youtube.patches.captions.CaptionVisibility.AutoCaptionsStyle.BOTH_ENABLED;
import static app.morphe.extension.youtube.patches.captions.CaptionVisibility.AutoCaptionsStyle.DEFAULT;
import static app.morphe.extension.youtube.patches.captions.CaptionVisibility.AutoCaptionsStyle.INHERIT;
import static app.morphe.extension.youtube.patches.captions.CaptionVisibility.AutoCaptionsStyle.WITHOUT_VOLUME_ONLY;
import static app.morphe.extension.youtube.patches.captions.CaptionVisibility.AutoCaptionsStyle.WITH_VOLUME_ONLY;
import static app.morphe.extension.youtube.patches.captions.CaptionVisibility.ManualVisibility.OFF;
import static app.morphe.extension.youtube.patches.captions.CaptionVisibility.ManualVisibility.ON;
import static app.morphe.extension.youtube.patches.captions.CaptionVisibility.ManualVisibility.UNSET;

import org.junit.Test;

public class AutoCaptionsPatchTest {
    @org.junit.BeforeClass
    public static void captionsActive() {
        CaptionsActive.overrideForTest(true, true);
    }

    @Test
    public void readyClosesOnlyItsOwnStartupWindowAndCannotRearmIt() {
        class Player implements AutoCaptionsPatch.CaptionStartup {
            long deadline;

            public long patch_getCaptionStartupDeadline() { return deadline; }
            public void patch_setCaptionStartupDeadline(long value) { deadline = value; }
        }
        Player first = new Player();
        Player second = new Player();
        assertTrue(AutoCaptionsPatch.inStartup(first, 1_000));
        AutoCaptionsPatch.videoInformationLoaded(first);
        assertTrue(first.deadline > 0);
        assertTrue(AutoCaptionsPatch.inStartup(first, first.deadline - 1));
        assertFalse(AutoCaptionsPatch.inStartup(first, first.deadline));
        assertTrue(AutoCaptionsPatch.inStartup(second, first.deadline));
        AutoCaptionsPatch.videoInformationLoaded(second);
        assertFalse(AutoCaptionsPatch.inStartup(first, first.deadline + 1));
        first.deadline = 42;
        AutoCaptionsPatch.videoInformationLoaded(first);
        AutoCaptionsPatch.videoInformationLoaded(new Object());
        assertFalse(AutoCaptionsPatch.inStartup(first, 42));
    }

    @Test
    public void nativeClearEventLeavesTheTrackEmpty() {
        assertNull(PreferredCaptionLanguagePatch.restoreCaptionTrackForEvent(null, null, () -> 0));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void replayedManualEventDoesNotConsultOrWriteVisibilityPreferences() throws Exception {
        var field = PreferredCaptionLanguagePatch.class.getDeclaredField("replayingSelection");
        field.setAccessible(true);
        var replay = (ThreadLocal<Boolean>) field.get(null);
        var track = new PreferredCaptionLanguagePatch.CaptionTrackInterface() {
            @Override public String patch_getLanguageCode() { return "en"; }
            @Override public String patch_getVssId() { return ".en"; }
        };
        try {
            replay.set(true);
            assertSame(track, PreferredCaptionLanguagePatch.restoreCaptionTrackForEvent(null, track, () -> 1));
            assertNull(PreferredCaptionLanguagePatch.restoreCaptionTrackForEvent(null, null, () -> 1));
        } finally {
            replay.remove();
        }
    }

    @Test
    public void shortsCanFollowRegularVideosOrChooseAnyModeIndependently() {
        for (var regular : CaptionVisibility.AutoCaptionsStyle.values()) {
            if (regular == INHERIT) continue;
            assertSame(regular, INHERIT.resolve(regular));
            for (var shorts : CaptionVisibility.AutoCaptionsStyle.values()) {
                if (shorts != INHERIT) assertSame(shorts, shorts.resolve(regular));
            }
        }
        assertFalse(BOTH_DISABLED.resolve(BOTH_ENABLED).allowsForcedCaptions());
        assertTrue(BOTH_ENABLED.resolve(BOTH_DISABLED).allowsForcedCaptions());
        assertTrue(UNSET.useMuteAutoCaptions(WITHOUT_VOLUME_ONLY.resolve(BOTH_DISABLED), false));
        assertFalse(UNSET.useMuteAutoCaptions(WITH_VOLUME_ONLY.resolve(WITHOUT_VOLUME_ONLY), true));
    }

    private enum SelectType { DEFAULT, PREFERRED_TRACK }

    @Test
    public void captionButtonUsesLanguageOrderUntilTheViewerChoosesATrack() {
        assertTrue(PreferredCaptionLanguagePatch.usePreferredLanguageOnToggle(
                SelectType.DEFAULT, ON, false));
        assertFalse(PreferredCaptionLanguagePatch.usePreferredLanguageOnToggle(
                SelectType.DEFAULT, ON, true));
        assertFalse(PreferredCaptionLanguagePatch.usePreferredLanguageOnToggle(
                SelectType.PREFERRED_TRACK, ON, false));
    }

    @Test
    public void unconfirmedOrDisabledButtonsLeaveTheNativeTrackAlone() {
        assertFalse(PreferredCaptionLanguagePatch.usePreferredLanguageOnToggle(
                SelectType.DEFAULT, UNSET, false));
        assertFalse(PreferredCaptionLanguagePatch.usePreferredLanguageOnToggle(
                SelectType.DEFAULT, OFF, false));
        assertFalse(PreferredCaptionLanguagePatch.usePreferredLanguageOnToggle(
                null, ON, false));
    }

    @Test
    public void onlyThisPlaybackOverridesTheNativeDefaultTrackGate() {
        assertTrue(ON.enableDefaultSelection(BOTH_DISABLED, false));
        assertFalse(UNSET.enableDefaultSelection(BOTH_DISABLED, false));
        assertFalse(OFF.enableDefaultSelection(BOTH_ENABLED, true));
        assertTrue(UNSET.enableDefaultSelection(BOTH_ENABLED, false));
        assertTrue(UNSET.enableDefaultSelection(DEFAULT, true));
        assertFalse(UNSET.enableDefaultSelection(DEFAULT, false));
    }

    @Test
    public void currentPlaybackOverridesEveryAutomaticModeAndMuteTransition() {
        for (var mode : CaptionVisibility.AutoCaptionsStyle.values()) {
            assertFalse(ON.disableCaptions(mode, true, true));
            assertFalse(ON.disableCaptions(mode, true, false));
            assertTrue(OFF.disableCaptions(mode, false, true));
            assertTrue(OFF.disableCaptions(mode, false, false));
            assertFalse(ON.useMuteAutoCaptions(mode, true));
            assertFalse(OFF.useMuteAutoCaptions(mode, true));
        }
    }

    @Test
    public void nativeCcButtonWinsOverPriorChoiceEvenDuringStartup() {
        for (var mode : CaptionVisibility.AutoCaptionsStyle.values()) {
            assertTrue(ON.disableCaptionsForReason(mode, true, true, 1));
            assertFalse(OFF.disableCaptionsForReason(mode, false, true, 1));
            assertFalse(ON.disableCaptionsForReason(mode, true, true, 2));
            assertTrue(OFF.disableCaptionsForReason(mode, false, true, 2));
        }
    }

    @Test
    public void unsetUsesTheAutomaticModeAndPreservesNativeManualDecisions() {
        assertFalse(UNSET.disableCaptions(BOTH_ENABLED, true, true));
        assertTrue(UNSET.disableCaptions(BOTH_ENABLED, true, false));
        assertTrue(UNSET.disableCaptions(BOTH_DISABLED, false, true));
        assertFalse(UNSET.disableCaptions(BOTH_DISABLED, false, false));
        assertFalse(UNSET.disableCaptions(WITH_VOLUME_ONLY, true, true));
        assertTrue(UNSET.disableCaptions(WITHOUT_VOLUME_ONLY, false, true));
        assertTrue(UNSET.disableCaptions(DEFAULT, true, true));
        assertFalse(UNSET.disableCaptions(DEFAULT, false, true));
        assertTrue(UNSET.useMuteAutoCaptions(WITHOUT_VOLUME_ONLY, false));
        assertFalse(UNSET.useMuteAutoCaptions(WITH_VOLUME_ONLY, true));
        assertTrue(UNSET.useMuteAutoCaptions(DEFAULT, true));
        assertFalse(UNSET.useMuteAutoCaptions(DEFAULT, false));
        assertFalse(BOTH_DISABLED.allowsForcedCaptions());
        assertTrue(DEFAULT.allowsForcedCaptions());
    }
}
