/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 * Additional adaptations from https://github.com/itolkien/morphe-universal-captions
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.captions;

import android.os.SystemClock;
import android.view.View;

import androidx.annotation.Nullable;

import java.util.concurrent.atomic.AtomicLong;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.EnumSetting;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.captions.PreferredCaptionLanguagePatch.SubtitleManagerInterface;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;

@SuppressWarnings("unused")
public class AutoCaptionsPatch {

    /**
     * Player view of the regular player or the Shorts player.
     */
    public interface CaptionHost {
        // Methods are added during patching.
        boolean patch_isShortsCaptionHost();
    }

    /**
     * Playback session of a player.
     */
    public interface CaptionSession {
        // Methods are added during patching.

        /**
         * @return The player of this session, or null if the session has none or several.
         */
        @Nullable
        VideoInformation.PlaybackController patch_getCaptionPlayer();
    }

    /**
     * Player that a subtitle manager belongs to.
     */
    enum CaptionScope {
        /** The manager has no session, or it is not the current session of its player. */
        NOT_OWNED,
        /** The player view of the session is not attached to a regular or Shorts player. */
        UNKNOWN,
        REGULAR,
        SHORTS;

        boolean isKnown() {
            return this == REGULAR || this == SHORTS;
        }
    }

    public enum AutoCaptionsStyle {
        DEFAULT,
        BOTH_ENABLED,
        BOTH_DISABLED,
        WITH_VOLUME_ONLY,
        WITHOUT_VOLUME_ONLY,
        INHERIT;

        boolean disableAutoCaptions(boolean original, boolean automaticSelection) {
            return this == DEFAULT || this == INHERIT || !automaticSelection
                    ? original : this != BOTH_ENABLED && this != WITH_VOLUME_ONLY;
        }

        boolean allowsForcedCaptions() {
            return this != BOTH_DISABLED;
        }

        boolean disableMuteAutoCaptions(boolean original) {
            return switch (this) {
                case DEFAULT, INHERIT -> original;
                case BOTH_ENABLED, WITHOUT_VOLUME_ONLY -> true;
                case BOTH_DISABLED, WITH_VOLUME_ONLY -> false;
            };
        }
    }

    private static final AtomicLong captionGuardUntil = new AtomicLong(Long.MAX_VALUE);

    /**
     * Reason of a caption track selection, when YouTube selects the track itself
     * because the caption tracks of a video are loaded. The selections of the user have other reasons.
     */
    static final int SELECTION_REASON_TRACKS_LOADED = 2;

    // The player CC button uses the default selection type with this dispatch reason.
    private static final int SELECTION_REASON_USER = 1;

    /**
     * Reason of the caption track selection that is being applied, set on the main thread
     * before {@link #disableAutoCaptions(boolean)} is called for it.
     */
    private static int captionSelectionReason;

    public enum ManualVisibility {
        LEGACY, UNSET, ON, OFF;

        static ManualVisibility migrateShorts(AutoCaptionsStyle previous) {
            return switch (previous) {
                case BOTH_ENABLED -> ON;
                case BOTH_DISABLED -> OFF;
                default -> UNSET;
            };
        }

        boolean enableDefaultSelection(AutoCaptionsStyle mode, boolean original) {
            return original || this == ON || (this != OFF && mode == AutoCaptionsStyle.BOTH_ENABLED);
        }

        boolean disableCaptions(AutoCaptionsStyle mode, boolean original, boolean automaticSelection) {
            return switch (this) {
                case ON -> false;
                case OFF -> true;
                default -> mode.disableAutoCaptions(original, automaticSelection);
            };
        }

        boolean disableCaptionsForReason(AutoCaptionsStyle mode, boolean original, boolean automaticSelection,
                                         int reason) {
            return isManualSelection(reason) ? original : disableCaptions(mode, original, automaticSelection);
        }

        boolean useMuteAutoCaptions(AutoCaptionsStyle mode, boolean original) {
            return switch (this) {
                case ON, OFF -> false;
                default -> mode.disableMuteAutoCaptions(original);
            };
        }
    }

    private static boolean shortsInFront() {
        return VideoInformation.isShortsPlayerInFront()
                && PlayerType.getCurrent() != PlayerType.WATCH_WHILE_PICTURE_IN_PICTURE;
    }

    static ManualVisibility rememberedVisibility() {
        return rememberedVisibility(shortsInFront());
    }

    static ManualVisibility rememberedVisibility(boolean shortsPlayer) {
        if (!shortsPlayer) return Settings.VIDEO_CAPTION_VISIBILITY.get();
        ManualVisibility shorts = Settings.SHORTS_CAPTION_VISIBILITY.get();
        return shorts == ManualVisibility.LEGACY
                ? ManualVisibility.migrateShorts(Settings.SHORTS_AUTO_CAPTIONS_STYLE.get()) : shorts;
    }

    /**
     * The player scope is hooked in 21.30+, together with the known caption languages.
     */
    private static boolean hasCaptionScope(SubtitleManagerInterface manager) {
        return manager instanceof KnownCaptionLanguages.Dispatcher;
    }

    static CaptionScope captionScope(SubtitleManagerInterface manager) {
        Object nativeSession = manager.patch_getCaptionNativeSession();
        if (!(nativeSession instanceof CaptionSession session)) return CaptionScope.NOT_OWNED;
        VideoInformation.PlaybackController controller = session.patch_getCaptionPlayer();
        if (controller == null) return CaptionScope.NOT_OWNED;
        try {
            if (controller.patch_getCaptionSession() != nativeSession) return CaptionScope.NOT_OWNED;
        } catch (NullPointerException ex) {
            // The current session getter of the player fails while the player is released.
            Logger.printDebug(() -> "Player has no current caption session", ex);
            return CaptionScope.NOT_OWNED;
        }

        CaptionScope scope = CaptionScope.UNKNOWN;
        for (View view = controller.patch_getCaptionHostView(); view != null;
                view = view.getParent() instanceof View parent ? parent : null) {
            if (view instanceof CaptionHost host) {
                // A Shorts player view can contain a reused regular player view.
                if (host.patch_isShortsCaptionHost()) return CaptionScope.SHORTS;
                scope = CaptionScope.REGULAR;
            }
        }
        return scope;
    }

    /**
     * Injection point.
     * Called before the playback session patch restores the caption visibility of a saved session.
     *
     * @param nativeEnabled If YouTube selects a caption track when the video loads.
     */
    public static boolean enableRememberedCaptions(boolean nativeEnabled, SubtitleManagerInterface manager) {
        try {
            if (!hasCaptionScope(manager)) {
                return nativeEnabled || rememberedVisibility() == ManualVisibility.ON;
            }
            CaptionScope scope = captionScope(manager);
            return scope.isKnown()
                    ? rememberedVisibility(scope == CaptionScope.SHORTS)
                            .enableDefaultSelection(Settings.AUTO_CAPTIONS_STYLE.get(), nativeEnabled)
                    : nativeEnabled;
        } catch (Exception ex) {
            Logger.printException(() -> "enableRememberedCaptions failure", ex);
            return nativeEnabled;
        }
    }

    public static boolean hasRememberedChoice(boolean shorts) {
        ManualVisibility visibility = rememberedVisibility(shorts);
        return visibility == ManualVisibility.ON || visibility == ManualVisibility.OFF;
    }

    static boolean shouldRestoreRememberedTrack(int reason, SubtitleManagerInterface manager) {
        // The native manager also dispatches a null track to clear its state, with reason 0.
        if (reason != SELECTION_REASON_TRACKS_LOADED) return false;
        if (!hasCaptionScope(manager)) return rememberedVisibility() == ManualVisibility.ON;
        CaptionScope scope = captionScope(manager);
        return scope.isKnown() && rememberedVisibility(scope == CaptionScope.SHORTS) == ManualVisibility.ON;
    }

    static boolean isManualSelection(int reason) {
        return reason == SELECTION_REASON_USER;
    }

    static int selectionReason() {
        return captionSelectionReason;
    }

    static void rememberManualChoice(boolean enabled, String source, SubtitleManagerInterface manager) {
        final boolean shorts;
        if (hasCaptionScope(manager)) {
            CaptionScope scope = captionScope(manager);
            if (!scope.isKnown()) return;
            shorts = scope == CaptionScope.SHORTS;
        } else {
            shorts = shortsInFront();
        }
        EnumSetting<ManualVisibility> setting = shorts
                ? Settings.SHORTS_CAPTION_VISIBILITY : Settings.VIDEO_CAPTION_VISIBILITY;
        ManualVisibility choice = enabled ? ManualVisibility.ON : ManualVisibility.OFF;
        if (setting.get() != choice) {
            setting.save(choice);
            if (CaptionPlaybackTrace.enabled()) CaptionPlaybackTrace.ccMemory(source, choice.name(), shorts);
        }
    }

    public static void resetRememberedChoices() {
        resetRememberedChoice(false);
        resetRememberedChoice(true);
    }

    public static void resetRememberedChoice(boolean shorts) {
        EnumSetting<ManualVisibility> setting = shorts
                ? Settings.SHORTS_CAPTION_VISIBILITY : Settings.VIDEO_CAPTION_VISIBILITY;
        setting.save(ManualVisibility.UNSET);
        if (CaptionPlaybackTrace.enabled()) {
            CaptionPlaybackTrace.ccMemory("visibility-menu", ManualVisibility.UNSET.name(), shorts);
        }
    }

    /**
     * Injection point.
     */
    public static void setCaptionSelectionReason(int reason) {
        captionSelectionReason = reason;
    }

    /**
     * Injection point.
     */
    public static boolean disableAutoCaptions(boolean original) {
        return disableAutoCaptions(original, captionSelectionReason, rememberedVisibility());
    }

    private static boolean disableAutoCaptions(boolean original, int reason, ManualVisibility memory) {
        AutoCaptionsStyle style = Settings.AUTO_CAPTIONS_STYLE.get();
        // After the guard window (150ms), respect the user's manual CC button toggle.
        // The guard starts only when a player is created, and the Shorts reuse their player,
        // so the track that YouTube selects for every next Short is found by the reason of the selection.
        final boolean automaticSelection = reason == SELECTION_REASON_TRACKS_LOADED
                || SystemClock.uptimeMillis() < captionGuardUntil.get();
        boolean disabled = memory.disableCaptionsForReason(style, original, automaticSelection, reason);
        if (CaptionPlaybackTrace.enabled()) {
            CaptionPlaybackTrace.ccDecision("cc-auto", style + " memory=" + memory
                    + " automatic=" + automaticSelection + " reason=" + reason, original, disabled);
        }
        return disabled;
    }

    /** Applies the optional known-language rule after the existing CC visibility policy. */
    public static boolean disableAutoCaptionsForTrack(KnownCaptionLanguages.Dispatcher dispatcher,
            KnownCaptionLanguages.Event event, PreferredCaptionLanguagePatch.CaptionTrackInterface track,
            boolean original, boolean forced) {
        final int reason = event.patch_captionSelectionReason();
        if (!(dispatcher instanceof SubtitleManagerInterface manager)) return original;
        CaptionScope scope = captionScope(manager);
        if (scope == CaptionScope.NOT_OWNED) return original;
        Boolean shorts = KnownCaptionLanguages.selectionUsesShorts(dispatcher, event,
                scope.isKnown() ? scope == CaptionScope.SHORTS : null);
        // The global style still applies to a player whose view is not known yet.
        ManualVisibility memory = shorts == null ? ManualVisibility.UNSET : rememberedVisibility(shorts);
        boolean disabled = disableAutoCaptions(original, reason, memory);
        try {
            return KnownCaptionLanguages.filter(disabled, dispatcher, event, track, forced,
                    reason, shorts, memory);
        } catch (Exception ex) {
            Logger.printException(() -> "Could not apply known caption languages", ex);
            return disabled;
        }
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
        AutoCaptionsStyle style = Settings.AUTO_CAPTIONS_STYLE.get();
        boolean shown = hasForcedTrack && style.allowsForcedCaptions();
        if (CaptionPlaybackTrace.enabled()) {
            CaptionPlaybackTrace.ccDecision("cc-forced", style.name(), hasForcedTrack, shown);
        }
        return shown;
    }

    /**
     * Injection point.
     * <p>
     * Note: 'captionGuardUntil' field check is not needed here
     * because it's only related to 'disableAutoCaptions()' method
     * in order to prevent auto-captioning with volume enabled
     */
    public static boolean disableMuteAutoCaptions(boolean original) {
        return rememberedVisibility().useMuteAutoCaptions(Settings.AUTO_CAPTIONS_STYLE.get(), original);
    }

    /**
     * Injection point.
     * Called before {@link #disableAutoCaptions(boolean)}.
     */
    public static void newVideoStarted(VideoInformation.PlaybackController ignoredPlayerController) {
        captionGuardUntil.set(Long.MAX_VALUE);
    }

    /**
     * Injection point.
     * Called after {@link #disableAutoCaptions(boolean)}.
     */
    public static void videoInformationLoaded() {
        // Repeated loaded events must not re-lock a video after its initial guard expired.
        captionGuardUntil.compareAndSet(Long.MAX_VALUE, SystemClock.uptimeMillis() + 150);
    }
}
