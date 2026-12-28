/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7173
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.storage;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import java.util.List;

import app.morphe.extension.shared.TestEnvironment;

public class LyricsDeviceOffsetStoreTest {

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    @Test
    public void unknownDeviceDefaultsToZero() {
        LyricsDeviceOffsetStore.clear();
        assertEquals(0, LyricsDeviceOffsetStore.get(null));
        assertEquals(0, LyricsDeviceOffsetStore.get(""));
        assertEquals(0, LyricsDeviceOffsetStore.get("bt:never-seen"));
    }

    @Test
    public void clampsToRequiredRangeAndRemovesOnZero() {
        LyricsDeviceOffsetStore.clear();
        LyricsDeviceOffsetStore.put("bt:aa:bb", 99999);
        assertEquals(5000, LyricsDeviceOffsetStore.get("bt:aa:bb"));
        LyricsDeviceOffsetStore.put("bt:aa:bb", -99999);
        assertEquals(-5000, LyricsDeviceOffsetStore.get("bt:aa:bb"));

        LyricsDeviceOffsetStore.put("bt:aa:bb", 0);
        assertEquals(0, LyricsDeviceOffsetStore.get("bt:aa:bb"));
        assertEquals(0, LyricsDeviceOffsetStore.count());
    }

    @Test
    public void entriesAreBoundedAndNewestFirst() {
        LyricsDeviceOffsetStore.clear();
        for (int i = 0; i < 55; i++) {
            LyricsDeviceOffsetStore.put("bt:dev" + i, i);
        }
        assertEquals(50, LyricsDeviceOffsetStore.count());
        List<LyricsDeviceOffsetStore.Entry> entries = LyricsDeviceOffsetStore.entries();
        assertEquals(50, entries.size());
        assertEquals("bt:dev54", entries.get(0).key());
        assertEquals(54, entries.get(0).offsetMs());
        assertEquals(0, LyricsDeviceOffsetStore.get("bt:dev0"));
    }
}
