/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerType;

public class CaptionsInPipPatchTest {

    private static final String CAPTIONS = "player_overlay_caption";

    @Test
    public void hidesCaptionsInPipOnlyWhenSettingIsOff() {
        assertTrue(CaptionsInPipPatch.shouldHideInPip(CAPTIONS, true, false));
    }

    @Test
    public void keepsCaptionsInPipWhenSettingIsOn() {
        assertFalse(CaptionsInPipPatch.shouldHideInPip(CAPTIONS, true, true));
    }

    @Test
    public void keepsClassicCaptionsOutsidePip() {
        assertFalse(CaptionsInPipPatch.shouldHideInPip(CAPTIONS, false, false));
        assertFalse(CaptionsInPipPatch.shouldHideInPip(CAPTIONS, false, true));
    }

    @Test
    public void keepsOtherOverlaysUntouched() {
        assertFalse(CaptionsInPipPatch.shouldHideInPip("player_overlay_other", true, false));
        assertFalse(CaptionsInPipPatch.shouldHideInPip(null, true, false));
    }

    @Test
    public void minimalMiniplayersCannotFitCaptions() {
        for (MiniplayerType type : MiniplayerType.values()) {
            final boolean minimal = type == MiniplayerType.DISABLED || type.name().startsWith("MINIMAL");
            assertEquals(type.name(), !minimal, CaptionsInPipPatch.supportsCaptions(type));
        }
    }
}
