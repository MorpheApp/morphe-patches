/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5754
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.graphics.drawable.Drawable;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.youtube.patches.utils.FlyoutUtils;
import app.morphe.extension.youtube.patches.utils.requests.MarkWatchedRequest;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Adds an item to the menus of videos in the feeds that adds the video to the watch history of the account,
 * as if it was watched to the end, without playing it. For example a video left at 95% after skipping
 * its end screen, or a video watched elsewhere.
 */
@SuppressWarnings("unused")
public final class MarkAsWatchedPatch {

    @Nullable
    private static Drawable icon;

    private MarkAsWatchedPatch() {
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Called by {@link FlyoutUtils} for the menus of videos in the feeds.
     *
     * @param videoId The video of the menu, not empty.
     */
    public static int addFlyoutButton(Object flyoutPanel, int nextButtonIndex, String videoId) {
        try {
            // Without an account there is no watch history to add the video to.
            if (!Settings.MARK_AS_WATCHED_FLYOUT_BUTTON.get() || AuthUtils.isNotLoggedIn()) {
                return nextButtonIndex;
            }
            if (icon == null) {
                icon = ResourceUtils.getDrawable("morphe_mark_as_watched_flyout");
            }

            return FlyoutUtils.addFlyoutButton(
                    flyoutPanel,
                    icon,
                    "morphe_mark_as_watched_flyout_action",
                    str("morphe_mark_as_watched_flyout_action"),
                    v -> {
                        FlyoutUtils.dismissFlyout();
                        MarkWatchedRequest.markWatched(videoId, marked -> Utils.showToastShort(str(marked
                                ? "morphe_mark_as_watched_done"
                                : "morphe_mark_as_watched_failed")));
                    },
                    nextButtonIndex
            );
        } catch (Exception ex) {
            Logger.printException(() -> "addFlyoutButton failure", ex);
            return nextButtonIndex;
        }
    }
}
