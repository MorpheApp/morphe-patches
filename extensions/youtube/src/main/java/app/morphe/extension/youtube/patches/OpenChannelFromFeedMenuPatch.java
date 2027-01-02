/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7262
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.util.Pair;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.utils.FlyoutUtils;
import app.morphe.extension.youtube.patches.utils.requests.ChannelIdRequest;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Adds an item to the menus of videos in the feeds that opens the channel of the video.
 */
@SuppressWarnings("unused")
public final class OpenChannelFromFeedMenuPatch {

    private OpenChannelFromFeedMenuPatch() {
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Called by {@link FlyoutUtils} for the menus of videos in the feeds.
     */
    public static int addFlyoutButton(Object flyoutPanel, int nextButtonIndex) {
        try {
            if (!Settings.FEED_MENU_OPEN_CHANNEL.get()) {
                return nextButtonIndex;
            }
            ChannelIdRequest request = FlyoutUtils.getFlyoutChannelIdRequest();
            if (request == null) {
                return nextButtonIndex;
            }

            return FlyoutUtils.addFlyoutButton(
                    flyoutPanel,
                    ResourceUtils.getDrawable(Utils.appIsUsingBoldIcons()
                            ? "yt_outline_experimental_person_circle_vd_theme_24"
                            : "yt_outline_person_circle_black_24"),
                    "morphe_feed_menu_open_channel_item",
                    str("morphe_feed_menu_open_channel_item"),
                    v -> {
                        FlyoutUtils.dismissFlyout();
                        // The item is only enabled once the request is done, so this does not wait.
                        Pair<String, String> channelInfo = request.getChannelInfo();
                        if (channelInfo != null) {
                            LoadVideoPatch.openUrl(
                                    "https://www.youtube.com/channel/" + channelInfo.second, false);
                        }
                    },
                    nextButtonIndex,
                    // The item stays disabled if the channel cannot be loaded.
                    new FlyoutUtils.FlyoutButtonResource(request.getFuture(),
                            text -> request.getChannelInfo() != null)
            );
        } catch (Exception ex) {
            Logger.printException(() -> "addFlyoutButton failure", ex);
            return nextButtonIndex;
        }
    }
}
