/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3397
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.util.Rational;
import android.view.View;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public class PictureinPictureButtonPatch {

    public static final class PipButtonPatchAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return isPipSupported();
        }
    }

    private static final Rational DEFAULT_ASPECT_RATIO = new Rational(16, 9);

    /**
     * Picture-in-Picture rejects aspect ratios wider than 2.39:1 or taller than 1:2.39.
     */
    private static final float MAX_ASPECT_RATIO = 2.39f;
    private static final float MIN_ASPECT_RATIO = 1 / MAX_ASPECT_RATIO;

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    public static boolean isPipSupported() {
        return Utils.getContext().getPackageManager()
                .hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE);
    }

    public static void enterPictureInPicture() {
        try {
            Activity activity = Utils.getActivity();
            if (activity == null) {
                Logger.printDebug(() -> "Activity is null, cannot enter Picture-in-Picture");
                return;
            }

            activity.enterPictureInPictureMode(buildPipParams(activity));
        } catch (Exception ex) {
            Logger.printException(() -> "enterPictureInPicture failure", ex);
        }
    }

    /**
     * Injection point.
     * If picture-in-picture is turned off in the YouTube settings, the app only sets up the actions
     * of the window opened with the buttons of this patch if it does it when the window opens.
     */
    public static boolean setUpPipActionsOnEnter(boolean original) {
        return original || Settings.PIP_OVERLAY_BUTTON.get() || Settings.PIP_FLYOUT_BUTTON.get();
    }

    /**
     * Injection point.
     * Without this the app does not apply the actions if picture-in-picture is turned off
     * in the YouTube settings.
     */
    public static boolean applyPipParams(boolean original) {
        if (original) {
            return true;
        }

        Activity activity = Utils.getActivity();
        return activity != null && activity.isInPictureInPictureMode();
    }

    private static PictureInPictureParams buildPipParams(Activity activity) {
        PictureInPictureParams.Builder builder = new PictureInPictureParams.Builder();
        Rational aspectRatio = DEFAULT_ASPECT_RATIO;

        View playerView = activity.findViewById(ResourceUtils.getIdIdentifier("player_view"));
        if (playerView != null && playerView.getWidth() > 0 && playerView.getHeight() > 0) {
            final int width = playerView.getWidth();
            final int height = playerView.getHeight();
            final float ratio = (float) width / height;
            if (ratio >= MIN_ASPECT_RATIO && ratio <= MAX_ASPECT_RATIO) {
                aspectRatio = new Rational(width, height);
            }

            Rect sourceRect = new Rect();
            if (playerView.getGlobalVisibleRect(sourceRect)) {
                builder.setSourceRectHint(sourceRect);
            }
        }

        return builder.setAspectRatio(aspectRatio).build();
    }
}
