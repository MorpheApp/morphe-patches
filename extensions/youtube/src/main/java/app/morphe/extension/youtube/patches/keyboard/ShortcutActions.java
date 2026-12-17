/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5993
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.keyboard;

import android.app.Activity;
import android.graphics.Rect;
import android.media.AudioManager;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.MinimalMiniplayerPatch;
import app.morphe.extension.youtube.patches.OpenVideosFullscreenHookPatch;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.VideoState;

/**
 * What each shortcut does. The shortcuts use the same controls the buttons and gestures use.
 * <p>
 * Methods return if the shortcut could be used, otherwise the app should receive the key.
 */
final class ShortcutActions {

    /**
     * About one frame of a 30 fps video.
     */
    private static final long STEP_MILLISECONDS = 33;

    private static final float SPEED_STEP = 0.25f;
    private static final float SPEED_MINIMUM = 0.25f;
    private static final float HOLD_SPEED_MULTIPLIER = 2;

    /**
     * How often to check if the expanding miniplayer is the full player.
     */
    private static final int EXPAND_CHECK_ATTEMPTS = 25;
    private static final long EXPAND_CHECK_INTERVAL_MILLISECONDS = 100;

    private static final String SWIPE_REFRESH_LAYOUT_CLASS =
            "androidx.swiperefreshlayout.widget.SwipeRefreshLayout";

    private static final int NEXT_BUTTON_ID
            = ResourceUtils.getIdIdentifier("player_control_next_button");
    private static final int PREVIOUS_BUTTON_ID
            = ResourceUtils.getIdIdentifier("player_control_previous_button");
    private static final int MINIPLAYER_EXPAND_ID
            = ResourceUtils.getIdIdentifier("modern_miniplayer_expand");
    private static final int PLAYER_OVERLAYS_ID
            = ResourceUtils.getIdIdentifier("player_overlays");

    private static WeakReference<MediaSession> mediaSessionRef = new WeakReference<>(null);

    private static boolean holdSpeedActive;
    private static float speedBeforeHold;
    private static float heldSpeed;

    private ShortcutActions() {
    }

    static void setMediaSession(MediaSession session) {
        if (mediaSessionRef.get() != session) {
            mediaSessionRef = new WeakReference<>(session);
        }
    }

    /**
     * @return If a regular video is open. Shorts and videos playing in the feed are not included.
     */
    static boolean isVideoOpen() {
        PlayerType type = PlayerType.getCurrent();
        return !type.isNoneHiddenOrSlidingMinimized() && type != PlayerType.INLINE_MINIMAL;
    }

    /**
     * Hides the controls when the key is pressed, as the player can show them before the release.
     */
    static boolean prepareTogglePlayPause() {
        if (mediaSessionRef.get() == null) {
            Logger.printDebug(() -> "Cannot change playback, media session is null");
            return false;
        }

        PlayerControlsHider.hideControls();
        return true;
    }

    static boolean togglePlayPause() {
        if (!prepareTogglePlayPause()) {
            return false;
        }

        setPlaying(!isPlaying());
        return true;
    }

    private static void setPlaying(boolean play) {
        MediaSession session = mediaSessionRef.get();
        if (session == null) {
            return;
        }

        MediaController.TransportControls controls = session.getController().getTransportControls();
        if (play) {
            controls.play();
        } else {
            controls.pause();
        }
    }

    private static boolean isPlaying() {
        // VideoState is not set until the player controls are shown for the first time.
        MediaSession session = mediaSessionRef.get();
        PlaybackState state = session == null ? null : session.getController().getPlaybackState();
        if (state != null) {
            switch (state.getState()) {
                case PlaybackState.STATE_PLAYING, PlaybackState.STATE_BUFFERING -> {
                    return true;
                }
                case PlaybackState.STATE_PAUSED, PlaybackState.STATE_STOPPED -> {
                    return false;
                }
            }
        }

        return VideoState.getCurrent() == VideoState.PLAYING;
    }

    static boolean seek(boolean forward) {
        final long milliseconds = Settings.KEYBOARD_SHORTCUT_SEEK_LENGTH.get().milliseconds;
        PlayerControlsHider.hideControls();
        VideoInformation.seekToRelative(forward ? milliseconds : -milliseconds);
        return true;
    }

    /**
     * Pauses and moves about one frame.
     */
    static boolean step(boolean forward) {
        PlayerControlsHider.hideControls();
        if (isPlaying()) {
            setPlaying(false);
        }
        VideoInformation.seekToRelative(forward ? STEP_MILLISECONDS : -STEP_MILLISECONDS);
        return true;
    }

    /**
     * @param tenth 0 is the start of the video, and 10 is the end.
     */
    static boolean seekToTenth(int tenth) {
        final long length = VideoInformation.getVideoLength();
        if (length <= 0) {
            return false;
        }

        PlayerControlsHider.hideControls();
        VideoInformation.seekTo(length * tenth / 10);
        return true;
    }

    static boolean changeSpeed(boolean faster) {
        final float current = VideoInformation.getPlaybackSpeed();
        final float changed = Utils.clamp(current + (faster ? SPEED_STEP : -SPEED_STEP),
                SPEED_MINIMUM, VideoInformation.PLAYBACK_SPEED_MAXIMUM);
        if (changed != current) {
            VideoInformation.setPlaybackSpeed(changed);
        }
        return true;
    }

    /**
     * Plays at double speed until {@link #stopHoldSpeed()}.
     */
    static void startHoldSpeed() {
        if (holdSpeedActive) {
            return;
        }

        holdSpeedActive = true;
        speedBeforeHold = VideoInformation.getPlaybackSpeed();
        heldSpeed = Math.min(speedBeforeHold * HOLD_SPEED_MULTIPLIER,
                VideoInformation.PLAYBACK_SPEED_MAXIMUM);
        // Not a speed the user selected, and must not be remembered as the default speed.
        VideoInformation.changePlaybackSpeed(heldSpeed);
    }

    /**
     * @return If the speed was held.
     */
    static boolean stopHoldSpeed() {
        if (!holdSpeedActive) {
            return false;
        }

        holdSpeedActive = false;
        // Keep the speed if something else changed it, such as another video starting.
        if (VideoInformation.getPlaybackSpeed() == heldSpeed) {
            VideoInformation.changePlaybackSpeed(speedBeforeHold);
        }
        return true;
    }

    static boolean changeVolume(Activity activity, boolean louder) {
        return adjustVolume(activity, louder ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER);
    }

    /**
     * Mutes the media volume, as the app has no mute for only the player.
     */
    static boolean toggleMute(Activity activity) {
        return adjustVolume(activity, AudioManager.ADJUST_TOGGLE_MUTE);
    }

    private static boolean adjustVolume(Activity activity, int direction) {
        activity.getSystemService(AudioManager.class).adjustStreamVolume(
                AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI);
        return true;
    }

    static boolean toggleFullscreen(Activity activity) {
        switch (PlayerType.getCurrent()) {
            case WATCH_WHILE_FULLSCREEN -> OpenVideosFullscreenHookPatch.exitFullscreenMode();
            case WATCH_WHILE_MAXIMIZED -> OpenVideosFullscreenHookPatch.enterFullscreenMode();
            case WATCH_WHILE_MINIMIZED -> {
                if (!expandMiniplayer(activity)) {
                    return false;
                }
                enterFullscreenAfterExpanding(EXPAND_CHECK_ATTEMPTS);
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private static void enterFullscreenAfterExpanding(int attemptsRemaining) {
        if (PlayerType.getCurrent() == PlayerType.WATCH_WHILE_MAXIMIZED) {
            OpenVideosFullscreenHookPatch.enterFullscreenMode();
        } else if (attemptsRemaining > 0) {
            Utils.runOnMainThreadDelayed(() -> enterFullscreenAfterExpanding(attemptsRemaining - 1),
                    EXPAND_CHECK_INTERVAL_MILLISECONDS);
        } else {
            Logger.printDebug(() -> "Miniplayer did not expand");
        }
    }

    static boolean toggleMiniplayer(Activity activity) {
        return switch (PlayerType.getCurrent()) {
            case WATCH_WHILE_MINIMIZED -> expandMiniplayer(activity);
            case WATCH_WHILE_MAXIMIZED -> {
                activity.onBackPressed();
                yield true;
            }
            // Going back in fullscreen only exits fullscreen.
            default -> false;
        };
    }

    private static boolean expandMiniplayer(Activity activity) {
        // The expand button does not always have a click listener, and then only handles touches.
        return MinimalMiniplayerPatch.clickModernExpandButton()
                || tapView(activity, MINIPLAYER_EXPAND_ID)
                || tapView(activity, PLAYER_OVERLAYS_ID);
    }

    static boolean playNext(Activity activity) {
        return clickPlayerButton(activity, NEXT_BUTTON_ID);
    }

    static boolean playPrevious(Activity activity) {
        return clickPlayerButton(activity, PREVIOUS_BUTTON_ID);
    }

    private static boolean clickPlayerButton(Activity activity, int id) {
        // Does not check if the button is shown, as the button can be used while the controls
        // are hidden. The visibility of the button itself is if there is a video to change to.
        return clickView(findView(activity, view -> view.getId() == id
                && view.getVisibility() == View.VISIBLE && isClickable(view)));
    }

    static boolean openSearch(Activity activity) {
        // The ids of the toolbar buttons depend on the order the buttons are created in.
        String description = ResourceUtils.getString("menu_search");
        return clickView(findView(activity, view -> isClickable(view)
                && view.getContentDescription() != null
                && description.contentEquals(view.getContentDescription())));
    }

    /**
     * Reloads the feed the same as pulling it down.
     */
    static boolean refreshFeed(Activity activity) {
        // The layout has no id. Feeds of other tabs can also be in the window, but are not shown.
        View feed = findView(activity, view ->
                SWIPE_REFRESH_LAYOUT_CLASS.equals(view.getClass().getName()) && view.isShown());
        // The layout reloads when it receives the refresh key.
        return feed != null && feed.dispatchKeyEvent(
                new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_REFRESH));
    }

    @Nullable
    private static View findView(Activity activity, Utils.MatchFilter<View> filter) {
        return Utils.getChildView((ViewGroup) activity.getWindow().getDecorView(), true, filter);
    }

    private static boolean isClickable(View view) {
        return view.isClickable() && view.isEnabled();
    }

    private static boolean clickView(@Nullable View view) {
        return view != null && view.performClick();
    }

    private static boolean tapView(Activity activity, int id) {
        Rect bounds = new Rect();
        View view = findView(activity, child -> child.getId() == id && child.isEnabled()
                && child.isShown() && child.getGlobalVisibleRect(bounds));
        if (view == null) {
            return false;
        }

        final long now = SystemClock.uptimeMillis();
        final float x = bounds.exactCenterX();
        final float y = bounds.exactCenterY();
        MotionEvent down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0);
        MotionEvent up = MotionEvent.obtain(now, now + 50, MotionEvent.ACTION_UP, x, y, 0);
        try {
            activity.dispatchTouchEvent(down);
            return activity.dispatchTouchEvent(up);
        } finally {
            down.recycle();
            up.recycle();
        }
    }
}
