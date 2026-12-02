package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.AutoCaptionsPatch.AutoCaptionsStyle.*;
import static app.morphe.extension.youtube.patches.captions.AutoCaptionsPatch.ManualVisibility.*;
import static org.junit.Assert.*;

import org.junit.Test;

public class AutoCaptionsPatchTest {
    @Test
    public void nativeClearEventLeavesTheTrackEmpty() {
        int previousReason = AutoCaptionsPatch.selectionReason();
        try {
            AutoCaptionsPatch.setCaptionSelectionReason(0);
            assertNull(PreferredCaptionLanguagePatch.restoreRememberedTrack(null, null));
        } finally {
            AutoCaptionsPatch.setCaptionSelectionReason(previousReason);
        }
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
        int previous = AutoCaptionsPatch.selectionReason();
        try {
            replay.set(true);
            AutoCaptionsPatch.setCaptionSelectionReason(1);
            assertSame(track, PreferredCaptionLanguagePatch.restoreRememberedTrack(null, track));
            assertNull(PreferredCaptionLanguagePatch.restoreRememberedTrack(null, null));
        } finally {
            replay.remove();
            AutoCaptionsPatch.setCaptionSelectionReason(previous);
        }
    }

    @Test
    public void onlyUnconditionalShortsModesSeedTheRememberedChoice() {
        assertSame(ON, migrateShorts(BOTH_ENABLED));
        assertSame(OFF, migrateShorts(BOTH_DISABLED));
        assertSame(UNSET, migrateShorts(WITH_VOLUME_ONLY));
        assertSame(UNSET, migrateShorts(WITHOUT_VOLUME_ONLY));
        assertSame(UNSET, migrateShorts(DEFAULT));
        assertSame(UNSET, migrateShorts(INHERIT));
    }

    @Test
    public void rememberedChoicesOverrideEveryAutomaticModeAndMuteTransition() {
        for (var mode : AutoCaptionsPatch.AutoCaptionsStyle.values()) {
            assertFalse(ON.disableCaptions(mode, true, true));
            assertFalse(ON.disableCaptions(mode, true, false));
            assertTrue(OFF.disableCaptions(mode, false, true));
            assertTrue(OFF.disableCaptions(mode, false, false));
            assertFalse(ON.useMuteAutoCaptions(mode, true));
            assertFalse(OFF.useMuteAutoCaptions(mode, true));
        }
    }

    @Test
    public void nativeCcButtonWinsOverPreviouslyRememberedChoiceEvenDuringStartup() {
        for (var mode : AutoCaptionsPatch.AutoCaptionsStyle.values()) {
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
