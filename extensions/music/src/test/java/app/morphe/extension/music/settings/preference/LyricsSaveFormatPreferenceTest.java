/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.settings.Settings;

public class LyricsSaveFormatPreferenceTest {

    @BeforeClass
    public static void setUp() {
        LyricsTestEnv.bootstrap();
    }

    @Test
    public void modeForAllFlagCombinations() {
        assertEquals(LyricsSaveFormatPreference.SOURCE,
                LyricsSaveFormatPreference.modeFor(false, false));
        assertEquals(LyricsSaveFormatPreference.TTML,
                LyricsSaveFormatPreference.modeFor(true, false));
        assertEquals(LyricsSaveFormatPreference.LRC,
                LyricsSaveFormatPreference.modeFor(false, true));
        assertEquals(LyricsSaveFormatPreference.ALL,
                LyricsSaveFormatPreference.modeFor(true, true));
    }

    @Test
    public void applyModeSetsBothSwitches() {
        LyricsSaveFormatPreference.applyMode(LyricsSaveFormatPreference.SOURCE);
        assertFalse(Settings.LYRICS_SAVE_TTML.get());
        assertFalse(Settings.LYRICS_SAVE_LRC.get());
        assertEquals(LyricsSaveFormatPreference.SOURCE, LyricsSaveFormatPreference.currentMode());

        LyricsSaveFormatPreference.applyMode(LyricsSaveFormatPreference.TTML);
        assertTrue(Settings.LYRICS_SAVE_TTML.get());
        assertFalse(Settings.LYRICS_SAVE_LRC.get());

        LyricsSaveFormatPreference.applyMode(LyricsSaveFormatPreference.LRC);
        assertFalse(Settings.LYRICS_SAVE_TTML.get());
        assertTrue(Settings.LYRICS_SAVE_LRC.get());

        LyricsSaveFormatPreference.applyMode(LyricsSaveFormatPreference.ALL);
        assertTrue(Settings.LYRICS_SAVE_TTML.get());
        assertTrue(Settings.LYRICS_SAVE_LRC.get());
        assertEquals(LyricsSaveFormatPreference.ALL, LyricsSaveFormatPreference.currentMode());

        LyricsSaveFormatPreference.applyMode(LyricsSaveFormatPreference.TTML);
    }

    @Test
    public void hiddenSwitchAddsFourthOption() {
        Settings.LYRICS_SAVE_ALL_FORMATS.save(false);
        assertEquals(3, LyricsSaveFormatPreference.optionModes().length);
        Settings.LYRICS_SAVE_ALL_FORMATS.save(true);
        assertEquals(4, LyricsSaveFormatPreference.optionModes().length);
        assertEquals(LyricsSaveFormatPreference.ALL,
                LyricsSaveFormatPreference.optionModes()[3]);
        Settings.LYRICS_SAVE_ALL_FORMATS.save(false);
    }
}
