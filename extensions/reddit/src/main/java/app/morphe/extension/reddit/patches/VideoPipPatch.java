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
import android.os.Bundle;
import android.util.Rational;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;

/**
 * Continues a playing full screen video in picture-in-picture or in the background when leaving the app.
 * <p>
 * The app pauses the video player when its activity pauses. While the video continues,
 * the player is kept active. All methods are called on the main thread,
 * except {@link #onVideoMediaState(Object, Object)}.
 */
@SuppressWarnings("unused")
public final class VideoPipPatch {

    /**
     * View model of the full screen video player. Interface added during patching.
     */
    public interface Player {
        /**
         * Updates whether the player is active, which plays or pauses the video.
         */
        void patch_refreshActive();

        @Nullable
        Object patch_getCurrentPage();

        /**
         * Shows or hides the buttons drawn over the video.
         */
        void patch_toggleChrome();
    }

    /**
     * Video page of the full screen player. Interface added during patching.
     */
    public interface VideoPage {
        @Nullable
        Object patch_getVideoMetadata();

        @Nullable
        Object patch_getChromeState();
    }

    /**
     * Metadata of a video. Interface added during patching.
     */
    public interface VideoMetadata {
        @Nullable
        Object patch_getDimensions();
    }

    /**
     * Size of a video. Interface added during patching.
     */
    public interface VideoDimensions {
        int patch_getWidth();

        int patch_getHeight();
    }

    /**
     * State of the buttons drawn over a page of the full screen player. Interface added during patching.
     */
    public interface ChromeState {
        boolean patch_isVisible();

        boolean patch_isNsfw();
    }

    /**
     * Video page before Reddit 2026.45.0. Interface added during patching.
     */
    public interface LegacyVideoPage {
        @Nullable
        Object patch_getPost();
    }

    /**
     * Analytics model of the post of a video page, before Reddit 2026.45.0. Interface added during patching.
     */
    public interface LegacyPost {
        /**
         * @return A {@link Boolean}.
         */
        @Nullable
        Object patch_getNsfw();
    }

    private static final String PLAYER_ACTIVITY_CLASS = "com.reddit.fullbleedplayer.common.FbpActivity";
    private static final String PLAYING_STATE = "Playing";

    private static final Rational DEFAULT_ASPECT_RATIO = new Rational(16, 9);
    /**
     * Android rejects picture-in-picture aspect ratios outside of these limits.
     */
    private static final Rational MIN_ASPECT_RATIO = new Rational(100, 239);
    private static final Rational MAX_ASPECT_RATIO = new Rational(239, 100);

    /**
     * Playback key of the video that last started playing, or null if it no longer plays.
     */
    @Nullable
    private static volatile Object playingKey;

    private static WeakReference<Player> activePlayer = new WeakReference<>(null);
    /**
     * If the app considers {@link #activePlayer} to be active.
     */
    private static boolean appActive;

    /**
     * Activity that last entered picture-in-picture or background playback.
     */
    private static WeakReference<Activity> playbackActivity = new WeakReference<>(null);
    private static boolean playbackActivityStopped;
    private static boolean inPip;
    private static boolean inBackground;
    private static boolean chromeHidden;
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

    private static boolean isEnabled() {
        return Settings.VIDEO_PIP.get() || Settings.VIDEO_BACKGROUND_PLAYBACK.get();
    }

    /**
     * Injection point. Called when the playback state of any video changes.
     */
    public static void onVideoMediaState(@Nullable Object key, @Nullable Object state) {
        try {
            if (key == null || !isEnabled()) {
                return;
            }
            if (PLAYING_STATE.equals(String.valueOf(state))) {
                playingKey = key;
            } else if (key.equals(playingKey)) {
                playingKey = null;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onVideoMediaState failure", ex);
        }
    }

    /**
     * Injection point. Called when the full screen player updates whether it is active.
     */
    public static boolean resolveActive(Player player, boolean active) {
        try {
            if (!inPip && !inBackground && !isEnabled()) {
                return active;
            }
            if (active) {
                if (activePlayer.get() != player) {
                    activePlayer = new WeakReference<>(player);
                }
                appActive = true;
            } else if (activePlayer.get() == player) {
                appActive = false;
                return inPip || inBackground;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "resolveActive failure", ex);
        }
        return active;
    }

    /**
     * Used before Reddit 2026.45.0, where the app passes if the player is active
     * and does not calculate it from its conditions.
     *
     * @return If the app considers the active player to be active.
     */
    public static boolean isAppActive() {
        return appActive;
    }

    /**
     * Injection point. Called when the user leaves any activity.
     */
    public static void onUserLeaveHint(Activity activity) {
        try {
            if (!isEnabled() || !PLAYER_ACTIVITY_CLASS.equals(activity.getClass().getName())) {
                return;
            }
            Player player = activePlayer.get();
            if (player == null || !appActive || playingKey == null
                    || inPip || inBackground
                    || activity.isInPictureInPictureMode() || activity.isFinishing()) {
                return;
            }
            if (!(player.patch_getCurrentPage() instanceof VideoPage page)) {
                return;
            }
            ChromeState chrome = page.patch_getChromeState() instanceof ChromeState state ? state : null;
            if (Settings.VIDEO_PIP_SKIP_NSFW.get() && isNsfw(page, chrome)) {
                return;
            }

            registerLifecycleCallbacks(activity.getApplication());
            playbackActivity = new WeakReference<>(activity);
            playbackActivityStopped = false;

            if (Settings.VIDEO_PIP.get() && enterPip(activity, page)) {
                if (chrome != null && chrome.patch_isVisible()) {
                    player.patch_toggleChrome();
                    chromeHidden = true;
                }
            } else if (Settings.VIDEO_BACKGROUND_PLAYBACK.get()) {
                startBackground(activity);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onUserLeaveHint failure", ex);
        }
    }

    private static boolean isNsfw(VideoPage page, @Nullable ChromeState chrome) {
        if (chrome != null && chrome.patch_isNsfw()) {
            return true;
        }
        // The chrome state has no NSFW flag before Reddit 2026.45.0.
        return page instanceof LegacyVideoPage legacyPage
                && legacyPage.patch_getPost() instanceof LegacyPost post
                && Boolean.TRUE.equals(post.patch_getNsfw());
    }

    private static boolean enterPip(Activity activity, VideoPage page) {
        PictureInPictureParams params = new PictureInPictureParams.Builder()
                .setAspectRatio(getAspectRatio(page))
                .build();

        // Set before entering, because the player can update its active state while entering.
        inPip = true;
        boolean entered = false;
        try {
            entered = activity.enterPictureInPictureMode(params);
        } catch (IllegalStateException ex) {
            // Thrown if the device does not support picture-in-picture.
            Logger.printInfo(() -> "Could not enter picture-in-picture", ex);
        } finally {
            inPip = entered;
        }
        return entered;
    }

    private static Rational getAspectRatio(VideoPage page) {
        if (page.patch_getVideoMetadata() instanceof VideoMetadata metadata
                && metadata.patch_getDimensions() instanceof VideoDimensions dimensions) {
            final int width = dimensions.patch_getWidth();
            final int height = dimensions.patch_getHeight();
            if (width > 0 && height > 0) {
                Rational ratio = new Rational(width, height);
                if (ratio.compareTo(MIN_ASPECT_RATIO) < 0) return MIN_ASPECT_RATIO;
                if (ratio.compareTo(MAX_ASPECT_RATIO) > 0) return MAX_ASPECT_RATIO;
                return ratio;
            }
        }
        return DEFAULT_ASPECT_RATIO;
    }

    private static void startBackground(Activity activity) {
        inBackground = true;
        try {
            VideoBackgroundService.start(activity);
        } catch (Exception ex) {
            inBackground = false;
            Logger.printException(() -> "startBackground failure", ex);
        }
    }

    static boolean isInBackground() {
        return inBackground;
    }

    /**
     * Ends background playback, and pauses the video if the app is not in the foreground.
     */
    static void stopBackground() {
        try {
            if (!inBackground) {
                return;
            }
            inBackground = false;
            VideoBackgroundService.stop();
            refreshPlayer();
        } catch (Exception ex) {
            Logger.printException(() -> "stopBackground failure", ex);
        }
    }

    private static void refreshPlayer() {
        Player player = activePlayer.get();
        if (player != null) {
            player.patch_refreshActive();
        }
    }

    /**
     * Injection point. Called when any activity enters or leaves picture-in-picture.
     */
    public static void onPictureInPictureModeChanged(Activity activity, boolean pip) {
        try {
            if (pip || !inPip || playbackActivity.get() != activity) {
                return;
            }
            inPip = false;
            if (chromeHidden) {
                chromeHidden = false;
                Player player = activePlayer.get();
                if (player != null) {
                    player.patch_toggleChrome();
                }
            }
            // The window was closed if the activity is stopped, otherwise it was expanded.
            // If it is closed but not yet stopped, then the player is updated when it stops.
            if (playbackActivityStopped) {
                refreshPlayer();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onPictureInPictureModeChanged failure", ex);
        }
    }

    private static void registerLifecycleCallbacks(Application application) {
        if (!lifecycleRegistered) {
            lifecycleRegistered = true;
            application.registerActivityLifecycleCallbacks(new LifecycleCallbacks());
        }
    }

    private static final class LifecycleCallbacks implements Application.ActivityLifecycleCallbacks {
        @Override
        public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle savedInstanceState) {
        }

        @Override
        public void onActivityStarted(@NonNull Activity activity) {
            if (playbackActivity.get() == activity) {
                playbackActivityStopped = false;
            }
        }

        @Override
        public void onActivityResumed(@NonNull Activity activity) {
            // Resumed and not only started, because the activity is not stopped
            // if the user left it for something that only partially covers it.
            try {
                if (!inBackground) {
                    return;
                }
                if (playbackActivity.get() == activity) {
                    // The player is updated by the app as the video is visible again.
                    inBackground = false;
                    VideoBackgroundService.stop();
                } else {
                    // The user is back in the app, but not at the video.
                    stopBackground();
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onActivityResumed failure", ex);
            }
        }

        @Override
        public void onActivityPaused(@NonNull Activity activity) {
        }

        @Override
        public void onActivityStopped(@NonNull Activity activity) {
            try {
                if (playbackActivity.get() != activity) {
                    return;
                }
                playbackActivityStopped = true;
                if (!inPip && !inBackground) {
                    refreshPlayer();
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
                if (playbackActivity.get() != activity) {
                    return;
                }
                // No picture-in-picture change is reported if the activity is destroyed in the window.
                inPip = false;
                chromeHidden = false;
                stopBackground();
                playbackActivity.clear();
            } catch (Exception ex) {
                Logger.printException(() -> "onActivityDestroyed failure", ex);
            }
        }
    }
}
