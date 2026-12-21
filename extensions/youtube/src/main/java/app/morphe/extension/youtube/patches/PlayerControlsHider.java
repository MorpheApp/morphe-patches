/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Keeps the player controls off the screen while a patch is driving playback.
 *
 * <p>The player shows its controls in answer to being paused or seeked, and that is wanted when a
 * person reached for them and unwanted when something else asked for the change. Rather than hide
 * them once they are up, the player is answered when it asks itself whether to show them at all.
 * Nothing is left in a changed state afterwards, and there is no frame in which they are on screen.
 */
public final class PlayerControlsHider {

    /**
     * Whether the controls should still be kept out of the way.
     */
    public interface Condition {
        boolean stillHiding();
    }

    /**
     * The player's own controls, reached through a method added to it while patching.
     */
    public interface Overlay {
        void patch_hideControlsOverlay();
    }

    /**
     * What the player is asked before it shows its controls.
     */
    private static Condition condition = () -> false;

    /**
     * When the answer goes back to being the player's own, whatever the condition says.
     *
     * <p>A condition that is never cleared, because the state it watches was left behind by a
     * video that has since gone, must not take the controls away for the rest of the session.
     */
    private static long suppressUntilMs;

    private static WeakReference<Overlay> overlayRef = new WeakReference<>(null);

    private PlayerControlsHider() {
    }

    /**
     * Injection point.
     *
     * <p>Called before the player shows its controls, whatever asked for them.
     *
     * @return Whether the player should leave them where they are.
     */
    public static boolean shouldSuppressControls() {
        try {
            if (SystemClock.uptimeMillis() >= suppressUntilMs) {
                return false;
            }

            if (!condition.stillHiding()) {
                // Whatever was driving playback has finished, so nothing is waiting on the window
                // to run out. Ending it here means a later show is answered without a second call.
                suppressUntilMs = 0;
                return false;
            }

            Logger.printDebug(() -> "Kept the player controls out of a patched change");
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "Deciding whether to show the player controls failed", ex);
            return false;
        }
    }

    /**
     * Injection point.
     */
    public static void setControlsOverlay(Overlay overlay) {
        if (overlayRef.get() != overlay) {
            overlayRef = new WeakReference<>(overlay);
        }
    }

    /**
     * Keeps the controls off the screen for as long as {@code condition} holds, and no longer than
     * {@code maximumMs} whatever it answers.
     *
     * <p>Safe to call again while one is running: the window is extended and the new condition
     * takes over.
     */
    public static void hideWhile(Condition condition, long maximumMs) {
        PlayerControlsHider.condition = condition;
        suppressUntilMs = Math.max(suppressUntilMs, SystemClock.uptimeMillis() + maximumMs);

        // Controls the person opened before the patch took over are theirs, but leaving them up
        // would cover the picture for as long as the window lasts, which is what asked for them to
        // be hidden in the first place.
        hideNow();
    }

    /**
     * Keeps the controls off the screen for a fixed length of time.
     */
    public static void hideFor(long durationMs) {
        hideWhile(() -> true, durationMs);
    }

    /**
     * Takes the controls off the screen now, the same way the player does when they time out.
     */
    public static void hideNow() {
        @Nullable Overlay overlay = overlayRef.get();
        if (overlay == null) {
            // The player has not shown its controls yet, so there are none to take away.
            return;
        }

        Utils.runOnMainThreadNowOrLater(() -> {
            try {
                overlay.patch_hideControlsOverlay();
            } catch (Exception ex) {
                Logger.printException(() -> "Hiding the player controls failed", ex);
            }
        });
    }
}
