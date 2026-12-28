/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7173
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.derive;

import android.media.AudioDeviceInfo;

import androidx.annotation.Nullable;

import java.util.Locale;

/** Stable output-device identity keyed by type and address, so reconnects keep their saved offset. */
public record LyricsOutputDevice(String key, String label) {

    public static final String UNKNOWN_KEY = "";
    public static final String UNKNOWN_LABEL = "";
    public static final LyricsOutputDevice UNKNOWN = new LyricsOutputDevice(UNKNOWN_KEY, UNKNOWN_LABEL);

    public static final String BUILTIN_KEY = "builtin";
    private static final String BUILTIN_LABEL = "Phone speaker";

    @Nullable
    public static LyricsOutputDevice from(@Nullable AudioDeviceInfo info) {
        return from(info == null ? null : info.getType(),
                info == null ? null : info.getAddress(),
                info == null ? null : info.getProductName());
    }

    /** Testable factory over {@link AudioDeviceInfo} fields. */
    @Nullable
    public static LyricsOutputDevice from(Integer typeObj, @Nullable String address,
                                          @Nullable CharSequence productName) {
        if (typeObj == null) {
            return null;
        }
        final int type = typeObj;
        if (type == AudioDeviceInfo.TYPE_UNKNOWN) {
            return null;
        }
        if (isBuiltin(type)) {
            return new LyricsOutputDevice(BUILTIN_KEY, BUILTIN_LABEL);
        }
        final String product = productName == null ? null : productName.toString();
        final String identity = firstNonEmpty(address, product);
        if (identity == null) {
            return null;
        }
        final String prefix = typePrefix(type);
        final String key = prefix + ":" + identity.toLowerCase(Locale.ROOT);
        final String label = firstNonEmpty(product, address, defaultLabel(type));
        return new LyricsOutputDevice(key, label == null ? prefix : label);
    }

    private static boolean isBuiltin(int type) {
        return type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                || type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE
                || type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE;
    }

    private static String typePrefix(int type) {
        if (isBluetooth(type)) return "bt";
        return "type" + type;
    }

    private static boolean isBluetooth(int type) {
        return type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                || type == AudioDeviceInfo.TYPE_BLE_HEADSET
                || type == AudioDeviceInfo.TYPE_BLE_SPEAKER
                || type == AudioDeviceInfo.TYPE_HEARING_AID
                || type == AudioDeviceInfo.TYPE_BLE_HEARING_AID;
    }

    private static String defaultLabel(int type) {
        return switch (type) {
            case AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Wired headphones";
            case AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "USB audio";
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET,
                 AudioDeviceInfo.TYPE_BLE_SPEAKER -> "Bluetooth audio";
            case AudioDeviceInfo.TYPE_HEARING_AID, AudioDeviceInfo.TYPE_BLE_HEARING_AID -> "Hearing aid";
            case AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC -> "HDMI";
            default -> "Audio output";
        };
    }

    @Nullable
    private static String firstNonEmpty(@Nullable String... values) {
        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) {
                return value.trim();
            }
        }
        return null;
    }
}
