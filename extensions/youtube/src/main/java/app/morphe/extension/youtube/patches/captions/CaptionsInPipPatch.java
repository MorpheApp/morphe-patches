/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3907
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.app.Activity;
import android.view.View;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;

@SuppressWarnings("unused")
public class CaptionsInPipPatch {

    private static final String CAPTIONS_OVERLAY = "player_overlay_caption";

    /**
     * Injection point. Called while in picture-in-picture, where YouTube hides most player overlays.
     */
    public static boolean isPipActive(String overlayName) {
        return !(Settings.CAPTIONS_IN_PIP.get() && CAPTIONS_OVERLAY.equals(overlayName));
    }

    static boolean shouldHideInPip(String overlayName, boolean pipActive, boolean captionsInPip) {
        return pipActive && !captionsInPip && CAPTIONS_OVERLAY.equals(overlayName);
    }

    /**
     * Injection point. Called with the player state picture-in-picture flag after
     * {@link #isPipActive(String)} rewrote it, so it is false for captions when the setting is on.
     */
    public static boolean hideInPipState(String overlayName, boolean pipActive) {
        return shouldHideInPip(overlayName, pipActive, Settings.CAPTIONS_IN_PIP.get());
    }

    /**
     * Injection point. Used by versions before 21.41 that also give overlays the player type.
     *
     * @return If the overlay must be shown, even though the player type hides it.
     */
    public static boolean showInPip(String overlayName, Enum<?> playerType) {
        boolean show = !isPipActive(overlayName) && "WATCH_WHILE_PICTURE_IN_PICTURE".equals(playerType.name());
        if (CaptionPlaybackTrace.enabled() && CAPTIONS_OVERLAY.equals(overlayName)) {
            CaptionPlaybackTrace.legacyGate(playerType, show);
        }
        return show;
    }

    /**
     * Injection point. Used by versions before 21.41 that also give overlays the player type.
     *
     * @return If the captions overlay must be hidden in picture-in-picture while the setting is off,
     *         even though the player type shows it.
     */
    public static boolean hideInPip(String overlayName, Enum<?> playerType) {
        return shouldHideInPip(overlayName,
                "WATCH_WHILE_PICTURE_IN_PICTURE".equals(playerType.name()),
                Settings.CAPTIONS_IN_PIP.get());
    }

    static boolean shouldAllowMiniplayerCaptions(boolean nativeAllowed, boolean minimized,
                                                 boolean inPip, boolean captionsInMiniplayer) {
        return nativeAllowed || (captionsInMiniplayer && minimized && !inPip);
    }

    /** Called only for the native captions view at the watch player's attachment gate. */
    public static boolean allowMiniplayerCaptions(View overlay, boolean nativeAllowed) {
        boolean allowed = nativeAllowed;
        if (!allowed && PlayerType.getCurrent() == PlayerType.WATCH_WHILE_MINIMIZED) {
            Activity activity = Utils.getActivity();
            boolean inPip = activity == null || activity.isInPictureInPictureMode();
            allowed = shouldAllowMiniplayerCaptions(nativeAllowed, true, inPip,
                    Settings.CAPTIONS_IN_MINIPLAYER.get());
        }
        CaptionPlaybackTrace.miniplayerGate(overlay, nativeAllowed, allowed);
        return allowed;
    }

    /**
     * Injection point. The current caption track can be set again when entering or leaving
     * picture-in-picture, which clears the caption on screen until the next one.
     */
    public static boolean isCurrentTrack(@Nullable Object track, @Nullable Object currentTrack) {
        return Settings.CAPTIONS_IN_PIP.get() && track != null && track.equals(currentTrack);
    }
}
