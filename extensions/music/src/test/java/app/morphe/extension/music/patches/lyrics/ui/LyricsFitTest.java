/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4709
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import static org.junit.Assert.assertEquals;

import org.junit.Before;
import org.junit.Test;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;

public class LyricsFitTest {

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
    }

    @Test
    public void letterSpacingScheduleStopsAtMinimum() {
        assertEquals(-0.005f, LyricsFit.letterSpacingForStep(1), 0.0001f);
        assertEquals(-0.05f, LyricsFit.letterSpacingForStep(10), 0.0001f);
        assertEquals(-0.05f, LyricsFit.letterSpacingForStep(11), 0.0001f);
    }

    @Test
    public void horizontalScaleScheduleStopsAtMinimum() {
        assertEquals(0.985f, LyricsFit.scaleXForStep(1), 0.0001f);
        assertEquals(0.85f, LyricsFit.scaleXForStep(10), 0.0001f);
        assertEquals(0.85f, LyricsFit.scaleXForStep(11), 0.0001f);
    }

    @Test
    public void fittedStateStartsWithUnmodifiedHorizontalScale() {
        assertEquals(1f, new LyricsFit.FittedState().textScaleX, 0f);
    }
}
