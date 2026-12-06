/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.keyboard;

import android.app.Activity;
import android.view.KeyEvent;

import java.util.HashSet;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Keyboard shortcuts for the player.
 *
 * <p>The app answers to five keys of its own: space plays and pauses, the arrows seek ten seconds,
 * alt and an arrow moves a chapter, C turns captions on and off, and control on its own opens the
 * app's list of shortcuts. Everything here is either a key the app ignores or one of those five
 * behaving the way a person coming from the website expects.
 *
 * <p>Reached from the activity before anything on screen sees the key, so a shortcut works wherever
 * the focus happens to be. That is also why typing is checked for first: a person writing a comment
 * is pressing K to write a K. What counts as writing is {@link TypingFocus}, which also has the
 * job of noticing when the writing is over.
 *
 * <p>Two keys are answered over a text field all the same: control on its own, which nobody writes
 * with, and escape, which says the writing is finished.
 */
@SuppressWarnings("unused")
public final class KeyboardShortcutsPatch {

    /**
     * How much faster playback runs while space is held down.
     */
    private static final float HOLD_SPEED_MULTIPLIER = 2f;

    /**
     * Whether space is down, so that letting it go can tell a hold from a press.
     */
    private static boolean spaceHeld;

    /**
     * The keys whose press was seen, so that a release can tell whether it was.
     */
    private static final Set<Integer> pressedKeys = new HashSet<>();

    /**
     * Whether the key being answered is a release whose press never arrived, in which case the
     * release is what the shortcut is acted on.
     *
     * <p>A key is only a shortcut once the activity sees it, and the input method is asked first:
     * around a change of window, such as going full screen, it still has the field it was last
     * given and takes the press for it. The release comes through, and answering that is the
     * difference between a shortcut that misses every time the player is opened and one that
     * does not.
     */
    private static boolean pressWasTaken;

    private KeyboardShortcutsPatch() {
    }

    /**
     * Injection point.
     *
     * <p>Called for every key the activity receives, before the view under the focus sees it.
     *
     * @return Whether the key was acted on, in which case the app does not see it.
     */
    public static boolean handleKeyEvent(Activity activity, KeyEvent event) {
        try {
            if (event == null || !Settings.KEYBOARD_SHORTCUTS.get()) {
                return false;
            }

            TypingFocus.watch(activity);

            final int keyCode = event.getKeyCode();
            pressWasTaken = pressWasTaken(event, keyCode);
            if (keyCode == KeyEvent.KEYCODE_CTRL_LEFT || keyCode == KeyEvent.KEYCODE_CTRL_RIGHT) {
                // Answered before asking whether somebody is writing, because control on its own
                // is never part of what they are writing, and the list of shortcuts the app opens
                // for it is as unwanted over a search field as it is anywhere else.
                //
                // Swallowing the key does not stop control being part of a chord: whether control
                // is down is read from the meta state of the other key, which the system fills in
                // whether or not anything saw control arrive.
                final boolean swallow = !Settings.KEYBOARD_SHORTCUTS_SHOW_LIST.get();
                if (isFirstPress(event)) {
                    Logger.printDebug(() -> describe(event)
                            + (swallow ? " swallowed" : " passed on"));
                }
                return swallow;
            }

            if (TypingFocus.isTyping(activity)) {
                if (keyCode == KeyEvent.KEYCODE_ESCAPE) {
                    // The app does nothing with escape, and somebody who is done writing has no
                    // other way of saying so without reaching for the screen.
                    if (isFirstPress(event)) {
                        TypingFocus.leave(activity);
                    }
                    return true;
                }

                // Not logged. Every keystroke of a comment would come through here.
                return false;
            }

            final boolean handled = dispatch(event);
            if (handled || isFirstPress(event)) {
                Logger.printDebug(() -> describe(event) + (handled ? " handled" : " passed on"));
            }
            return handled;
        } catch (Exception ex) {
            Logger.printException(() -> "Handling a key event failed", ex);
            return false;
        } finally {
            pressWasTaken = false;
        }
    }

    /**
     * Remembers which keys are down, and answers whether this is the release of one whose press
     * was never seen.
     */
    private static boolean pressWasTaken(KeyEvent event, int keyCode) {
        if (event.getAction() != KeyEvent.ACTION_UP) {
            if (event.getRepeatCount() == 0) {
                pressedKeys.add(keyCode);
            }
            return false;
        }

        if (pressedKeys.remove(keyCode)) {
            return false;
        }

        Logger.printDebug(() -> KeyEvent.keyCodeToString(keyCode)
                + " was released without its press arriving, answering the release");
        return true;
    }

    private static boolean dispatch(KeyEvent event) {
        final int keyCode = event.getKeyCode();

        // Alt and an arrow is the app moving a chapter, which is worth keeping.
        if (event.isAltPressed()) {
            return false;
        }

        if (event.hasModifiers(KeyEvent.META_CTRL_ON)) {
            return control(event, keyCode);
        }

        if (event.hasModifiers(KeyEvent.META_SHIFT_ON)) {
            return shifted(event, keyCode);
        }

        if (event.hasNoModifiers()) {
            return unmodified(event, keyCode);
        }

        // Meta chords belong to the system.
        return false;
    }

    /**
     * Shortcuts that work anywhere in the app rather than only over a video, which is why these do
     * not ask whether a video is open.
     */
    private static boolean control(KeyEvent event, int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_F:
                if (!Settings.KEYBOARD_SHORTCUT_SEARCH.get()) {
                    return false;
                }
                if (isFirstPress(event)) {
                    ShortcutActions.openSearch();
                }
                return true;

            case KeyEvent.KEYCODE_R:
                if (!Settings.KEYBOARD_SHORTCUT_REFRESH.get()) {
                    return false;
                }
                if (isFirstPress(event)) {
                    ShortcutActions.refreshFeed();
                }
                return true;

            default:
                return false;
        }
    }

    private static boolean shifted(KeyEvent event, int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_PERIOD:
            case KeyEvent.KEYCODE_COMMA:
                if (!enabled(Settings.KEYBOARD_SHORTCUT_SPEED)) {
                    return false;
                }
                // Not repeated. Held down it would run through every speed there is.
                if (isFirstPress(event)) {
                    ShortcutActions.changeSpeed(keyCode == KeyEvent.KEYCODE_PERIOD);
                }
                return true;

            case KeyEvent.KEYCODE_N:
            case KeyEvent.KEYCODE_P:
                if (!enabled(Settings.KEYBOARD_SHORTCUT_NEXT_PREVIOUS)) {
                    return false;
                }
                if (isFirstPress(event)) {
                    if (keyCode == KeyEvent.KEYCODE_N) {
                        ShortcutActions.playNext();
                    } else {
                        ShortcutActions.playPrevious();
                    }
                }
                return true;

            default:
                return false;
        }
    }

    private static boolean unmodified(KeyEvent event, int keyCode) {
        if (keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_9) {
            if (!enabled(Settings.KEYBOARD_SHORTCUT_PERCENTAGE)) {
                return false;
            }
            if (isFirstPress(event)) {
                ShortcutActions.seekToFraction(keyCode - KeyEvent.KEYCODE_0);
            }
            return true;
        }

        switch (keyCode) {
            case KeyEvent.KEYCODE_SPACE:
                return space(event);

            case KeyEvent.KEYCODE_K:
                if (!enabled(Settings.KEYBOARD_SHORTCUT_PLAY_PAUSE)) {
                    return false;
                }
                if (isFirstPress(event)) {
                    ShortcutActions.togglePlayPause();
                }
                return true;

            case KeyEvent.KEYCODE_J:
            case KeyEvent.KEYCODE_L:
                if (!enabled(Settings.KEYBOARD_SHORTCUT_SEEK)) {
                    return false;
                }
                // Repeats, so that holding the key keeps seeking.
                if (isPress(event)) {
                    ShortcutActions.seek(keyCode == KeyEvent.KEYCODE_L);
                }
                return true;

            case KeyEvent.KEYCODE_COMMA:
            case KeyEvent.KEYCODE_PERIOD:
                if (!enabled(Settings.KEYBOARD_SHORTCUT_STEP)) {
                    return false;
                }
                if (isPress(event)) {
                    ShortcutActions.step(keyCode == KeyEvent.KEYCODE_PERIOD);
                }
                return true;

            case KeyEvent.KEYCODE_MOVE_HOME:
            case KeyEvent.KEYCODE_MOVE_END:
                if (!enabled(Settings.KEYBOARD_SHORTCUT_START_END)) {
                    return false;
                }
                if (isFirstPress(event)) {
                    if (keyCode == KeyEvent.KEYCODE_MOVE_HOME) {
                        ShortcutActions.seekToStart();
                    } else {
                        ShortcutActions.seekToEnd();
                    }
                }
                return true;

            case KeyEvent.KEYCODE_M:
                if (!enabled(Settings.KEYBOARD_SHORTCUT_MUTE)) {
                    return false;
                }
                if (isFirstPress(event)) {
                    ShortcutActions.toggleMute();
                }
                return true;

            case KeyEvent.KEYCODE_F:
                if (!enabled(Settings.KEYBOARD_SHORTCUT_FULLSCREEN)) {
                    return false;
                }
                if (isFirstPress(event)) {
                    ShortcutActions.toggleFullscreen();
                }
                return true;

            case KeyEvent.KEYCODE_I:
                if (!enabled(Settings.KEYBOARD_SHORTCUT_MINIPLAYER)) {
                    return false;
                }
                if (isFirstPress(event)) {
                    ShortcutActions.toggleMiniplayer();
                }
                return true;

            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                // The arrows move the focus everywhere else in the app, so they are only taken
                // while a video is open and only when this was asked for.
                if (!enabled(Settings.KEYBOARD_SHORTCUT_VOLUME)) {
                    return false;
                }
                if (isPress(event)) {
                    ShortcutActions.changeVolume(keyCode == KeyEvent.KEYCODE_DPAD_UP);
                }
                return true;

            default:
                return false;
        }
    }

    /**
     * Space held down speeds playback up, and space pressed plays and pauses.
     *
     * <p>The app acts on every repeat the keyboard sends, which is why holding space runs through
     * play and pause over and over. Both actions are taken over together rather than only the
     * hold, because letting the press through would pause the video the moment a hold began.
     */
    private static boolean space(KeyEvent event) {
        if (!enabled(Settings.KEYBOARD_SHORTCUT_HOLD_SPEED)) {
            return false;
        }

        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            spaceHeld = true;
            if (event.getRepeatCount() == 0) {
                ShortcutActions.preparePlayPause();
            }
            if (event.getRepeatCount() > 0) {
                ShortcutActions.holdSpeed(true, HOLD_SPEED_MULTIPLIER);
            }
            return true;
        }

        // A release whose press never arrived is acted on rather than handed back, which is what
        // keeps the controls off the screen: the app answers a release it was given by playing or
        // pausing, and it does that without asking whether the controls should be shown.
        spaceHeld = false;

        if (ShortcutActions.isHoldingSpeed()) {
            ShortcutActions.holdSpeed(false, HOLD_SPEED_MULTIPLIER);
            return true;
        }

        // Handing the key back when playback could not be reached leaves the app to play and
        // pause it the way it always did. It never saw the press, so it acts on the release.
        return ShortcutActions.togglePlayPause();
    }

    /**
     * @return Whether the shortcut is turned on and there is a video for it to act on.
     */
    private static boolean enabled(BooleanSetting setting) {
        return setting.get() && ShortcutActions.playerIsOpen();
    }

    private static boolean isPress(KeyEvent event) {
        return event.getAction() == KeyEvent.ACTION_DOWN || pressWasTaken;
    }

    private static boolean isFirstPress(KeyEvent event) {
        return pressWasTaken || (isPress(event) && event.getRepeatCount() == 0);
    }

    private static String describe(KeyEvent event) {
        StringBuilder description = new StringBuilder();
        description.append(event.getAction() == KeyEvent.ACTION_DOWN ? "Down " : "Up ")
                .append(KeyEvent.keyCodeToString(event.getKeyCode()));

        if (event.isCtrlPressed()) description.append(" +ctrl");
        if (event.isShiftPressed()) description.append(" +shift");
        if (event.isAltPressed()) description.append(" +alt");
        if (event.getRepeatCount() > 0) description.append(" repeat ").append(event.getRepeatCount());

        return description.toString();
    }
}
