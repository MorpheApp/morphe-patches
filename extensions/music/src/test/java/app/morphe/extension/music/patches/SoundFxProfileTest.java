/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6697
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

public class SoundFxProfileTest {

    @Test
    public void defaultAndFlatSettingsDoNotChangeTheAudio() throws Exception {
        assertFalse(SoundFxProfile.fromJson(null).changesAudio());
        assertFalse(SoundFxProfile.fromJson("").changesAudio());

        SoundFxProfile profile = new SoundFxProfile();
        profile.enabled = true;
        assertFalse(profile.changesAudio());
        // Only the player changes the speed.
        profile.speed = 1.5f;
        assertFalse(profile.changesAudio());
        assertEquals(1.5f, profile.effectiveSpeed(), 0f);
    }

    @Test
    public void everyPresetIsKnown() {
        for (String preset : SoundFxProfile.PRESETS) {
            SoundFxProfile profile = new SoundFxProfile();
            assertTrue(preset, profile.applyPreset(preset));
            assertTrue(preset, profile.enabled || SoundFxProfile.PRESET_FLAT.equals(preset));
            if (!SoundFxProfile.PRESET_FLAT.equals(preset) && !SoundFxProfile.PRESET_CUSTOM.equals(preset)) {
                assertTrue(preset, profile.changesAudio());
            }
        }
        SoundFxProfile profile = new SoundFxProfile();
        assertFalse(profile.applyPreset("Unknown"));
        assertFalse(profile.applyPreset(null));
        assertTrue(profile.applyPreset(SoundFxProfile.PRESET_CUSTOM));
    }

    @Test
    public void presetsKeep8D() {
        SoundFxProfile profile = new SoundFxProfile();
        profile.applyPreset(SoundFxProfile.PRESET_8D);
        profile.applyPreset("Rock");
        assertTrue(profile.eightDEnabled);
        assertEquals("Rock", profile.preset);
    }

    @Test
    public void disabledEffectsDoNotChangeTheAudioOrSpeed() {
        SoundFxProfile profile = new SoundFxProfile();
        profile.applyPreset("Nightcore");
        profile.enabled = false;
        assertFalse(profile.changesAudio());
        assertEquals(1f, profile.effectiveSpeed(), 0f);
        assertFalse(profile.effectivePitchFollows());
    }

    @Test
    public void savedSettingsAreRestored() throws Exception {
        SoundFxProfile profile = new SoundFxProfile();
        profile.applyPreset("Slowed + reverb");
        profile.eightDEnabled = true;
        profile.eightDMode = SoundFxProfile.EIGHT_D_MODE_EAR_TO_EAR;
        profile.eightDTurnsPerMin = 7.5f;
        profile.eightDReverse = true;

        SoundFxProfile restored = SoundFxProfile.fromJson(profile.toJson().toString());
        assertEquals(profile.toJson().toString(), restored.toJson().toString());
    }

    @Test
    public void readingKeepsMissingValues() throws Exception {
        SoundFxProfile profile = new SoundFxProfile();
        profile.applyPreset("Jazz");
        final int reverb = profile.reverbPct;
        profile.readJson(new JSONObject("{\"bass\": 3, \"eq\": [1, 2]}"));
        assertEquals(3f, profile.bassDb, 0f);
        assertEquals(1f, profile.eqDb[0], 0f);
        assertEquals(2f, profile.eqDb[1], 0f);
        assertEquals(reverb, profile.reverbPct);
    }

    @Test
    public void badValuesAreClamped() throws Exception {
        SoundFxProfile profile = SoundFxProfile.fromJson("{\"preset\": \"Nope\", \"eq\": [40, -40, \"x\"],"
                + " \"bass\": -5, \"reverb\": 400, \"speed\": 9, \"8dMode\": 7, \"8dTpm\": 0, \"megaBass\": -1}");
        assertEquals(SoundFxProfile.PRESET_CUSTOM, profile.preset);
        assertEquals(SoundFxProfile.MAX_EQ_DB, profile.eqDb[0], 0f);
        assertEquals(-SoundFxProfile.MAX_EQ_DB, profile.eqDb[1], 0f);
        assertEquals(0f, profile.eqDb[2], 0f);
        assertEquals(0f, profile.bassDb, 0f);
        assertEquals(100, profile.reverbPct);
        assertEquals(SoundFxProfile.MAX_SPEED, profile.speed, 0f);
        assertEquals(SoundFxProfile.EIGHT_D_MODE_ROUND, profile.eightDMode);
        assertEquals(SoundFxProfile.MIN_TURNS_PER_MINUTE, profile.eightDTurnsPerMin, 0f);
        assertEquals(0, profile.megaBassPct);

        profile.eqDb[3] = Float.NaN;
        profile.speed = Float.NaN;
        profile.sanitize();
        assertEquals(0f, profile.eqDb[3], 0f);
        assertEquals(1f, profile.speed, 0f);
    }
}
