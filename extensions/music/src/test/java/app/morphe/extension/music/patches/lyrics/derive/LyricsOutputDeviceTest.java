/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7173
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.derive;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class LyricsOutputDeviceTest {

    @Test
    public void nullDeviceIsNull() {
        assertNull(LyricsOutputDevice.from(null));
    }

    @Test
    public void builtinSpeakerAndEarpiecesShareOneKey() {
        LyricsOutputDevice speaker = LyricsOutputDevice.from(
                android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, "", "Speaker");
        LyricsOutputDevice safe = LyricsOutputDevice.from(
                android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE, "", "Speaker");
        LyricsOutputDevice earpiece = LyricsOutputDevice.from(
                android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, "", "Earpiece");
        assertNotNull(speaker);
        assertEquals(LyricsOutputDevice.BUILTIN_KEY, speaker.key());
        assertEquals(speaker.key(), safe.key());
        assertEquals(speaker.key(), earpiece.key());
        assertEquals("Phone speaker", speaker.label());
    }

    @Test
    public void bluetoothDevicesAreDistinguishedByAddressNotTransientId() {
        LyricsOutputDevice first = LyricsOutputDevice.from(
                android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "AA:BB:CC:00:11:22", "Car Stereo");
        LyricsOutputDevice sameSpeakerNewId = LyricsOutputDevice.from(
                android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "AA:BB:CC:00:11:22", "Car Stereo");
        LyricsOutputDevice other = LyricsOutputDevice.from(
                android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, "AA:BB:CC:33:44:55", "Living Room");
        assertNotNull(first);
        assertEquals(first.key(), sameSpeakerNewId.key());
        assertEquals("bt:aa:bb:cc:00:11:22", first.key());
        assertEquals("Car Stereo", first.label());
        assertEquals(false, first.key().equals(other.key()));
    }

    @Test
    public void missingAddressAndProductIsIgnored() {
        assertNull(LyricsOutputDevice.from(
                android.media.AudioDeviceInfo.TYPE_USB_HEADSET, null, null));
    }

    @Test
    public void wiredDeviceFallsBackToProductNameThenDefaultLabel() {
        LyricsOutputDevice named = LyricsOutputDevice.from(
                android.media.AudioDeviceInfo.TYPE_USB_HEADSET, null, "USB DAC");
        assertNotNull(named);
        assertEquals("type" + android.media.AudioDeviceInfo.TYPE_USB_HEADSET + ":usb dac", named.key());
        assertEquals("USB DAC", named.label());
    }
}
