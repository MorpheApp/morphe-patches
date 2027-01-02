/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.spoof;

import androidx.annotation.Nullable;

import com.google.protobuf.MessageLite;

import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.spoof.ClientType;
import app.morphe.extension.youtube.innertube.ClientAbrStateOuterClass.MediaCapabilities;
import app.morphe.extension.youtube.innertube.ClientAbrStateOuterClass.VideoFormatCapability;
import app.morphe.extension.youtube.patches.DisableVideoCodecsPatch;
import app.morphe.extension.youtube.patches.DisableVideoCodecsPatch.VideoCodec;
import app.morphe.extension.youtube.patches.VersionCheckPatch;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public class SpoofVideoStreamsPatch {

    public static final class SpoofClientAv1Availability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            ClientType client = Settings.SPOOF_VIDEO_STREAMS_CLIENT_TYPE.get();
            return Settings.SPOOF_VIDEO_STREAMS_CLIENT_TYPE.isAvailable()
                    && (client == ClientType.ANDROID_VR_DASH || client == ClientType.ANDROID_VR_SABR
                    || client == ClientType.ANDROID_VR_EXPERIMENTAL);
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.SPOOF_VIDEO_STREAMS_CLIENT_TYPE);
        }
    }

    public static final class SoftwareAv1Availability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            // The software decoder is used only with SABR streams, which the app has without spoofing
            // and with Morphe MicroG.
            return SoftwareAv1.SUPPORTED && (!Settings.SPOOF_VIDEO_STREAMS_CLIENT_TYPE.isAvailable()
                    || Settings.SPOOF_VIDEO_STREAMS_CLIENT_TYPE.get().requireSABR);
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.SPOOF_VIDEO_STREAMS_CLIENT_TYPE);
        }
    }

    /**
     * AV1 software decoder of the app. Resolved on first use, because it checks the video decoders of the device.
     */
    private static final class SoftwareAv1 {
        /**
         * The hardware decoder is always better, so the software decoder is used only without one.
         */
        static final boolean SUPPORTED = VersionCheckPatch.IS_21_35_OR_GREATER
                && !DisableVideoCodecsPatch.hasHardwareAv1Decoder();

        static final boolean ENABLED = SUPPORTED && Settings.ALLOW_SOFTWARE_AV1_DECODING.get()
                && DisableVideoCodecsPatch.getVideoCodec() == VideoCodec.DEFAULT;
    }

    /**
     * YouTube uses the same value for the largest width and the largest height, so it is the width of 2160p.
     */
    private static final int SOFTWARE_AV1_MAX_SIZE = 3840;

    /**
     * YouTube uses 30 if it does not set a frame rate, which is less than the AV1 formats of 60 fps videos.
     */
    private static final int SOFTWARE_AV1_MAX_FRAME_RATE = 60;

    /**
     * AV1 in the media capabilities.
     */
    private static final int VIDEO_CODEC_AV1 = 8;

    /**
     * Injection point.
     */
    public static boolean useSoftwareAv1(boolean original) {
        return original || SoftwareAv1.ENABLED;
    }

    /**
     * Injection point.
     */
    public static int getSoftwareAv1MaxSize(int original) {
        return SoftwareAv1.ENABLED ? Math.max(original, SOFTWARE_AV1_MAX_SIZE) : original;
    }

    /**
     * Injection point.
     */
    public static int getSoftwareAv1MaxFrameRate(int original) {
        return SoftwareAv1.ENABLED ? Math.max(original, SOFTWARE_AV1_MAX_FRAME_RATE) : original;
    }

    /**
     * Injection point.
     * <p>
     * The server sends no video for the AV1 formats if the request says that AV1 is not decoded by a decoder of
     * the device, and playback fails with 'sabr.no_video_selected'. Only the media capabilities sent
     * to the server are changed, because the app uses the original value to choose its software decoder.
     *
     * @return The media capabilities to send, or null to keep the original.
     */
    @Nullable
    public static byte[] overrideMediaCapabilities(@Nullable MessageLite mediaCapabilities) {
        try {
            if (mediaCapabilities == null || !SoftwareAv1.ENABLED) {
                return null;
            }

            MediaCapabilities.Builder builder = MediaCapabilities.parseFrom(
                    mediaCapabilities.toByteArray()).toBuilder();
            for (int i = 0, count = builder.getVideoFormatCapabilitiesCount(); i < count; i++) {
                VideoFormatCapability capability = builder.getVideoFormatCapabilities(i);
                if (capability.getCodec() == VIDEO_CODEC_AV1 && !capability.getDeviceDecoder()) {
                    builder.setVideoFormatCapabilities(i, capability.toBuilder().setDeviceDecoder(true));
                    return builder.build().toByteArray();
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "overrideMediaCapabilities failure", ex);
        }
        return null;
    }

    /**
     * Injection point.
     */
    public static void setClientOrderToUse() {
        ClientType client = Settings.SPOOF_VIDEO_STREAMS_CLIENT_TYPE.get();

        // Use the Android XR client that has AV1 if user settings allow it.
        // AVC cannot be forced with these clients because they use VP9 and AV1.
        // VP9 blocks AV1, so the AV1 clients are not used.
        VideoCodec codec = DisableVideoCodecsPatch.getVideoCodec();
        if (Settings.SPOOF_VIDEO_STREAMS_AV1.get() && codec == VideoCodec.DEFAULT) {
            if (client == ClientType.ANDROID_VR_DASH) {
                client = ClientType.ANDROID_XR_DASH;
            } else if (client == ClientType.ANDROID_VR_SABR) {
                client = ClientType.ANDROID_XR_SABR;
            } else if (client == ClientType.ANDROID_VR_EXPERIMENTAL) {
                client = ClientType.ANDROID_XR_EXPERIMENTAL;
            }
        }

        List<ClientType> availableClients = List.of(
                ClientType.TV_SABR,
                ClientType.ANDROID_CREATOR
                // If not signed in to Android VR, there may be playback issues.
                // Only use it if the user has selected it.
                // ClientType.ANDROID_VR_DASH
        );

        app.morphe.extension.shared.spoof.SpoofVideoStreamsPatch.setClientsToUse(
                availableClients, client);
    }
}
