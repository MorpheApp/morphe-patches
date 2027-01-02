/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2634
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.os.Build;
import android.view.Display;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.spoof.ClientType;
import app.morphe.extension.shared.spoof.SpoofVideoStreamsPatch;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings({"unused", "deprecation", "RedundantSuppression"})
public class DisableVideoCodecsPatch {

    public enum HdrVideo {
        DEFAULT,
        DISABLE,
        FORCE
    }

    public enum VideoCodec {
        DEFAULT,
        VP9,
        AVC
    }

    /**
     * Same as MediaFormat.MIMETYPE_VIDEO_AV1, which is only available with Android 10 and newer.
     */
    private static final String MIMETYPE_VIDEO_AV1 = "video/av01";

    /**
     * Resolved on first use and not in a static initializer, because the default value of
     * {@link Settings#VIDEO_CODEC} comes from this class.
     */
    @Nullable
    private static volatile VideoCodec videoCodec;

    private static final int[] EMPTY_ARRAY_INT = new int[0];

    /**
     * HDR types YouTube checks via {@link Display.HdrCapabilities#getSupportedHdrTypes()}.
     * HLG is the type HyperOS often omits even when the decoder can play YouTube HDR.
     */
    private static final int[] HDR_TYPES = getHdrTypes();

    /**
     * @return Equivalent of Display.HdrCapabilities.HDR_TYPES
     */
    private static int[] getHdrTypes() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return new int[]{
                    Display.HdrCapabilities.HDR_TYPE_HLG,
                    Display.HdrCapabilities.HDR_TYPE_HDR10,
                    Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS,
                    Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION
            };
        }

        return new int[]{
                Display.HdrCapabilities.HDR_TYPE_HLG,
                Display.HdrCapabilities.HDR_TYPE_HDR10,
                Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION
        };
    }

    /**
     * Injection point.
     */
    public static int[] overrideSupportedHdrTypes(Display.HdrCapabilities capabilities) {
        HdrVideo hdrVideo = Settings.HDR_VIDEO.get();
        if (hdrVideo == HdrVideo.DISABLE) {
            return EMPTY_ARRAY_INT;
        }

        int[] original = capabilities == null
                ? EMPTY_ARRAY_INT
                : capabilities.getSupportedHdrTypes();
        if (hdrVideo != HdrVideo.FORCE) {
            return original;
        }

        return unionHdrTypes(original);
    }

    private static int[] unionHdrTypes(int[] original) {
        if (original.length == 0) {
            return HDR_TYPES.clone();
        }

        int missingCount = 0;
        for (int forced : HDR_TYPES) {
            if (!containsHdrType(original, forced)) {
                missingCount++;
            }
        }
        if (missingCount == 0) {
            return original;
        }

        int[] result = new int[original.length + missingCount];
        System.arraycopy(original, 0, result, 0, original.length);
        int index = original.length;
        for (int forced : HDR_TYPES) {
            if (!containsHdrType(original, forced)) {
                result[index++] = forced;
            }
        }
        return result;
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private static boolean containsHdrType(int[] types, int type) {
        for (int existing : types) {
            if (existing == type) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return If AVC can be forced, which needs spoofing to be off or a spoof client that has AVC formats.
     */
    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    public static boolean isAvcAvailable() {
        return !SpoofVideoStreamsPatch.isPatchIncluded()
                || !SharedYouTubeSettings.SPOOF_VIDEO_STREAMS.get() || List.of(
                ClientType.ANDROID_CREATOR,
                ClientType.ANDROID_VR_DASH,
                ClientType.ANDROID_VR_SABR,
                ClientType.ANDROID_VR_EXPERIMENTAL,
                ClientType.VISIONOS_1_02).contains(Settings.SPOOF_VIDEO_STREAMS_CLIENT_TYPE.get());
    }

    /**
     * @return The default codec setting, which is VP9 if the device can hardware decode VP9 but not AV1.
     */
    public static VideoCodec getDefaultVideoCodec() {
        // Android 9 and older cannot report if a decoder is hardware accelerated,
        // and devices with a hardware AV1 decoder all ship with Android 10 or newer.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return VideoCodec.VP9;
        }

        if (hasHardwareAv1Decoder()) {
            return VideoCodec.DEFAULT;
        }

        // Without a hardware VP9 decoder VP9 is no better than the codec the app picks.
        return hasHardwareDecoder(MediaFormat.MIMETYPE_VIDEO_VP9)
                ? VideoCodec.VP9
                : VideoCodec.DEFAULT;
    }

    /**
     * @return If the device has a hardware AV1 decoder. Always false with Android 9 and older.
     */
    public static boolean hasHardwareAv1Decoder() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && hasHardwareDecoder(MIMETYPE_VIDEO_AV1);
    }

    @RequiresApi(api = Build.VERSION_CODES.Q)
    private static boolean hasHardwareDecoder(String mimeType) {
        try {
            for (MediaCodecInfo info : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
                // The goldfish decoders of the Android emulator report hardware acceleration,
                // but their VP9 decoder fails on some streams.
                if (info.isEncoder() || !info.isHardwareAccelerated()
                        || info.getName().startsWith("c2.goldfish.")) {
                    continue;
                }
                for (String type : info.getSupportedTypes()) {
                    if (mimeType.equalsIgnoreCase(type)) {
                        Logger.printDebug(() -> "Found hardware decoder: " + info.getName() + " for: " + mimeType);
                        return true;
                    }
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hasHardwareDecoder failure: " + mimeType, ex);
        }

        Logger.printDebug(() -> "No hardware decoder found for: " + mimeType);
        return false;
    }

    private static VideoCodec resolveVideoCodec() {
        VideoCodec codec = Settings.VIDEO_CODEC.get();
        if (codec == VideoCodec.AVC && !isAvcAvailable()) {
            return VideoCodec.VP9;
        }
        return codec;
    }

    /**
     * @return The codec in use, which is VP9 if AVC is selected but cannot be forced.
     */
    public static VideoCodec getVideoCodec() {
        VideoCodec codec = videoCodec;
        if (codec == null) {
            codec = resolveVideoCodec();
            videoCodec = codec;
        }
        return codec;
    }

    /**
     * Injection point.
     */
    public static boolean allowVP9() {
        final boolean allowed = getVideoCodec() != VideoCodec.AVC;
        if (!allowed) {
            Logger.printVerbose(() -> "VP9 not allowed");
        }
        return allowed;
    }

    /**
     * Injection point.
     */
    public static boolean allowCodec(String mimeType) {
        final boolean allowed = !(getVideoCodec() == VideoCodec.VP9 && MIMETYPE_VIDEO_AV1.equals(mimeType));
        if (!allowed) {
            Logger.printVerbose(() -> "Codec not allowed: " + mimeType);
        }
        return allowed;
    }
}
