/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.requests;

import static org.junit.Assert.assertEquals;

import org.junit.BeforeClass;
import org.junit.Test;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;

public class MusixmatchWordEndTest {

    @BeforeClass
    public static void setUp() {
        LyricsTestEnv.bootstrap();
    }

    @Test
    public void wordEndsWhereTheNextWordStarts() {
        assertEquals(1_400, MusixmatchProvider.wordEnd(1_000, 1_400));
        assertEquals(1_040, MusixmatchProvider.wordEnd(1_000, 1_040));
    }

    @Test
    public void wordIsNotHeldThroughALongPause() {
        assertEquals(3_500, MusixmatchProvider.wordEnd(1_000, 9_000));
        assertEquals(3_500, MusixmatchProvider.lastWordEnd(1_000, 9_000));
    }

    @Test
    public void wordHasALengthWithoutAUsableEnd() {
        assertEquals(1_100, MusixmatchProvider.wordEnd(1_000, 1_000));
        assertEquals(1_100, MusixmatchProvider.lastWordEnd(1_000, 1_020));
        assertEquals(1_150, MusixmatchProvider.lastWordEnd(1_000, 900));
    }
}
