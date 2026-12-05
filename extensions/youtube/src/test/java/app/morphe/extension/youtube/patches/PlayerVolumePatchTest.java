/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class PlayerVolumePatchTest {

    @Before
    @After
    public void resetVolumeState() {
        PlayerVolumePatch.resetUserVolume();
        PlayerVolumePatch.clearDuckMultiplier();
    }

    @Test
    public void userVolumeScalesAudioMultiplier() {
        PlayerVolumePatch.setUserVolume(0.4f);

        assertEquals(0.4f, PlayerVolumePatch.getUserVolume(), 1e-6f);
        assertFalse(PlayerVolumePatch.isMuted());
        assertEquals(0.4f, PlayerVolumePatch.getAudioMultiplier(1.0f), 1e-6f);
        assertEquals(0.2f, PlayerVolumePatch.getAudioMultiplier(0.5f), 1e-6f);
    }

    @Test
    public void zeroUserVolumeMutesAndPreservesPreviousVolumeOnUnmute() {
        PlayerVolumePatch.setUserVolume(0.65f);
        PlayerVolumePatch.setUserVolume(0.0f);

        assertTrue(PlayerVolumePatch.isMuted());
        assertEquals(0.0f, PlayerVolumePatch.getUserVolume(), 1e-6f);
        assertEquals(0.0f, PlayerVolumePatch.getAudioMultiplier(1.0f), 1e-6f);

        PlayerVolumePatch.setMuted(false);

        assertFalse(PlayerVolumePatch.isMuted());
        assertEquals(0.65f, PlayerVolumePatch.getUserVolume(), 1e-6f);
        assertEquals(0.65f, PlayerVolumePatch.getAudioMultiplier(1.0f), 1e-6f);
    }

    @Test
    public void userVolumeAndDuckingComposeIndependently() {
        PlayerVolumePatch.setUserVolume(0.5f);
        PlayerVolumePatch.setDuckMultiplier(0.4f);

        assertEquals(0.2f, PlayerVolumePatch.getAudioMultiplier(1.0f), 1e-6f);

        PlayerVolumePatch.clearDuckMultiplier();

        assertEquals(0.5f, PlayerVolumePatch.getUserVolume(), 1e-6f);
        assertEquals(0.5f, PlayerVolumePatch.getAudioMultiplier(1.0f), 1e-6f);
    }

    @Test
    public void resetUserVolumePreservesDuckMultiplier() {
        PlayerVolumePatch.setUserVolume(0.3f);
        PlayerVolumePatch.setDuckMultiplier(0.5f);

        PlayerVolumePatch.resetUserVolume();

        assertEquals(1.0f, PlayerVolumePatch.getUserVolume(), 1e-6f);
        assertFalse(PlayerVolumePatch.isMuted());
        assertEquals(0.5f, PlayerVolumePatch.getAudioMultiplier(1.0f), 1e-6f);
    }

    @Test
    public void clampsOutOfRangeAndNaNInputs() {
        PlayerVolumePatch.setUserVolume(Float.NaN);
        assertTrue(PlayerVolumePatch.isMuted());
        assertEquals(0.0f, PlayerVolumePatch.getUserVolume(), 1e-6f);

        PlayerVolumePatch.setUserVolume(-0.5f);
        assertTrue(PlayerVolumePatch.isMuted());
        assertEquals(0.0f, PlayerVolumePatch.getUserVolume(), 1e-6f);

        PlayerVolumePatch.setUserVolume(2.0f);
        assertFalse(PlayerVolumePatch.isMuted());
        assertEquals(1.0f, PlayerVolumePatch.getUserVolume(), 1e-6f);

        assertEquals(0.0f, PlayerVolumePatch.getAudioMultiplier(Float.NaN), 1e-6f);
    }
}
