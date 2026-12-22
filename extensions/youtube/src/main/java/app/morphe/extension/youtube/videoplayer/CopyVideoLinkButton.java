/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.videoplayer;

import static app.morphe.extension.shared.StringRef.str;

import android.os.Build;
import android.view.View;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.spoof.SpoofAppVersionPatch;
import app.morphe.extension.youtube.patches.VersionCheckPatch;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.utils.FlyoutUtils;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public class CopyVideoLinkButton {
    private static final boolean COPY_VIDEO_LINK_WITH_TIMESTAMP_BUTTON = Settings.COPY_VIDEO_LINK_WITH_TIMESTAMP_BUTTON.get();

    private static final boolean USE_EXPERIMENTAL_ICONS = VersionCheckPatch.IS_20_31_OR_GREATER
            && !SpoofAppVersionPatch.isSpoofingToLessThan("20.31.00");

    public static final String COPY_ICON = USE_EXPERIMENTAL_ICONS
            ? "yt_outline_experimental_copy_vd_theme_24"
            : "yt_outline_copy_black_24";

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Called by {@link FlyoutUtils} for the menu of the Shorts player, which has no copy link item.
     *
     * @param flyoutVideoId The video of the menu, or an empty string if the menu has no video ID.
     */
    public static int addFlyoutButton(Object flyoutPanel, int nextButtonIndex, String flyoutVideoId) {
        try {
            if (!Settings.SHORTS_COPY_LINK_FLYOUT_BUTTON.get()) {
                return nextButtonIndex;
            }

            // Autoplay can start the next Short while the menu is open.
            // Empty if the Short of the menu is still loading.
            final String menuVideoId = flyoutVideoId.isEmpty()
                    ? VideoInformation.getLoadedVideoId()
                    : flyoutVideoId;

            return FlyoutUtils.addFlyoutButton(
                    flyoutPanel,
                    ResourceUtils.getDrawable(COPY_ICON),
                    str("morphe_shorts_copy_link_flyout_title"),
                    v -> {
                        FlyoutUtils.dismissFlyout();
                        String playingVideoId = VideoInformation.getVideoId();
                        String videoId = menuVideoId.isEmpty() ? playingVideoId : menuVideoId;
                        // The playback time is of the playing Short.
                        copyLink(videoId, COPY_VIDEO_LINK_WITH_TIMESTAMP_BUTTON && videoId.equals(playingVideoId));
                    },
                    nextButtonIndex
            );
        } catch (Exception ex) {
            Logger.printException(() -> "addFlyoutButton failure", ex);
            return nextButtonIndex;
        }
    }

    /**
     * Injection point.
     */
    public static void initializeButton(View controlsView) {
        try {
            if (!Settings.COPY_VIDEO_LINK_BUTTON.get()) {
                return;
            }

            PlayerOverlayButton.addButton(controlsView,
                    PlayerButton.COPY_VIDEO_LINK,
                    PlayerIcons.name(COPY_VIDEO_LINK_WITH_TIMESTAMP_BUTTON ? "morphe_yt_copy_timestamp" : "morphe_yt_copy"),
                    view -> copyLink(COPY_VIDEO_LINK_WITH_TIMESTAMP_BUTTON),
                    view -> {
                        copyLink(!COPY_VIDEO_LINK_WITH_TIMESTAMP_BUTTON);
                        return true;
                    }
            );
        } catch (Exception ex) {
            Logger.printException(() -> "initializeButton failure", ex);
        }
    }

    public static void copyLink(boolean withTimestamp) {
        copyLink(VideoInformation.getVideoId(), withTimestamp);
    }

    private static void copyLink(String videoId, boolean withTimestamp) {
        try {
            String videoBaseUrl =
                    SharedYouTubeSettings.REPLACE_LINKS_WITH_SHORTENER.get() ? "https://youtu.be/" : "https://www.youtube.com/watch?v=";
            StringBuilder builder = new StringBuilder(videoBaseUrl);
            builder.append(videoId);
            final long currentVideoTimeInSeconds = appendCurrentVideoTimeInSeconds(withTimestamp, builder);

            Utils.setClipboard(builder.toString());
            // Do not show a message if using Android 13+ as it shows its own toast.
            // But if the user copied with a timestamp then show a message.
            // Unfortunately this will show 2 messages on Android 13+, but no way around this.
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2
                    || (withTimestamp && currentVideoTimeInSeconds > 0)) {
                Utils.showSnackbarShort(withTimestamp && currentVideoTimeInSeconds > 0
                        ? str("morphe_share_copy_link_with_timestamp_button_success")
                        : str("morphe_share_copy_link_button_success"));
            }
        } catch (Exception e) {
            Logger.printException(() -> "Failed to generate video link", e);
        }
    }

    private static long appendCurrentVideoTimeInSeconds(boolean withTimestamp, StringBuilder builder) {
        final long currentVideoTimeInSeconds = VideoInformation.getVideoTime() / 1000;
        if (withTimestamp && currentVideoTimeInSeconds > 0) {
            final long hour = currentVideoTimeInSeconds / (60 * 60);
            final long minute = (currentVideoTimeInSeconds / 60) % 60;
            final long second = currentVideoTimeInSeconds % 60;
            builder.append(builder.indexOf("?") >= 0 ? "&t=" : "?t=");
            if (hour > 0) {
                builder.append(hour).append("h");
            }
            if (minute > 0) {
                builder.append(minute).append("m");
            }
            if (second > 0) {
                builder.append(second).append("s");
            }
        }
        return currentVideoTimeInSeconds;
    }
}
