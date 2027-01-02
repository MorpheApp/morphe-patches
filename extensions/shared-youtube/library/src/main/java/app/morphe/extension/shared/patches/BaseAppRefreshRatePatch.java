/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2695
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

import android.app.Activity;
import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.Window;
import android.view.WindowManager;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;

@SuppressWarnings({"deprecation", "unused"})
public final class BaseAppRefreshRatePatch {

    public enum AppRefreshType {
        ALWAYS,
        PORTRAIT,
        FULLSCREEN,
        PORTRAIT_FULLSCREEN
    }

    public static class RefreshRateType implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return !SharedYouTubeSettings.APP_REFRESH_RATE.isSetToDefault();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(SharedYouTubeSettings.APP_REFRESH_RATE);
        }
    }

    private static final List<WeakReference<Window>> trackedWindows = new ArrayList<>();
    @Nullable
    private static Integer preferredDisplayModeId;
    @Nullable
    private static Float preferredRefreshRate;
    @Nullable
    private static String[] availableRefreshRates;

    /**
     * The display modes that the refresh rates were read from. The modes can change while the app is open,
     * such as with the power saving mode or another screen resolution.
     */
    @Nullable
    private static Display.Mode[] resolutionModes;
    private static boolean displayListenerAdded;

    private static boolean isPlaybackPortrait;
    private static boolean isPlaybackFullscreen;

    public static boolean isPatchEnabled() {
        return isPatchIncluded() && !SharedYouTubeSettings.APP_REFRESH_RATE.isSetToDefault();
    }

    @Nullable
    public static String[] getAvailableRefreshRates() {
        Utils.verifyOnMainThread();
        return availableRefreshRates;
    }

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    private static boolean isPatchIncluded() {
        return false;  // Modified during patching.
    }

    private static boolean shouldOverrideRefreshRate() {
        return switch (SharedYouTubeSettings.APP_REFRESH_RATE_TYPE.get()) {
            case ALWAYS -> true;
            case PORTRAIT -> isPlaybackPortrait;
            case FULLSCREEN -> isPlaybackFullscreen;
            case PORTRAIT_FULLSCREEN -> isPlaybackPortrait || isPlaybackFullscreen;
        };
    }

    /**
     * Injection point.
     */
    public static void setActivityRefreshRate(Activity activity) {
        setWindowRefreshRate(activity, activity.getWindow());
    }

    public static void setWindowRefreshRate(Context context, @Nullable Window window) {
        if (!isPatchIncluded() || window == null) {
            return;
        }

        Utils.verifyOnMainThread();
        try {
            if (availableRefreshRates == null) {
                Display display = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                        ? context.getDisplay()
                        : ((WindowManager) context.getSystemService(Context.WINDOW_SERVICE))
                        .getDefaultDisplay();

                if (display == null) {
                    Logger.printDebug(() -> "No Display available; cannot set preferred mode");
                    preferredDisplayModeId = -1;
                    preferredRefreshRate = -1f;
                    return;
                }

                if (!updateRefreshRates(display)) {
                    return;
                }
                addDisplayListener(context, display.getDisplayId());
            }

            if (isPatchEnabled()) {
                // Track the window and clean up collected references.
                boolean alreadyTracked = false;
                Iterator<WeakReference<Window>> iterator = trackedWindows.iterator();
                while (iterator.hasNext()) {
                    Window tracked = iterator.next().get();
                    if (tracked == null) {
                        iterator.remove();
                    } else if (tracked == window) {
                        alreadyTracked = true;
                    }
                }

                if (!alreadyTracked) {
                    trackedWindows.add(new WeakReference<>(window));
                }

                applyRefreshRateToWindow(window);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setWindowRefreshRate failure", ex);
        }
    }

    /**
     * Reads the refresh rates of the display, and finds the mode to use for the setting.
     *
     * @return If the refresh rates changed.
     */
    private static boolean updateRefreshRates(Display display) {
        Display.Mode[] supportedModes = display.getSupportedModes();
        if (supportedModes == null || supportedModes.length == 0) {
            Logger.printDebug(() -> "No supported display modes reported");
            return false;
        }

        Display.Mode currentMode = display.getMode();
        Display.Mode[] modes = Arrays.stream(supportedModes)
                .filter(mode -> mode.getPhysicalWidth() == currentMode.getPhysicalWidth() &&
                        mode.getPhysicalHeight() == currentMode.getPhysicalHeight())
                .toArray(Display.Mode[]::new);
        if (Arrays.equals(modes, resolutionModes)) {
            return false;
        }
        resolutionModes = modes;

        // Detect and store available refresh rates for the current resolution.
        availableRefreshRates = Arrays.stream(modes)
                .map(mode -> String.valueOf(Math.round(mode.getRefreshRate())))
                .distinct()
                .sorted(Comparator.comparingInt(Integer::parseInt))
                .toArray(String[]::new);

        Logger.printDebug(() -> "Refresh rates available: " + Arrays.toString(availableRefreshRates));

        preferredDisplayModeId = -1;
        preferredRefreshRate = -1f;
        if (!isPatchEnabled()) {
            return true;
        }

        String refreshRateString = SharedYouTubeSettings.APP_REFRESH_RATE.get();
        final int targetRefreshRate;
        try {
            targetRefreshRate = Integer.parseInt(refreshRateString);
        } catch (Exception ex) {
            Logger.printException(() -> "Invalid refresh rate: " + refreshRateString, ex);
            SharedYouTubeSettings.APP_REFRESH_RATE.resetToDefault();
            return true;
        }

        // Find the highest refresh rate for the current resolution that does not exceed the target.
        Display.Mode bestMode = Arrays.stream(modes)
                .filter(mode -> Math.round(mode.getRefreshRate()) <= targetRefreshRate)
                .max(Comparator.comparingDouble(Display.Mode::getRefreshRate))
                .orElse(null);

        if (bestMode == null) {
            // The display can be limited to a refresh rate above the target.
            Logger.printDebug(() -> "Could not find any suitable display modes");
            return true;
        }

        preferredDisplayModeId = bestMode.getModeId();
        preferredRefreshRate = bestMode.getRefreshRate();
        return true;
    }

    private static void addDisplayListener(Context context, int displayId) {
        DisplayManager displayManager = context.getApplicationContext().getSystemService(DisplayManager.class);
        if (displayListenerAdded || displayManager == null) {
            return;
        }
        displayListenerAdded = true;

        displayManager.registerDisplayListener(new DisplayManager.DisplayListener() {
            @Override
            public void onDisplayAdded(int id) {
            }

            @Override
            public void onDisplayRemoved(int id) {
            }

            @Override
            public void onDisplayChanged(int id) {
                try {
                    if (id != displayId) {
                        return;
                    }
                    // Also called for each change of the refresh rate.
                    Display display = displayManager.getDisplay(id);
                    if (display != null && updateRefreshRates(display) && isPatchEnabled()) {
                        applyRefreshRateToWindows();
                    }
                } catch (Exception ex) {
                    Logger.printException(() -> "onDisplayChanged failure", ex);
                }
            }
        }, new Handler(Looper.getMainLooper()));
    }

    /**
     * Injection point.
     * Called from the player thread with the frame rate that the player requests for the video.
     * The display can change to a multiple of it, instead of the refresh rate of the setting.
     *
     * @return The frame rate to request, or zero to request none.
     */
    public static float getVideoFrameRate(float frameRate) {
        return isPatchEnabled() ? 0 : frameRate;
    }

    private static void applyRefreshRateToWindow(Window window) {
        final boolean shouldOverride = shouldOverrideRefreshRate();

        WindowManager.LayoutParams params = window.getAttributes();
        int modeId = 0;
        float refreshRate = 0f;

        if (shouldOverride && preferredDisplayModeId != null && preferredDisplayModeId > 0) {
            modeId = preferredDisplayModeId;

            if (preferredRefreshRate != null && preferredRefreshRate > 0) {
                refreshRate = preferredRefreshRate;
            }
        }

        params.preferredDisplayModeId = modeId;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            params.preferredRefreshRate = refreshRate;
        }
        window.setAttributes(params);
    }

    public static void setVideoPlayerIsActive(boolean portrait, boolean fullscreen) {
        Utils.verifyOnMainThread();

        isPlaybackPortrait = portrait;
        isPlaybackFullscreen = fullscreen;

        applyRefreshRateToWindows();
    }

    private static void applyRefreshRateToWindows() {
        Iterator<WeakReference<Window>> iterator = trackedWindows.iterator();
        while (iterator.hasNext()) {
            Window window = iterator.next().get();
            if (window == null) {
                iterator.remove();
            } else {
                applyRefreshRateToWindow(window);
            }
        }
    }
}
