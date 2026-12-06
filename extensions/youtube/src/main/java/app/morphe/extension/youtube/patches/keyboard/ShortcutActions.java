/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.keyboard;

import android.app.Activity;
import android.content.Context;
import android.media.AudioManager;
import android.view.KeyEvent;
import android.view.View;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.MiniplayerPatch;
import app.morphe.extension.youtube.patches.OpenVideosFullscreenHookPatch;
import app.morphe.extension.youtube.patches.PlaybackPauser;
import app.morphe.extension.youtube.patches.PlayerControlsHider;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.VideoState;

/**
 * What each shortcut does, kept apart from which key asks for it.
 *
 * <p>Every action here is one a person could already reach by touch. None of them reaches into the
 * player directly: they go through the same controllers the buttons and gestures use, so a
 * shortcut and a tap end up in the same place.
 */
final class ShortcutActions {

    /**
     * How far a step moves, which is about one frame of thirty per second video.
     *
     * <p>Seeking is by milliseconds against a decoder that lands on a nearby frame, so this is a
     * nudge of roughly a frame rather than a frame exactly.
     */
    private static final long STEP_MS = 33;

    /**
     * How much one press changes the speed by.
     */
    private static final float SPEED_STEP = 0.25f;

    private static final float SPEED_MINIMUM = 0.25f;

    /**
     * How long the controls are kept away after a shortcut that would bring them up.
     */
    private static final long HIDE_CONTROLS_MS = 1_200;

    /**
     * The speed playback was at before space was held down, or null when it is not being held.
     */
    @Nullable
    private static Float speedBeforeHold;

    private ShortcutActions() {
    }

    /**
     * @return Whether a video is open, which is what the shortcuts that drive playback need.
     */
    static boolean playerIsOpen() {
        return !PlayerType.getCurrent().isNoneOrHidden();
    }

    /**
     * @return Whether playback was asked to change. False when no media session has been made yet,
     * which lets a caller hand the key back rather than swallowing it to no effect.
     */
    static boolean togglePlayPause() {
        // Started for either branch, so that the first pause from the keyboard is covered too.
        hideControls();

        // The media session is asked first. The app only writes down its own idea of the state
        // when it builds the play and pause button, so on a video opened without the controls
        // ever being shown that idea is still the one it started with, and every press would
        // read as a video that is not playing and ask for it to be played again.
        Boolean playing = PlaybackPauser.isPlaying();
        if (playing == null) {
            playing = VideoState.getCurrent() == VideoState.PLAYING;
        }

        return playing ? PlaybackPauser.pause() : PlaybackPauser.play();
    }

    /**
     * Starts hiding the controls as soon as a playback key is pressed. Waiting until key-up lets
     * YouTube draw the overlay once before the shortcut action is dispatched.
     */
    static void preparePlayPause() {
        hideControls();
    }

    /**
     * Seeks by the length chosen in the settings.
     */
    static void seek(boolean forward) {
        hideControls();
        final long offsetMs = Settings.KEYBOARD_SHORTCUT_SEEK_LENGTH.get().milliseconds;
        VideoInformation.seekToRelative(forward ? offsetMs : -offsetMs);
    }

    /**
     * Moves about a frame, stopping playback first so that the picture stays where it was put.
     */
    static void step(boolean forward) {
        if (VideoState.getCurrent() == VideoState.PLAYING) {
            PlaybackPauser.pause();
        }

        hideControls();
        VideoInformation.seekToRelative(forward ? STEP_MS : -STEP_MS);
    }

    static void seekToFraction(int tenths) {
        final long length = VideoInformation.getVideoLength();
        if (length <= 0) {
            return;
        }

        hideControls();
        VideoInformation.seekTo(length * tenths / 10);
    }

    static void seekToStart() {
        hideControls();
        VideoInformation.seekTo(0);
    }

    static void seekToEnd() {
        final long length = VideoInformation.getVideoLength();
        if (length <= 0) {
            return;
        }

        hideControls();
        // Not the very end, which is the player deciding the video finished rather than a seek.
        VideoInformation.seekTo(Math.max(0, length - 1_000));
    }

    static void changeSpeed(boolean faster) {
        final float current = VideoInformation.getPlaybackSpeed();
        final float wanted = faster ? current + SPEED_STEP : current - SPEED_STEP;
        final float clamped = Math.max(SPEED_MINIMUM,
                Math.min(VideoInformation.PLAYBACK_SPEED_MAXIMUM, wanted));

        if (clamped != current) {
            VideoInformation.setPlaybackSpeed(clamped);
            Logger.printDebug(() -> "Playback speed set to " + clamped);
        }
    }

    /**
     * Speeds playback up for as long as a key is held down, and puts it back on release.
     *
     * @param holding    Whether the key is still down.
     * @param multiplier How much faster playback runs while it is.
     */
    static void holdSpeed(boolean holding, float multiplier) {
        if (holding) {
            if (speedBeforeHold != null) {
                return;
            }

            final float before = VideoInformation.getPlaybackSpeed();
            final float held = Math.min(VideoInformation.PLAYBACK_SPEED_MAXIMUM,
                    before * multiplier);
            if (held == before) {
                return;
            }

            speedBeforeHold = before;
            VideoInformation.setPlaybackSpeed(held);
            Logger.printDebug(() -> "Holding playback at " + held + ", was " + before);
            return;
        }

        Float before = speedBeforeHold;
        if (before == null) {
            return;
        }

        speedBeforeHold = null;
        VideoInformation.setPlaybackSpeed(before);
        Logger.printDebug(() -> "Playback speed put back to " + before);
    }

    /**
     * @return Whether playback is currently sped up because a key is being held.
     */
    static boolean isHoldingSpeed() {
        return speedBeforeHold != null;
    }

    static void changeVolume(boolean up) {
        AudioManager audio = audioManager();
        if (audio == null) {
            return;
        }

        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                up ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER,
                AudioManager.FLAG_SHOW_UI);
    }

    /**
     * Silences the stream the player uses, rather than the player itself, because that is the only
     * mute the app offers a way into.
     */
    static void toggleMute() {
        AudioManager audio = audioManager();
        if (audio == null) {
            return;
        }

        audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI);
    }

    /** How often to check whether the expanding miniplayer has reached the full player. */
    private static final int EXPAND_FULLSCREEN_ATTEMPTS = 25;
    private static final long EXPAND_FULLSCREEN_RETRY_MS = 100;

    static void toggleFullscreen() {
        PlayerType type = PlayerType.getCurrent();
        Logger.printDebug(() -> "Keyboard F: player=" + type);
        if (type == PlayerType.WATCH_WHILE_FULLSCREEN) {
            OpenVideosFullscreenHookPatch.exitFullscreenMode();
        } else if (type == PlayerType.WATCH_WHILE_MINIMIZED) {
            if (expandMiniplayer()) {
                enterFullscreenAfterExpansion(EXPAND_FULLSCREEN_ATTEMPTS);
            }
        } else {
            OpenVideosFullscreenHookPatch.enterFullscreenMode();
        }
    }

    private static void enterFullscreenAfterExpansion(int attemptsRemaining) {
        PlayerType type = PlayerType.getCurrent();
        if (type == PlayerType.WATCH_WHILE_MAXIMIZED) {
            Logger.printDebug(() -> "Keyboard F: miniplayer expanded, entering fullscreen");
            OpenVideosFullscreenHookPatch.enterFullscreenMode();
        } else if (attemptsRemaining > 0) {
            Utils.runOnMainThreadDelayed(
                    () -> enterFullscreenAfterExpansion(attemptsRemaining - 1),
                    EXPAND_FULLSCREEN_RETRY_MS);
        } else {
            Logger.printDebug(() -> "Keyboard F: expansion timed out at player=" + type);
        }
    }

    /**
     * Opens search, by pressing the button in the bar at the top.
     *
     * <p>The toolbar names its buttons by the order they were built, which changes with whether
     * there is a cast device around, so the button is looked for by the word the app itself puts
     * on it instead.
     */
    static void openSearch() {
        Views.clickByDescription("menu_search");
    }

    static void playNext() {
        Views.click("player_control_next_button_touch_area");
    }

    static void playPrevious() {
        Views.click("player_control_previous_button_touch_area");
    }

    /**
     * Puts the player away into the corner, or brings it back out.
     *
     * <p>Going back is what shrinks the player, and there is no button for it. Coming back out is
     * a press on the small player, which is the only thing it answers to.
     */
    static void toggleMiniplayer() {
        PlayerType type = PlayerType.getCurrent();
        Logger.printDebug(() -> "Keyboard I: player=" + type);

        if (type == PlayerType.WATCH_WHILE_MINIMIZED) {
            expandMiniplayer();
            return;
        }

        // Only from maximized. Going back out of full screen leaves full screen rather than
        // shrinking the player, which is not what was asked for.
        if (type != PlayerType.WATCH_WHILE_MAXIMIZED) {
            Logger.printDebug(() -> "Not shrinking the player, it is " + type);
            return;
        }

        Activity activity = Utils.getActivity();
        if (activity != null) {
            activity.onBackPressed();
        }
    }

    private static boolean expandMiniplayer() {
        boolean expanded = Views.tap("modern_miniplayer_expand")
                || Views.tap("player_overlays")
                || MiniplayerPatch.expandModernMiniplayer();
        Logger.printDebug(() -> "Keyboard miniplayer expansion requested=" + expanded);
        return expanded;
    }

    /**
     * Reloads the feed, the way pulling it down does.
     *
     * <p>The layout the feed hangs in already reloads, spinner and all, when it receives the
     * refresh key, so that key is handed to it. The feeds build that layout in code without an
     * identifier, so it is found by its class, which keeps its name.
     *
     * @return Whether a reload was asked for.
     */
    static boolean refreshFeed() {
        for (View view : Views.byClassName("androidx.swiperefreshlayout.widget.SwipeRefreshLayout")) {
            // The feeds of the other tabs stay in the window while they are not on screen.
            if (!view.isShown()) {
                continue;
            }

            if (view.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_REFRESH))) {
                Logger.printDebug(() -> "Reloading the feed");
                return true;
            }
        }

        Logger.printDebug(() -> "No feed on screen to reload");
        return false;
    }

    /**
     * Keeps the controls away when the viewer asked for this with the keyboard, since they reached
     * for the shortcut rather than for the buttons.
     */
    private static void hideControls() {
        if (Settings.KEYBOARD_SHORTCUTS_HIDE_CONTROLS.get()) {
            PlayerControlsHider.hideFor(HIDE_CONTROLS_MS);
        }
    }

    @Nullable
    private static AudioManager audioManager() {
        Activity activity = Utils.getActivity();
        if (activity == null) {
            return null;
        }

        return (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
    }
}
