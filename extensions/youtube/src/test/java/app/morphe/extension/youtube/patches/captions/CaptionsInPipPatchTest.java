/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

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
    public void forcesMiniplayerCaptionsWhenSettingIsOn() {
        assertTrue(CaptionsInPipPatch.shouldAllowMiniplayerCaptions(false, true, false, true));
    }

    @Test
    public void neverForcesMiniplayerCaptionsWhenSettingIsOff() {
        assertFalse(CaptionsInPipPatch.shouldAllowMiniplayerCaptions(false, true, false, false));
        assertFalse(CaptionsInPipPatch.shouldAllowMiniplayerCaptions(false, true, true, false));
    }

    @Test
    public void doesNotForceMiniplayerCaptionsInPipOrOutsideMiniplayer() {
        assertFalse(CaptionsInPipPatch.shouldAllowMiniplayerCaptions(false, true, true, true));
        assertFalse(CaptionsInPipPatch.shouldAllowMiniplayerCaptions(false, false, false, true));
    }

    @Test
    public void passesNativeAllowedThrough() {
        assertTrue(CaptionsInPipPatch.shouldAllowMiniplayerCaptions(true, false, false, true));
        assertTrue(CaptionsInPipPatch.shouldAllowMiniplayerCaptions(true, false, false, false));
        assertTrue(CaptionsInPipPatch.shouldAllowMiniplayerCaptions(true, true, true, false));
    }
}
