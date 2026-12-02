/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5699
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.app.Activity;
import android.app.Application;
import android.app.PictureInPictureParams;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.util.Rational;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.lang.ref.WeakReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;

/**
 * Continues a playing full-screen video in picture-in-picture or background playback when leaving the app.
 * <p>
 * Tracks the active player view model and video playback state, enters PiP or starts a foreground
 * service from {@code onUserLeaveHint}, and keeps the player active while in PiP or background mode.
 */
@SuppressWarnings("unused")
public final class VideoPipPatch {

    /**
     * Full-screen video player view model. Interface added during patching.
     */
    public interface Player {
        void patch_refreshActive();

        @Nullable
        Object patch_getCurrentPage();

        void patch_toggleChrome();
    }

    /**
     * Video page item in the full-screen player. Interface added during patching.
     */
    public interface VideoPage {
        @Nullable
        Object patch_getVideoMetadata();

        @Nullable
        Object patch_getChromeState();
    }

    /**
     * Chrome overlay state of a media viewer page. Interface added during patching.
     */
    public interface ChromeState {
        boolean patch_isVisible();

        boolean patch_isNsfw();
    }

    private static final String PLAYER_ACTIVITY_CLASS = "com.reddit.fullbleedplayer.common.FbpActivity";
    private static final Pattern DIMENSIONS_PATTERN = Pattern.compile("width=(\\d+), height=(\\d+)");
    private static final double MIN_ASPECT_RATIO = 1.0 / 2.39;
    private static final double MAX_ASPECT_RATIO = 2.39;
    private static final int RATIONAL_SCALE = 100;
    private static final int CLAMPED_BOUND = 239;

    @Nullable
    private static Object playingKey;
    @Nullable
    private static WeakReference<Player> currentPlayer;
    @Nullable
    private static WeakReference<Activity> pipActivity;
    @Nullable
    private static Context appContext;
    private static boolean currentActive;
    private static boolean inPip;
    private static boolean inBackground;
    private static boolean hidChrome;
    private static boolean pipActivityStopped;
    private static boolean lifecycleRegistered;

    private VideoPipPatch() {
    }

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point.
     */
    public static void onVideoMediaState(@Nullable Object key, @Nullable Object state) {
        try {
            if (key == null || (!Settings.VIDEO_PIP.get() && !Settings.VIDEO_BACKGROUND_PLAYBACK.get())) {
                return;
            }
            if ("Playing".equals(String.valueOf(state))) {
                playingKey = key;
            } else if (key.equals(playingKey)) {
                playingKey = null;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onVideoMediaState failure", ex);
        }
    }

    private static boolean isPlaying() {
        return playingKey != null;
    }

    /**
     * Injection point.
     */
    public static boolean resolveActive(@Nullable Object vm, boolean active) {
        try {
            if (!inPip && !inBackground
                    && !Settings.VIDEO_PIP.get()
                    && !Settings.VIDEO_BACKGROUND_PLAYBACK.get()) {
                return active;
            }
            Player current = currentPlayer != null ? currentPlayer.get() : null;
            if (active) {
                if (vm instanceof Player player) {
                    currentPlayer = new WeakReference<>(player);
                }
                currentActive = true;
                return true;
            }
            if (vm != null && vm == current) {
                currentActive = false;
                return inPip || inBackground;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "resolveActive failure", ex);
        }
        return active;
    }

    /**
     * Injection point.
     */
    public static void onUserLeaveHint(@Nullable Activity activity) {
        try {
            if (activity == null
                    || Build.VERSION.SDK_INT < Build.VERSION_CODES.O
                    || !PLAYER_ACTIVITY_CLASS.equals(activity.getClass().getName())) {
                return;
            }
            final boolean pipEnabled = Settings.VIDEO_PIP.get();
            final boolean backgroundEnabled = Settings.VIDEO_BACKGROUND_PLAYBACK.get();
            if (!pipEnabled && !backgroundEnabled) {
                return;
            }
            Player player = currentPlayer != null ? currentPlayer.get() : null;
            if (player == null || !currentActive || !isPlaying()) {
                return;
            }
            Object currentPage = player.patch_getCurrentPage();
            if (!(currentPage instanceof VideoPage videoPage)) {
                return;
            }
            if (Settings.VIDEO_PIP_SKIP_NSFW.get() && isNsfw(videoPage)) {
                return;
            }
            if (activity.isInPictureInPictureMode() || activity.isFinishing()) {
                return;
            }
            if (pipEnabled && tryEnterPip(activity, player, videoPage)) {
                return;
            }
            if (backgroundEnabled) {
                startBackground(activity);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onUserLeaveHint failure", ex);
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private static boolean tryEnterPip(Activity activity, Player player, VideoPage page) {
        PictureInPictureParams params = buildPipParams(page);
        pipActivity = new WeakReference<>(activity);
        // Set before entering PiP because pause/active callbacks can run synchronously.
        inPip = true;
        try {
            final boolean entered = activity.enterPictureInPictureMode(params);
            if (!entered) {
                inPip = false;
                return false;
            }
            pipActivityStopped = false;
            registerLifecycleCallbacks(activity);
            if (isChromeVisible(page)) {
                player.patch_toggleChrome();
                hidChrome = true;
            }
            return true;
        } catch (IllegalStateException | IllegalArgumentException | SecurityException ex) {
            Logger.printDebug(() -> "Failed to enter PiP mode: " + ex.getMessage());
            inPip = false;
            return false;
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private static void startBackground(Activity activity) {
        Application app = activity.getApplication();
        appContext = app != null ? app : activity.getApplicationContext();
        pipActivity = new WeakReference<>(activity);
        inBackground = true;
        registerLifecycleCallbacks(activity);
        try {
            activity.startForegroundService(new Intent(activity, VideoBackgroundService.class));
        } catch (Exception ex) {
            Logger.printException(() -> "startBackground failure", ex);
            inBackground = false;
        }
    }

    private static void registerLifecycleCallbacks(Activity activity) {
        if (lifecycleRegistered) {
            return;
        }
        Application app = activity.getApplication();
        if (app != null) {
            lifecycleRegistered = true;
            app.registerActivityLifecycleCallbacks(new LifecycleCallbacks());
        }
    }

    static void stopBackground() {
        try {
            if (!inBackground) {
                return;
            }
            inBackground = false;
            Player current = currentPlayer != null ? currentPlayer.get() : null;
            if (current != null) {
                current.patch_refreshActive();
            }
            stopBackgroundService();
        } catch (Exception ex) {
            Logger.printException(() -> "stopBackground failure", ex);
        }
    }

    private static void stopBackgroundService() {
        if (appContext != null) {
            appContext.stopService(new Intent(appContext, VideoBackgroundService.class));
        }
    }

    /**
     * Injection point.
     */
    public static void onPictureInPictureModeChanged(@Nullable Activity activity, boolean pip) {
        try {
            if (activity == null || !PLAYER_ACTIVITY_CLASS.equals(activity.getClass().getName())) {
                return;
            }
            if (!inPip && !hidChrome && !pipActivityStopped && !Settings.VIDEO_PIP.get()) {
                return;
            }
            inPip = pip;
            pipActivity = new WeakReference<>(activity);
            if (!pip) {
                Player current = currentPlayer != null ? currentPlayer.get() : null;
                if (hidChrome) {
                    hidChrome = false;
                    if (current != null) {
                        current.patch_toggleChrome();
                    }
                }
                if (pipActivityStopped && current != null) {
                    current.patch_refreshActive();
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onPictureInPictureModeChanged failure", ex);
        }
    }

    private static boolean isNsfw(VideoPage page) {
        return page.patch_getChromeState() instanceof ChromeState chromeState
                && chromeState.patch_isNsfw();
    }

    private static boolean isChromeVisible(VideoPage page) {
        return page.patch_getChromeState() instanceof ChromeState chromeState
                && chromeState.patch_isVisible();
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private static PictureInPictureParams buildPipParams(VideoPage page) {
        int width = 0;
        int height = 0;
        Object metadata = page.patch_getVideoMetadata();
        if (metadata != null) {
            Matcher matcher = DIMENSIONS_PATTERN.matcher(String.valueOf(metadata));
            if (matcher.find()) {
                String widthGroup = matcher.group(1);
                String heightGroup = matcher.group(2);
                if (widthGroup != null && heightGroup != null) {
                    width = Integer.parseInt(widthGroup);
                    height = Integer.parseInt(heightGroup);
                }
            }
        }

        Rational aspectRatio = new Rational(16, 9);
        if (width > 0 && height > 0) {
            final double ratio = (double) width / height;
            if (ratio < MIN_ASPECT_RATIO) {
                aspectRatio = new Rational(RATIONAL_SCALE, CLAMPED_BOUND);
            } else if (ratio > MAX_ASPECT_RATIO) {
                aspectRatio = new Rational(CLAMPED_BOUND, RATIONAL_SCALE);
            } else {
                aspectRatio = new Rational(width, height);
            }
        }

        return new PictureInPictureParams.Builder()
                .setAspectRatio(aspectRatio)
                .build();
    }

    private static final class LifecycleCallbacks implements Application.ActivityLifecycleCallbacks {
        @Override
        public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle savedInstanceState) {
        }

        @Override
        public void onActivityStarted(@NonNull Activity activity) {
            try {
                Activity target = pipActivity != null ? pipActivity.get() : null;
                if (target != null && target == activity) {
                    pipActivityStopped = false;
                    if (inBackground) {
                        inBackground = false;
                        stopBackgroundService();
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onActivityStarted failure", ex);
            }
        }

        @Override
        public void onActivityResumed(@NonNull Activity activity) {
        }

        @Override
        public void onActivityPaused(@NonNull Activity activity) {
        }

        @Override
        public void onActivityStopped(@NonNull Activity activity) {
            try {
                Activity target = pipActivity != null ? pipActivity.get() : null;
                if (target != null && target != activity) {
                    return;
                }
                if (target == activity) {
                    pipActivityStopped = true;
                }
                if (inPip || inBackground) {
                    return;
                }
                Player current = currentPlayer != null ? currentPlayer.get() : null;
                if (current != null) {
                    current.patch_refreshActive();
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onActivityStopped failure", ex);
            }
        }

        @Override
        public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle outState) {
        }

        @Override
        public void onActivityDestroyed(@NonNull Activity activity) {
            try {
                Activity target = pipActivity != null ? pipActivity.get() : null;
                if (target == activity) {
                    if (inBackground) {
                        stopBackground();
                    }
                    pipActivity = null;
                    pipActivityStopped = false;
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onActivityDestroyed failure", ex);
            }
        }
    }
}
