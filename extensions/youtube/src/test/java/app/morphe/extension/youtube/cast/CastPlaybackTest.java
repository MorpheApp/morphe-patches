/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7386
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.cast;

import static org.junit.Assert.assertEquals;

import org.junit.BeforeClass;
import org.junit.Test;

import app.morphe.extension.shared.TestEnvironment;

public class CastPlaybackTest {

    @BeforeClass
    public static void setUp() {
        TestEnvironment.bootstrap();
    }

    /**
     * The app has speeds from 0.25x to 8x, and a Cast device refuses the speeds it cannot play.
     */
    @Test
    public void speedIsLimitedToWhatTheDevicePlays() {
        assertEquals(0.5f, CastPlayback.castSpeed(0.25f), 0);
        assertEquals(1.75f, CastPlayback.castSpeed(1.75f), 0);
        assertEquals(2f, CastPlayback.castSpeed(8f), 0);
    }
}
