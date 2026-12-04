/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5590
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.IntegerSetting;

@SuppressWarnings("unused")
public final class DefaultVideoQualityPatch {

    /**
     * Interface to use obfuscated methods.
     */
    public interface VideoFormat {
        // Methods are added during patching.
        int patch_getWidth();
        int patch_getHeight();
        int patch_getBitrate();
    }

    /**
     * Setting value of the automatic quality.
     */
    private static final int AUTOMATIC_VIDEO_QUALITY_VALUE = -2;

    /**
     * Track bitrate that any available bandwidth allows.
     */
    private static final int SELECTABLE_TRACK_BITRATE = 0;

    /**
     * Track bitrate that no available bandwidth allows.
     */
    private static final int UNSELECTABLE_TRACK_BITRATE = Integer.MAX_VALUE;

    /**
     * Largest video size the app allows when its Data Saver is enabled.
     */
    private static final int DATA_SAVER_MAX_VIDEO_WIDTH = 1279;
    private static final int DATA_SAVER_MAX_VIDEO_HEIGHT = 719;

    /**
     * If the video size limit of the app's Data Saver is removed by this patch,
     * and is applied by this patch instead for networks with the automatic quality.
     */
    private static volatile boolean dataSaverVideoLimitRemoved;

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * @return If both networks use the automatic quality, so this patch changes nothing.
     */
    private static boolean isAutomaticQualityOnAllNetworks() {
        return Settings.VIDEO_QUALITY_DEFAULT_WIFI.get() == AUTOMATIC_VIDEO_QUALITY_VALUE
                && Settings.VIDEO_QUALITY_DEFAULT_MOBILE.get() == AUTOMATIC_VIDEO_QUALITY_VALUE;
    }

    private static int getDefaultQuality() {
        IntegerSetting setting = Utils.getNetworkType() == Utils.NetworkType.MOBILE
                ? Settings.VIDEO_QUALITY_DEFAULT_MOBILE
                : Settings.VIDEO_QUALITY_DEFAULT_WIFI;
        return setting.get();
    }

    /**
     * Injection point.
     * <p>
     * Called when the app's Data Saver is turned on or off, to limit the video size.
     * The limit would exclude the tracks of a higher default quality, so it is removed if a
     * default quality is set, and applied in {@link #getTrackBitrate(VideoFormat)} instead
     * for the networks with the automatic quality.
     *
     * @param enabled If the app limits the video size.
     * @return If the app limits the video size.
     */
    public static boolean isDataSaverVideoLimitEnabled(boolean enabled) {
        try {
            dataSaverVideoLimitRemoved = enabled && !isAutomaticQualityOnAllNetworks();
            return enabled && !dataSaverVideoLimitRemoved;
        } catch (Exception ex) {
            Logger.printException(() -> "isDataSaverVideoLimitEnabled failure", ex);
        }

        return enabled;
    }

    /**
     * Injection point.
     * <p>
     * Called after the adaptive track selection selected a track. The cache-aware track
     * selection of the app can then select a track that is already cached instead,
     * which can be a different quality than the default quality.
     *
     * @return If the cache-aware track selection can select a cached track.
     */
    public static boolean isCacheAwareTrackSelectionEnabled() {
        try {
            return isAutomaticQualityOnAllNetworks()
                    || getDefaultQuality() == AUTOMATIC_VIDEO_QUALITY_VALUE;
        } catch (Exception ex) {
            Logger.printException(() -> "isCacheAwareTrackSelectionEnabled failure", ex);
        }

        return true;
    }

    /**
     * Injection point.
     * <p>
     * Called when the adaptive track selection chooses a track. It checks the tracks
     * from the highest bitrate to the lowest and selects the first track whose bitrate the
     * available bandwidth allows, or the lowest track if the bandwidth allows none.
     * With a default quality, the bitrate is replaced so the selected track is the highest
     * quality that is not higher than the default quality, or the lowest quality if all
     * qualities are higher.
     *
     * @param format Format of the track.
     * @return The bitrate the track selection uses for the track.
     */
    public static int getTrackBitrate(VideoFormat format) {
        final int bitrate = format.patch_getBitrate();

        try {
            if (!dataSaverVideoLimitRemoved && isAutomaticQualityOnAllNetworks()) {
                return bitrate;
            }

            final int width = format.patch_getWidth();
            final int height = format.patch_getHeight();
            if (width <= 0 || height <= 0) {
                // Not a video track.
                return bitrate;
            }

            final int defaultQuality = getDefaultQuality();
            if (defaultQuality == AUTOMATIC_VIDEO_QUALITY_VALUE) {
                if (!dataSaverVideoLimitRemoved) {
                    return bitrate;
                }

                // The video size limit of the app's Data Saver, which this patch removed.
                return width <= DATA_SAVER_MAX_VIDEO_WIDTH && height <= DATA_SAVER_MAX_VIDEO_HEIGHT
                        ? bitrate
                        : UNSELECTABLE_TRACK_BITRATE;
            }

            // The quality is the short side, so portrait videos match the same qualities.
            return Math.min(width, height) <= defaultQuality
                    ? SELECTABLE_TRACK_BITRATE
                    : UNSELECTABLE_TRACK_BITRATE;
        } catch (Exception ex) {
            Logger.printException(() -> "getTrackBitrate failure", ex);
        }

        return bitrate;
    }
}
