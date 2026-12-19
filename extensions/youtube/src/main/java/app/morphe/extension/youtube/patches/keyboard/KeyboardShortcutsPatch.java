/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5993
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.keyboard;

import android.app.Activity;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.util.SparseBooleanArray;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewTreeObserver;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Keyboard shortcuts for the player, with the same keys as the website.
 * <p>
 * The app itself only uses space, the left and right arrows (with alt to change the chapter), C
 * for captions, and control to show its list of shortcuts.
 */
@SuppressWarnings("unused")
public final class KeyboardShortcutsPatch {

    public enum SeekLength {
        SECONDS_5(5),
        SECONDS_10(10),
        SECONDS_15(15),
        SECONDS_30(30),
        SECONDS_60(60);

        final long milliseconds;

        SeekLength(int seconds) {
            milliseconds = seconds * 1000L;
        }
    }

    /**
     * The keys that are held down, and if the press of the key was used for a shortcut.
     */
    private static final SparseBooleanArray pressedKeys = new SparseBooleanArray();

    /**
     * The last pressed key if holding it down repeats the shortcut, otherwise an unknown key.
     */
    private static int repeatKeyCode = KeyEvent.KEYCODE_UNKNOWN;

    private static WeakReference<View> watchedWindowRef = new WeakReference<>(null);

    private KeyboardShortcutsPatch() {
    }

    /**
     * Injection point.
     */
    public static void onSetMetadata(MediaSession session, @Nullable MediaMetadata metadata) {
        // Does not check the setting, otherwise turning on the setting while a video is open
        // has no session until the next video.
        ShortcutActions.setMediaSession(session);
    }

    /**
     * Injection point.
     * Called for every key of the activity, before the app and the focused view receive it.
     *
     * @return If the key was used, and the app should not receive it.
     */
    public static boolean handleKeyEvent(Activity activity, KeyEvent event) {
        try {
            if (!Settings.KEYBOARD_SHORTCUTS.get()) {
                return false;
            }

            watchWindow(activity);

            final boolean used = switch (event.getAction()) {
                case KeyEvent.ACTION_DOWN -> onKeyDown(activity, event);
                case KeyEvent.ACTION_UP -> onKeyUp(activity, event);
                default -> false;
            };

            if (used) {
                // Activity.dispatchKeyEvent reports the user interaction, and is not called.
                activity.onUserInteraction();
            }
            return used;
        } catch (Exception ex) {
            Logger.printException(() -> "handleKeyEvent failure", ex);
            return false;
        }
    }

    private static void watchWindow(Activity activity) {
        View window = activity.getWindow().getDecorView();
        if (watchedWindowRef.get() == window) {
            return;
        }
        watchedWindowRef = new WeakReference<>(window);

        ViewTreeObserver observer = window.getViewTreeObserver();
        // The release of a key can be lost if another window, such as a dialog, gets the focus.
        observer.addOnWindowFocusChangeListener(hasFocus -> {
            try {
                if (!hasFocus) {
                    pressedKeys.clear();
                    ShortcutActions.stopHoldSpeed();
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onWindowFocusChanged failure", ex);
            }
        });

        WeakReference<Activity> activityRef = new WeakReference<>(activity);
        observer.addOnPreDrawListener(() -> {
            try {
                Activity watchedActivity = activityRef.get();
                if (watchedActivity != null && Settings.KEYBOARD_SHORTCUTS.get()) {
                    TypingFocus.releaseAbandonedTextField(watchedActivity);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onPreDraw failure", ex);
            }
            return true;
        });
    }

    private static boolean onKeyDown(Activity activity, KeyEvent event) {
        final int keyCode = event.getKeyCode();

        if (event.getRepeatCount() > 0 && pressedKeys.indexOfKey(keyCode) >= 0) {
            final boolean used = pressedKeys.get(keyCode);
            if (used && keyCode == repeatKeyCode) {
                repeatShortcut(activity, keyCode);
            }
            return used;
        }

        final boolean used = runShortcut(activity, event);
        pressedKeys.put(keyCode, used);
        repeatKeyCode = used && event.hasNoModifiers() ? keyCode : KeyEvent.KEYCODE_UNKNOWN;
        return used;
    }

    private static boolean onKeyUp(Activity activity, KeyEvent event) {
        final int keyCode = event.getKeyCode();
        final boolean canceled = event.isCanceled();

        final boolean used;
        if (pressedKeys.indexOfKey(keyCode) >= 0) {
            used = pressedKeys.get(keyCode);
            pressedKeys.delete(keyCode);
        } else {
            // The input method can take the press for the text field it last had, such as when
            // the player just opened or changed to fullscreen. Only the release arrives here,
            // so use that instead.
            used = !canceled && runShortcut(activity, event);
        }

        if (used && keyCode == KeyEvent.KEYCODE_SPACE
                // Space plays or pauses when released, unless it was held.
                && !ShortcutActions.stopHoldSpeed() && !canceled
                && ShortcutActions.isVideoOpen()) {
            ShortcutActions.togglePlayPause();
        }

        return used;
    }

    /**
     * @return If the key is a shortcut, and the shortcut could be used.
     */
    private static boolean runShortcut(Activity activity, KeyEvent event) {
        final int keyCode = event.getKeyCode();

        if (keyCode == KeyEvent.KEYCODE_CTRL_LEFT || keyCode == KeyEvent.KEYCODE_CTRL_RIGHT) {
            // Keys pressed together with control still have the control modifier.
            return !Settings.KEYBOARD_SHORTCUTS_SHOW_LIST.get();
        }

        if (TypingFocus.isTyping(activity)) {
            if (keyCode != KeyEvent.KEYCODE_ESCAPE) {
                return false;
            }
            TypingFocus.leaveTextField(activity);
            return true;
        }

        // The modifiers must match exactly. Alt with an arrow changes the chapter in the app,
        // and the meta key is for shortcuts of the system.
        final boolean used;
        if (event.hasNoModifiers()) {
            used = ShortcutActions.isVideoOpen() && runPlayerShortcut(activity, keyCode);
        } else if (event.hasModifiers(KeyEvent.META_SHIFT_ON)) {
            used = ShortcutActions.isVideoOpen() && runShiftShortcut(activity, keyCode);
        } else if (event.hasModifiers(KeyEvent.META_CTRL_ON)) {
            used = runControlShortcut(activity, keyCode);
        } else {
            used = false;
        }

        if (used) {
            Logger.printDebug(() -> "Used shortcut: " + event);
        }
        return used;
    }

    private static boolean runPlayerShortcut(Activity activity, int keyCode) {
        if (keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_9) {
            return Settings.KEYBOARD_SHORTCUT_PERCENTAGE.get()
                    && ShortcutActions.seekToTenth(keyCode - KeyEvent.KEYCODE_0);
        }

        return switch (keyCode) {
            case KeyEvent.KEYCODE_SPACE -> Settings.KEYBOARD_SHORTCUT_HOLD_SPEED.get()
                    && ShortcutActions.prepareTogglePlayPause();
            case KeyEvent.KEYCODE_K -> Settings.KEYBOARD_SHORTCUT_PLAY_PAUSE.get()
                    && ShortcutActions.togglePlayPause();
            case KeyEvent.KEYCODE_MOVE_HOME -> Settings.KEYBOARD_SHORTCUT_START_END.get()
                    && ShortcutActions.seekToTenth(0);
            case KeyEvent.KEYCODE_MOVE_END -> Settings.KEYBOARD_SHORTCUT_START_END.get()
                    && ShortcutActions.seekToTenth(10);
            case KeyEvent.KEYCODE_M -> Settings.KEYBOARD_SHORTCUT_MUTE.get()
                    && ShortcutActions.toggleMute(activity);
            case KeyEvent.KEYCODE_F -> Settings.KEYBOARD_SHORTCUT_FULLSCREEN.get()
                    && ShortcutActions.toggleFullscreen(activity);
            case KeyEvent.KEYCODE_I -> Settings.KEYBOARD_SHORTCUT_MINIPLAYER.get()
                    && ShortcutActions.toggleMiniplayer(activity);
            case KeyEvent.KEYCODE_J, KeyEvent.KEYCODE_L -> Settings.KEYBOARD_SHORTCUT_SEEK.get()
                    && ShortcutActions.seek(keyCode == KeyEvent.KEYCODE_L);
            case KeyEvent.KEYCODE_COMMA, KeyEvent.KEYCODE_PERIOD -> Settings.KEYBOARD_SHORTCUT_STEP.get()
                    && ShortcutActions.step(keyCode == KeyEvent.KEYCODE_PERIOD);
            case KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> Settings.KEYBOARD_SHORTCUT_VOLUME.get()
                    && ShortcutActions.changeVolume(activity, keyCode == KeyEvent.KEYCODE_DPAD_UP);
            default -> false;
        };
    }

    private static boolean runShiftShortcut(Activity activity, int keyCode) {
        return switch (keyCode) {
            case KeyEvent.KEYCODE_COMMA, KeyEvent.KEYCODE_PERIOD -> Settings.KEYBOARD_SHORTCUT_SPEED.get()
                    && ShortcutActions.changeSpeed(keyCode == KeyEvent.KEYCODE_PERIOD);
            case KeyEvent.KEYCODE_N -> Settings.KEYBOARD_SHORTCUT_NEXT_PREVIOUS.get()
                    && ShortcutActions.playNext(activity);
            case KeyEvent.KEYCODE_P -> Settings.KEYBOARD_SHORTCUT_NEXT_PREVIOUS.get()
                    && ShortcutActions.playPrevious(activity);
            default -> false;
        };
    }

    /**
     * These shortcuts do not need an open video.
     */
    private static boolean runControlShortcut(Activity activity, int keyCode) {
        return switch (keyCode) {
            case KeyEvent.KEYCODE_F -> Settings.KEYBOARD_SHORTCUT_SEARCH.get()
                    && ShortcutActions.openSearch(activity);
            case KeyEvent.KEYCODE_R -> Settings.KEYBOARD_SHORTCUT_REFRESH.get()
                    && ShortcutActions.refreshFeed(activity);
            default -> false;
        };
    }

    /**
     * Called while a key that was used for a shortcut without modifiers is held down.
     */
    private static void repeatShortcut(Activity activity, int keyCode) {
        if (!ShortcutActions.isVideoOpen()) {
            return;
        }

        switch (keyCode) {
            case KeyEvent.KEYCODE_SPACE -> ShortcutActions.startHoldSpeed();
            case KeyEvent.KEYCODE_J, KeyEvent.KEYCODE_L ->
                    ShortcutActions.seek(keyCode == KeyEvent.KEYCODE_L);
            case KeyEvent.KEYCODE_COMMA, KeyEvent.KEYCODE_PERIOD ->
                    ShortcutActions.step(keyCode == KeyEvent.KEYCODE_PERIOD);
            case KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN ->
                    ShortcutActions.changeVolume(activity, keyCode == KeyEvent.KEYCODE_DPAD_UP);
        }
    }
}
