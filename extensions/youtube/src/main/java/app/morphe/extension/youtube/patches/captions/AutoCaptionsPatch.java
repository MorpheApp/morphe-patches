/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5733
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.captions;

import android.os.SystemClock;

import java.util.concurrent.atomic.AtomicLong;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.EnumSetting;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.captions.PreferredCaptionLanguagePatch.CaptionTrackInterface;
import app.morphe.extension.youtube.patches.captions.PreferredCaptionLanguagePatch.SubtitleManagerInterface;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;

@SuppressWarnings("unused")
public class AutoCaptionsPatch {

    public enum AutoCaptionsStyle {
        DEFAULT,
        BOTH_ENABLED,
        BOTH_DISABLED,
        WITH_VOLUME_ONLY,
        WITHOUT_VOLUME_ONLY
    }

    /**
     * Captions the user turned on or off with the player. Remembered separately for videos and Shorts.
     */
    public enum ManualVisibility {
        UNSET,
        ON,
        OFF
    }

    private static final AtomicLong captionGuardUntil = new AtomicLong(Long.MAX_VALUE);

    /**
     * Reason of a caption track selection, when YouTube selects the track itself
     * because the caption tracks of a video are loaded. The selections of the user have other reasons.
     */
    private static final int SELECTION_REASON_TRACKS_LOADED = 2;

    /**
     * Reason of a caption track selection with the CC button of the player.
     */
    private static final int SELECTION_REASON_USER = 1;

    /**
     * Reason of a caption track selection when the caption tracks are cleared,
     * and when the audio track changes.
     */
    private static final int SELECTION_REASON_NONE = 0;

    /**
     * Reason of the caption track selection that is being applied, set on the main thread
     * before {@link #disableAutoCaptions(SubtitleManagerInterface, CaptionTrackInterface, boolean, boolean)}
     * is called for it.
     */
    private static int captionSelectionReason;

    private static boolean isShortsPlayer() {
        return VideoInformation.isShortsPlayerInFront()
                && PlayerType.getCurrent() != PlayerType.WATCH_WHILE_PICTURE_IN_PICTURE;
    }

    private static EnumSetting<ManualVisibility> visibilitySetting(boolean shorts) {
        return shorts ? Settings.SHORTS_CAPTION_VISIBILITY : Settings.VIDEO_CAPTION_VISIBILITY;
    }

    static ManualVisibility rememberedVisibility() {
        return visibilitySetting(isShortsPlayer()).get();
    }

    public static boolean hasRememberedChoice(boolean shorts) {
        return visibilitySetting(shorts).get() != ManualVisibility.UNSET;
    }

    public static void resetRememberedChoices() {
        resetRememberedChoice(false);
        resetRememberedChoice(true);
    }

    public static void resetRememberedChoice(boolean shorts) {
        visibilitySetting(shorts).resetToDefault();
    }

    static void rememberManualChoice(boolean enabled) {
        EnumSetting<ManualVisibility> setting = visibilitySetting(isShortsPlayer());
        ManualVisibility choice = enabled ? ManualVisibility.ON : ManualVisibility.OFF;
        if (setting.get() != choice) {
            Logger.printDebug(() -> "Remember captions turned " + choice + " for " + setting.key);
            setting.save(choice);
        }
    }

    /**
     * If YouTube cleared the default track because captions were turned off before,
     * the track is selected again if the user turned captions on.
     */
    static boolean shouldRestoreRememberedTrack() {
        // YouTube also selects no track to clear the caption tracks, with reason 0.
        return captionSelectionReason == SELECTION_REASON_TRACKS_LOADED
                && rememberedVisibility() == ManualVisibility.ON;
    }

    static boolean isManualSelection() {
        return captionSelectionReason == SELECTION_REASON_USER;
    }

    /**
     * Injection point.
     */
    public static void setCaptionSelectionReason(int reason) {
        captionSelectionReason = reason;
    }

    /**
     * Injection point.
     *
     * @param track    Caption track that is selected.
     * @param original If YouTube does not show the track.
     * @param forced   If the track is shown even with captions turned off.
     * @return If the track is not shown.
     */
    public static boolean disableAutoCaptions(SubtitleManagerInterface manager, CaptionTrackInterface track,
                                              boolean original, boolean forced) {
        try {
            final int reason = captionSelectionReason;
            if (reason == SELECTION_REASON_USER) {
                return original;
            }

            ManualVisibility visibility = rememberedVisibility();
            if (visibility != ManualVisibility.UNSET) {
                KnownCaptionLanguages.forgetHiddenTrack();
                return visibility == ManualVisibility.OFF;
            }

            boolean disabled = disableAutoCaptions(original);
            if (disabled || forced
                    || (reason != SELECTION_REASON_TRACKS_LOADED && reason != SELECTION_REASON_NONE)) {
                KnownCaptionLanguages.forgetHiddenTrack();
                return disabled;
            }

            return KnownCaptionLanguages.hideTrack(manager, track);
        } catch (Exception ex) {
            Logger.printException(() -> "disableAutoCaptions failure", ex);
            return original;
        }
    }

    private static boolean disableAutoCaptions(boolean original) {
        AutoCaptionsStyle style = Settings.AUTO_CAPTIONS_STYLE.get();
        if (style == AutoCaptionsStyle.DEFAULT) {
            return original;
        }

        // 'Always show' overrides a manual caption-off, including after the guard window.
        if (style == AutoCaptionsStyle.BOTH_ENABLED) {
            return false;
        }

        // After the guard window (150ms), respect the user's manual CC button toggle.
        // The guard starts only when a player is created, and the Shorts reuse their player,
        // so the track that YouTube selects for every next Short is found by the reason of the selection.
        if (SystemClock.uptimeMillis() >= captionGuardUntil.get()
                && captionSelectionReason != SELECTION_REASON_TRACKS_LOADED) {
            return original;
        }

        // When a video loads, force captions on or off based on setting.
        boolean wantCaptions = style == AutoCaptionsStyle.WITH_VOLUME_ONLY;
        return !wantCaptions;
    }

    /**
     * Injection point.
     * <p>
     * If no caption track is selected, YouTube still shows the caption track that the video marks as forced.
     *
     * @param hasForcedTrack If the audio track of the video has a forced caption track.
     * @return If the forced caption track is shown.
     */
    public static boolean showForcedCaptions(boolean hasForcedTrack) {
        return hasForcedTrack && Settings.AUTO_CAPTIONS_STYLE.get() != AutoCaptionsStyle.BOTH_DISABLED;
    }

    /**
     * Injection point.
     * <p>
     * Note: 'captionGuardUntil' field check is not needed here
     * because it's only related to 'disableAutoCaptions()' method
     * in order to prevent auto-captioning with volume enabled
     */
    public static boolean disableMuteAutoCaptions(boolean original) {
        // Captions the user turned on or off are not changed by the volume.
        if (rememberedVisibility() != ManualVisibility.UNSET) {
            return false;
        }

        AutoCaptionsStyle style = Settings.AUTO_CAPTIONS_STYLE.get();
        if (style == AutoCaptionsStyle.DEFAULT) {
            return original;
        }

        return style == AutoCaptionsStyle.BOTH_ENABLED || style == AutoCaptionsStyle.WITHOUT_VOLUME_ONLY;
    }

    /**
     * Injection point.
     * Called before {@link #disableAutoCaptions(SubtitleManagerInterface, CaptionTrackInterface, boolean, boolean)}.
     */
    public static void newVideoStarted(VideoInformation.PlaybackController ignoredPlayerController) {
        captionGuardUntil.set(Long.MAX_VALUE);
    }

    /**
     * Injection point.
     * Called after {@link #disableAutoCaptions(SubtitleManagerInterface, CaptionTrackInterface, boolean, boolean)}.
     */
    public static void videoInformationLoaded() {
        // Repeated loaded events must not re-lock a video after its initial guard expired.
        captionGuardUntil.compareAndSet(Long.MAX_VALUE, SystemClock.uptimeMillis() + 150);
    }
}
