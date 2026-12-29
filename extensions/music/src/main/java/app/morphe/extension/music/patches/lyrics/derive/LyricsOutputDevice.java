/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7173
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.derive;

import static app.morphe.extension.shared.StringRef.str;

import android.media.AudioDeviceInfo;
import android.os.Build;

import androidx.annotation.Nullable;

/**
 * An audio output of the phone.
 *
 * @param key   Is the same after a reconnect. It is a hash, because the address and the name of
 *              the device are personal data.
 * @param label Name shown to the user.
 */
public record LyricsOutputDevice(String key, String label) {

    /** The kinds of outputs, from the least to the most likely one if several are connected. */
    enum Kind {
        SPEAKER,
        EXTERNAL,
        USB,
        WIRED,
        BLUETOOTH;

        /**
         * {@return the kind, or null for an output that never plays music, such as the call
         * connection that Bluetooth headphones have next to the one for music}
         */
        @Nullable
        static Kind of(int type) {
            return switch (type) {
                case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
                     AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE -> SPEAKER;
                case AudioDeviceInfo.TYPE_HDMI,
                     AudioDeviceInfo.TYPE_HDMI_ARC,
                     AudioDeviceInfo.TYPE_HDMI_EARC,
                     AudioDeviceInfo.TYPE_DOCK,
                     AudioDeviceInfo.TYPE_LINE_DIGITAL -> EXTERNAL;
                case AudioDeviceInfo.TYPE_USB_HEADSET,
                     AudioDeviceInfo.TYPE_USB_DEVICE,
                     AudioDeviceInfo.TYPE_USB_ACCESSORY -> USB;
                case AudioDeviceInfo.TYPE_WIRED_HEADSET,
                     AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                     AudioDeviceInfo.TYPE_LINE_ANALOG -> WIRED;
                case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                     AudioDeviceInfo.TYPE_BLE_HEADSET,
                     AudioDeviceInfo.TYPE_BLE_SPEAKER,
                     AudioDeviceInfo.TYPE_BLE_BROADCAST,
                     AudioDeviceInfo.TYPE_BLE_HEARING_AID,
                     AudioDeviceInfo.TYPE_HEARING_AID -> BLUETOOTH;
                default -> null;
            };
        }
    }

    /** {@return the device, or null if it does not play music} */
    @Nullable
    static LyricsOutputDevice from(AudioDeviceInfo info) {
        CharSequence product = info.getProductName();
        return from(info.getType(),
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ? info.getAddress() : "",
                product == null ? "" : product.toString());
    }

    @Nullable
    static LyricsOutputDevice from(int type, String address, String name) {
        Kind kind = Kind.of(type);
        if (kind == null) {
            return null;
        }
        // These two have no address, and Android gives them the name of the phone.
        if (kind == Kind.SPEAKER) {
            return new LyricsOutputDevice(kind.name(), str("morphe_music_lyrics_device_offset_speaker"));
        }
        if (kind == Kind.WIRED) {
            return new LyricsOutputDevice(kind.name(), str("morphe_music_lyrics_device_offset_wired"));
        }
        String identity = address.isEmpty() ? name : address;
        return new LyricsOutputDevice(Integer.toHexString((kind.name() + identity).hashCode()), name);
    }

    /** The one that Android most likely plays music on. */
    @Nullable
    static LyricsOutputDevice mostLikely(AudioDeviceInfo[] outputs) {
        AudioDeviceInfo best = null;
        Kind bestKind = null;
        for (AudioDeviceInfo output : outputs) {
            Kind kind = Kind.of(output.getType());
            if (kind != null && (bestKind == null || kind.compareTo(bestKind) > 0)) {
                best = output;
                bestKind = kind;
            }
        }
        return best == null ? null : from(best);
    }
}
