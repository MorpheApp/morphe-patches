/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3397
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.videoplayer;

import static app.morphe.extension.shared.StringRef.str;

import android.graphics.drawable.Drawable;
import android.view.View;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.PictureinPictureButtonPatch;
import app.morphe.extension.youtube.patches.utils.FlyoutUtils;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public class PictureinPictureButton {

    private static final String pipButtonName = str("morphe_pip_button_flyout_name");

    /**
     * Injection point.
     */
    public static void initializeTopButton(View controlsView) {
        try {
            PlayerTopButtons.add(
                    controlsView,
                    PlayerButton.PICTURE_IN_PICTURE,
                    () -> Settings.PIP_OVERLAY_BUTTON.get() && PictureinPictureButtonPatch.isPipSupported(),
                    v -> PictureinPictureButtonPatch.enterPictureInPicture(),
                    null
            );
        } catch (Exception ex) {
            Logger.printException(() -> "initializeTopButton failure", ex);
        }
    }

    public static int addFlyoutButton(Object flyoutPanel, int nextButtonIndex, boolean isTopFlyout, boolean isShortFlyout) {
        if (Settings.PIP_FLYOUT_BUTTON.get() && (isTopFlyout || isShortFlyout)) {

            Drawable icon = ResourceUtils.getDrawable(Utils.appIsUsingBoldIcons()
                    ? "yt_outline_experimental_picture_in_picture_vd_theme_24"
                    : "yt_outline_picture_in_picture_black_24");

            nextButtonIndex = FlyoutUtils.addFlyoutButton(
                    flyoutPanel,
                    icon,
                    "morphe_pip_button_flyout_name",
                    pipButtonName,
                    v -> PictureinPictureButtonPatch.enterPictureInPicture(),
                    nextButtonIndex
            );
        }
        return nextButtonIndex;
    }
}
