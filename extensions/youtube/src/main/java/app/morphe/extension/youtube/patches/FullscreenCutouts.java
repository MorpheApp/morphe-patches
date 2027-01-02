/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7165
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.view.Display;
import android.view.DisplayCutout;
import android.view.View;
import android.view.WindowInsets;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.CutoutAlignment.MeasuredCamera;
import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy.Bounds;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Finds the camera for the automatic alignment of the fullscreen video.
 */
final class FullscreenCutouts implements DisplayManager.DisplayListener {

    /**
     * Extra distance to a measured camera. The cutouts Android reports already have a margin.
     */
    private static final int MEASURED_CAMERA_MARGIN = 18;

    @Nullable
    private static final MeasuredCamera MEASURED_CAMERA = MeasuredCamera.find(Build.MODEL);

    /**
     * Not null while the offset depends on the rotation of the display. A half turn changes neither
     * the size nor the insets of the window, so the app does not have to draw it again.
     */
    @Nullable
    private static FullscreenCutouts displayListener;

    @Nullable
    private static WindowInsets lastInsets;
    private static List<Bounds> lastReportedCutouts = List.of();

    private FullscreenCutouts() {
    }

    /**
     * @param video The centered video in the window.
     * @return Distance to move the video down, or up if negative.
     */
    static float getOffset(View playerView, Bounds video, int windowWidth, int windowHeight) {
        // How far the video can move up or down.
        final float space = Math.min(video.top(), windowHeight - video.bottom());
        if (space < 1) {
            return 0;
        }

        List<Bounds> reportedCutouts = getReportedCutouts(playerView);
        if (!reportedCutouts.isEmpty()) {
            return CutoutAlignment.getOffset(video, space, reportedCutouts, 0);
        }

        final int customOffset = Settings.FULLSCREEN_VIDEO_ALIGNMENT_OFFSET.get();
        if (customOffset != 0) {
            // The offset is for the whole display.
            return isInMultiWindowMode() ? 0 : CutoutAlignment.getCustomOffset(
                    customOffset, getRotation(playerView), windowWidth, windowHeight, video, space);
        }

        if (MEASURED_CAMERA != null && MEASURED_CAMERA.isDisplaySize(windowWidth, windowHeight)) {
            return CutoutAlignment.getOffset(video, space,
                    List.of(MEASURED_CAMERA.getBounds(getRotation(playerView))), MEASURED_CAMERA_MARGIN);
        }

        if (!Settings.FULLSCREEN_VIDEO_ALIGNMENT_OFFSET_HINT_SHOWN.get()
                && windowWidth > windowHeight && !isInMultiWindowMode()) {
            Settings.FULLSCREEN_VIDEO_ALIGNMENT_OFFSET_HINT_SHOWN.save(true);
            Utils.showToastLong(str("morphe_fullscreen_video_alignment_offset_hint"));
        }
        return 0;
    }

    /**
     * Stops listening for display changes. Does nothing if the offset was not used.
     */
    static void stop() {
        if (displayListener != null) {
            getDisplayManager().unregisterDisplayListener(displayListener);
            displayListener = null;
        }
    }

    private static DisplayManager getDisplayManager() {
        return Utils.getContext().getSystemService(DisplayManager.class);
    }

    /**
     * @return Cutouts in the window, or an empty list if there are none or if the window is not laid out into them.
     */
    private static List<Bounds> getReportedCutouts(View view) {
        WindowInsets insets = view.getRootWindowInsets();
        // The window has a new object after each change.
        if (lastInsets != insets) {
            lastInsets = insets;
            lastReportedCutouts = new ArrayList<>();
            if (insets != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                DisplayCutout cutout = insets.getDisplayCutout();
                if (cutout != null) {
                    for (Rect rect : cutout.getBoundingRects()) {
                        lastReportedCutouts.add(new Bounds(rect.left, rect.top, rect.right, rect.bottom));
                    }
                }
            }
        }
        return lastReportedCutouts;
    }

    private static int getRotation(View view) {
        if (displayListener == null) {
            displayListener = new FullscreenCutouts();
            getDisplayManager().registerDisplayListener(displayListener, null);
        }
        Display display = view.getDisplay();
        return display == null ? 0 : display.getRotation();
    }

    private static boolean isInMultiWindowMode() {
        Activity activity = Utils.getActivity();
        return activity != null && activity.isInMultiWindowMode();
    }

    @Override
    public void onDisplayChanged(int displayId) {
        FullscreenVideoScalePatch.applyScale();
    }

    @Override
    public void onDisplayAdded(int displayId) {
    }

    @Override
    public void onDisplayRemoved(int displayId) {
    }
}
