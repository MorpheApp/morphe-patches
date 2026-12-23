/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3907
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import androidx.annotation.Nullable;

import app.morphe.extension.youtube.patches.MiniplayerPatch;
import app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerType;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public class CaptionsInPipPatch {

    private static final String CAPTIONS_OVERLAY = "player_overlay_caption";

    /**
     * Injection point. Called while in picture-in-picture, where YouTube hides most player overlays.
     */
    public static boolean isPipActive(String overlayName) {
        return !CaptionsActive.captions() || !CAPTIONS_OVERLAY.equals(overlayName) || !Settings.CAPTIONS_IN_PIP.get();
    }

    static boolean shouldHideInPip(@Nullable String overlayName, boolean pipActive, boolean captionsInPip) {
        return pipActive && !captionsInPip && CAPTIONS_OVERLAY.equals(overlayName);
    }

    /**
     * Injection point. Called with the player state picture-in-picture flag after
     * {@link #isPipActive(String)} rewrote it, so it is false for captions when the setting is on.
     */
    public static boolean hideInPipState(String overlayName, boolean pipActive) {
        return CaptionsActive.captions() && shouldHideInPip(overlayName, pipActive, Settings.CAPTIONS_IN_PIP.get());
    }

    /**
     * Injection point. The overlay's own layout state can precede the player type callback.
     * Only change the caption overlay in a compact player, and hide it while the fullscreen player
     * is dragged. Never change the track.
     */
    public static boolean overlayVisible(String overlayName, @Nullable Enum<?> layout, boolean nativeAllowed) {
        if (!CaptionsActive.captions() || layout == null || !CAPTIONS_OVERLAY.equals(overlayName)) return nativeAllowed;
        final boolean allowed;
        switch (layout.name()) {
            case "MINIMIZED", "WATCH_WHILE_MINIMIZED" -> allowed = showInMiniplayer();
            case "WATCH_WHILE_PICTURE_IN_PICTURE" -> allowed = Settings.CAPTIONS_IN_PIP.get();
            // Used for the entire drag, no matter how far the player is moved. A server flag
            // decides if YouTube itself shows captions during the drag.
            case "SLIDING_MAXIMIZED_FULLSCREEN", "WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN" ->
                    allowed = nativeAllowed && !Settings.HIDE_CAPTIONS_ON_FULLSCREEN_DRAG.get();
            default -> {
                return nativeAllowed;
            }
        }
        CaptionPlaybackTrace.overlayGate(layout, nativeAllowed, allowed);
        return allowed;
    }

    static boolean showInMiniplayer() {
        // YouTube can report a minimized layout even while Android is in PiP.
        if (CaptionVideoGeometry.isCaptionPictureInPicture()) return Settings.CAPTIONS_IN_PIP.get();
        return Settings.CAPTIONS_IN_MINIPLAYER.get()
                && supportsCaptions(MiniplayerPatch.getCurrentMiniplayerType());
    }

    // Minimal clips the player to a thumbnail. Minimal 2 draws the title and controls
    // over the entire strip. Both report the full bar as the caption viewport.
    static boolean supportsCaptions(MiniplayerType type) {
        return switch (type) {
            case DISABLED, MINIMAL, MINIMAL_BAR, MINIMAL_BAR_2 -> false;
            default -> true;
        };
    }

    /**
     * Injection point. The current caption track can be set again when entering or leaving
     * picture-in-picture, which clears the caption on screen until the next one.
     */
    public static boolean isCurrentTrack(@Nullable Object track, @Nullable Object currentTrack) {
        return CaptionsActive.captions() && Settings.CAPTIONS_IN_PIP.get() && track != null && track.equals(currentTrack);
    }
}
