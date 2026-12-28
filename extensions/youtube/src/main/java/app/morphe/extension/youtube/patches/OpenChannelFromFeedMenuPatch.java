/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.util.Pair;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.utils.FlyoutUtils;
import app.morphe.extension.youtube.patches.utils.requests.ChannelIdRequest;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Adds a channel shortcut to the flyout menu of a feed video.
 * Uses the flyout's video-specific channel request instead of the video playing in the player.
 */
@SuppressWarnings("unused")
public final class OpenChannelFromFeedMenuPatch {
    private OpenChannelFromFeedMenuPatch() {
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    public static int addFlyoutButton(Object flyoutPanel, int index, String videoId, String cardChannelId) {
        if (!isPatchIncluded() || !Settings.FEED_MENU_OPEN_CHANNEL.get()
                || videoId == null || videoId.isEmpty()) {
            return index;
        }

        if (!cardChannelId.isEmpty()) {
            return FlyoutUtils.addFlyoutButton(flyoutPanel, null,
                    str("morphe_feed_menu_open_channel_item"), v -> {
                        FlyoutUtils.dismissFlyout();
                        openChannel(cardChannelId);
                    }, index);
        }

        ChannelIdRequest request = ChannelIdRequest.fetchRequestIfNeeded(videoId);
        return FlyoutUtils.addFlyoutButton(
                flyoutPanel,
                null,
                str("morphe_feed_menu_open_channel_item"),
                v -> {
                    // The flyout button is enabled only when this video's channel is resolved.
                    Pair<String, String> channelInfo = request.getChannelInfo();
                    String channelId = channelInfo == null ? "" : channelInfo.second;
                    if (channelId.isEmpty()) {
                        return;
                    }

                    FlyoutUtils.dismissFlyout();
                    openChannel(channelId);
                },
                index,
                new FlyoutUtils.FlyoutButtonResource(request.getFuture(), text -> {
                    Pair<String, String> channelInfo = request.getChannelInfo();
                    return channelInfo != null && !channelInfo.second.isEmpty();
                })
        );
    }

    private static void openChannel(String channelId) {
        try {
            Activity activity = Utils.getActivity();
            if (activity == null) {
                return;
            }

            Intent intent = new Intent(Intent.ACTION_VIEW,
                    Uri.parse("https://www.youtube.com/channel/" + channelId));
            // Keep navigation in the patched YouTube app, rather than launching a browser.
            intent.setPackage(activity.getPackageName());
            activity.startActivity(intent);
        } catch (Exception ex) {
            Logger.printException(() -> "Could not open channel from feed menu", ex);
        }
    }
}
