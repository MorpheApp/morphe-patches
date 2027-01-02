/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7173
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.storage;

import static org.junit.Assert.assertEquals;

import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import app.morphe.extension.music.patches.lyrics.derive.LyricsOutputDevice;
import app.morphe.extension.shared.TestEnvironment;

public class LyricsDeviceOffsetStoreTest {

    private static final LyricsOutputDevice DEVICE = device(0);

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    private static LyricsOutputDevice device(int index) {
        return new LyricsOutputDevice("device" + index, "Name");
    }

    @Before
    public void clear() {
        LyricsDeviceOffsetStore.clear();
    }

    @Test
    public void offsetIsClampedAndZeroIsNotStored() {
        assertEquals(0, LyricsDeviceOffsetStore.get(DEVICE));
        LyricsDeviceOffsetStore.put(DEVICE, 99_999);
        assertEquals(LyricsDeviceOffsetStore.MAX_OFFSET_MS, LyricsDeviceOffsetStore.get(DEVICE));
        LyricsDeviceOffsetStore.put(DEVICE, -99_999);
        assertEquals(-LyricsDeviceOffsetStore.MAX_OFFSET_MS, LyricsDeviceOffsetStore.get(DEVICE));
        assertEquals(1, LyricsDeviceOffsetStore.count());
        LyricsDeviceOffsetStore.put(DEVICE, 0);
        assertEquals(0, LyricsDeviceOffsetStore.count());
    }

    @Test
    public void oldestDevicesAreForgotten() {
        for (int i = 1; i <= 55; i++) {
            LyricsDeviceOffsetStore.put(device(i), i);
        }
        assertEquals(50, LyricsDeviceOffsetStore.count());
        assertEquals(0, LyricsDeviceOffsetStore.get(device(1)));
        assertEquals(55, LyricsDeviceOffsetStore.get(device(55)));
    }
}
