/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6278
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class PlaybackFactorTest {

    @Test
    public void parsesDecimalCommaAndFactorSign() {
        assertEquals(0.25f, PlaybackSpeedPatch.parseFactor("0.25x"), 0f);
        assertEquals(3f, PlaybackSpeedPatch.parseFactor("3.00X"), 0f);
        assertEquals(1.23f, PlaybackSpeedPatch.parseFactor(" 1,23 "), 0f);
        assertEquals(1.5f, PlaybackSpeedPatch.parseFactor("1.5 ×"), 0f);
        assertEquals(0.5f, PlaybackSpeedPatch.parseFactor(".5"), 0f);
        assertEquals(2f, PlaybackSpeedPatch.parseFactor("2."), 0f);
    }

    @Test
    public void rejectsInvalidAndOutOfRangeFactors() {
        for (String text : new String[]{"", ".", "x", "NaN", "Infinity", "-1", "0.24", "3.01", "1.2.3", "1e0"}) {
            assertNull(text, PlaybackSpeedPatch.parseFactor(text));
        }
    }
}
