/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5993
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.keyboard;

import android.os.SystemClock;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Keeps the player controls hidden after a shortcut that would make the player show them.
 */
@SuppressWarnings("unused")
public final class PlayerControlsHider {

    public interface PlayerControls {
        // Method is added during patching.
        void patch_hideControls();
    }

    /**
     * How long after a shortcut the player cannot show its controls.
     */
    private static final long HIDE_CONTROLS_MILLISECONDS = 1200;

    private static WeakReference<PlayerControls> controlsRef = new WeakReference<>(null);

    /**
     * Uptime the player can show its controls again.
     */
    private static long hideControlsUntil;

    private PlayerControlsHider() {
    }

    private static boolean isEnabled() {
        return Settings.KEYBOARD_SHORTCUTS.get() && Settings.KEYBOARD_SHORTCUTS_HIDE_CONTROLS.get();
    }

    /**
     * Injection point.
     * Called each time before the player shows its controls.
     *
     * @return If the player should not show the controls.
     */
    public static boolean preventShowingControls(PlayerControls controls) {
        try {
            if (!isEnabled()) {
                return false;
            }

            if (controlsRef.get() != controls) {
                controlsRef = new WeakReference<>(controls);
            }

            return SystemClock.uptimeMillis() < hideControlsUntil;
        } catch (Exception ex) {
            Logger.printException(() -> "preventShowingControls failure", ex);
            return false;
        }
    }

    /**
     * Hides controls that are already shown, and prevents showing them for a short time.
     */
    static void hideControls() {
        if (!isEnabled()) {
            return;
        }

        hideControlsUntil = SystemClock.uptimeMillis() + HIDE_CONTROLS_MILLISECONDS;

        PlayerControls controls = controlsRef.get();
        if (controls != null) {
            controls.patch_hideControls();
        }
    }
}
