/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3907
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import androidx.annotation.Nullable;

import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public class CaptionsInPipPatch {

    private static final String CAPTIONS_OVERLAY = "player_overlay_caption";

    /**
     * Injection point. Called while in picture-in-picture, where YouTube hides most player overlays.
     */
    public static boolean isPipActive(String overlayName) {
        return !(Settings.CAPTIONS_IN_PIP.get() && CAPTIONS_OVERLAY.equals(overlayName));
    }

    /**
     * Injection point. Used by versions before 21.41 that also give overlays the player type.
     *
     * Newer versions already show captions in the miniplayer, so the captions overlay is
     * also shown in the miniplayer.
     *
     * @return If the overlay must be shown, even though the player type hides it.
     */
    public static boolean showInPip(String overlayName, Enum<?> playerType) {
        if (!CAPTIONS_OVERLAY.equals(overlayName)) return false;
        String type = playerType.name();
        if ("WATCH_WHILE_MINIMIZED".equals(type)) return true;
        return !isPipActive(overlayName) && "WATCH_WHILE_PICTURE_IN_PICTURE".equals(type);
    }

    /**
     * Injection point. The current caption track can be set again when entering or leaving
     * picture-in-picture, which clears the caption on screen until the next one.
     */
    public static boolean isCurrentTrack(@Nullable Object track, @Nullable Object currentTrack) {
        return Settings.CAPTIONS_IN_PIP.get() && track != null && track.equals(currentTrack);
    }
}
