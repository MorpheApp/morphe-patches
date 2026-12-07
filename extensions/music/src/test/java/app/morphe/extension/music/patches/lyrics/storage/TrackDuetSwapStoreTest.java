/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.storage;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import app.morphe.extension.music.patches.lyrics.model.TrackInfo;

public class TrackDuetSwapStoreTest {

    @Before
    public void setUp() {
        TrackDuetSwapStore.clearForTest();
    }

    @Test
    public void persistsSwapPerTrackAndIsolatesOtherTracks() {
        TrackInfo songA = new TrackInfo("Die With A Smile", "Lady Gaga & Bruno Mars", "Mayhem", 251);
        TrackInfo songB = new TrackInfo("APT.", "ROSE & Bruno Mars", "rosie", 170);

        assertFalse(TrackDuetSwapStore.isSwapped(songA));
        assertFalse(TrackDuetSwapStore.isSwapped(songB));

        assertTrue(TrackDuetSwapStore.toggleSwapped(songA));
        assertTrue(TrackDuetSwapStore.isSwapped(songA));
        assertFalse(TrackDuetSwapStore.isSwapped(songB));

        assertFalse(TrackDuetSwapStore.toggleSwapped(songA));
        assertFalse(TrackDuetSwapStore.isSwapped(songA));
    }

    @Test
    public void nullOrBlankTrackDoesNotThrow() {
        assertFalse(TrackDuetSwapStore.isSwapped(null));
        assertFalse(TrackDuetSwapStore.isSwapped(new TrackInfo(" ", " ", "", 0)));
        TrackDuetSwapStore.setSwapped(null, true);
        assertFalse(TrackDuetSwapStore.isSwapped(null));
    }

    @Test
    public void reservedKeyNamesAndDelimitersInMetadataAreIsolated() {
        TrackInfo reserved = new TrackInfo("__order", "", "", 0);
        TrackInfo multiline = new TrackInfo("Title\n__order,injected", "Artist\nTwo", "", 0);

        String k1 = TrackDuetSwapStore.keyFor(reserved);
        String k2 = TrackDuetSwapStore.keyFor(multiline);
        assertNotNull(k1);
        assertNotNull(k2);
        assertNotEquals("__order", k1);
        assertFalse(k2.contains("\n"));
        assertFalse(k2.contains(","));

        assertTrue(TrackDuetSwapStore.toggleSwapped(reserved));
        assertTrue(TrackDuetSwapStore.toggleSwapped(multiline));
        assertTrue(TrackDuetSwapStore.isSwapped(reserved));
        assertTrue(TrackDuetSwapStore.isSwapped(multiline));
    }
}
