/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7173
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.derive;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.media.AudioDeviceInfo;

import org.junit.BeforeClass;
import org.junit.Test;

import app.morphe.extension.music.patches.lyrics.derive.LyricsOutputDevice.Kind;
import app.morphe.extension.shared.TestEnvironment;

public class LyricsOutputDeviceTest {

    private static final String ADDRESS = "AA:BB:CC:00:11:22";

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    private static LyricsOutputDevice bluetooth(String address, String name) {
        LyricsOutputDevice device = LyricsOutputDevice.from(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, address, name);
        assertNotNull(device);
        return device;
    }

    @Test
    public void callOutputsAreIgnored() {
        assertNull(LyricsOutputDevice.from(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, ADDRESS, "Car"));
        assertNull(LyricsOutputDevice.from(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, "", "Phone"));
        assertNull(LyricsOutputDevice.from(AudioDeviceInfo.TYPE_TELEPHONY, "", "Phone"));
    }

    @Test
    public void connectedDevicesWinOverTheSpeaker() {
        Kind speaker = Kind.of(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER);
        Kind wired = Kind.of(AudioDeviceInfo.TYPE_WIRED_HEADPHONES);
        Kind bluetooth = Kind.of(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP);
        assertNotNull(wired);
        assertNotNull(bluetooth);
        assertTrue(wired.compareTo(speaker) > 0);
        assertTrue(bluetooth.compareTo(wired) > 0);
    }

    @Test
    public void keyIsStableAndHasNoPersonalData() {
        LyricsOutputDevice device = bluetooth(ADDRESS, "Car");
        assertEquals("Car", device.label());
        // The name can be changed, and does not make it another device.
        assertEquals(device.key(), bluetooth(ADDRESS, "New name").key());
        assertNotEquals(device.key(), bluetooth("AA:BB:CC:33:44:55", "Car").key());
        assertFalse(device.key().contains(ADDRESS));
        assertFalse(bluetooth("", "Car").key().contains("Car"));
    }
}
