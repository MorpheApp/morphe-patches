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

import app.morphe.extension.youtube.patches.captions.PreferredCaptionLanguagePatch.SubtitleManagerInterface;

import java.util.concurrent.atomic.AtomicLong;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.EnumSetting;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;

@SuppressWarnings("unused")
public class AutoCaptionsPatch {

    /** Implemented by the native Watch and Reel player views. */
    public interface CaptionHost {
        boolean patch_isShortsCaptionHost();
    }

    /** Exposes the native session's controller back-reference. */
    public interface CaptionSession {
        VideoInformation.PlaybackController patch_getCaptionPlayer();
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
    private static final int SELECTION_REASON_TRACKS_LOADED = 2;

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

    /** Returns -1 for a rejected owner, -2 for an owned but unclassified host, 0 for Watch, 1 for Shorts. */
    static int captionScope(SubtitleManagerInterface manager) {
        Object nativeSession = manager.patch_getCaptionNativeSession();
        if (!(nativeSession instanceof CaptionSession session)) return -1;
        var controller = session.patch_getCaptionPlayer();
        if (controller == null) return -1;
        try {
            if (controller.patch_getCaptionSession() != nativeSession) return -1;
        } catch (NullPointerException ignored) {
            // Some native getters dereference a cleared current-playback holder during teardown.
            return -1;
        }
        int scope = -2;
        for (View view = controller.patch_getCaptionHostView(); view != null;
                view = view.getParent() instanceof View parent ? parent : null) {
            if (view instanceof CaptionHost host) {
                // A Reel host may contain a reused Watch view.
                if (host.patch_isShortsCaptionHost()) return 1;
                scope = 0;
            }
        }
        return scope;
    }

    /** Called before the existing one-shot saved-session caption policy. */
    public static boolean enableRememberedCaptions(boolean nativeEnabled, Object source) {
        if (!(source instanceof KnownCaptionLanguages.Dispatcher)
                || !(source instanceof SubtitleManagerInterface manager)) {
            return nativeEnabled || rememberedVisibility() == ManualVisibility.ON;
        }
        int scope = captionScope(manager);
        return scope < 0 ? nativeEnabled : rememberedVisibility(scope == 1)
                .enableDefaultSelection(Settings.AUTO_CAPTIONS_STYLE.get(), nativeEnabled);
    }

    public static boolean hasRememberedChoice(boolean shorts) {
        ManualVisibility visibility = rememberedVisibility(shorts);
        return visibility == ManualVisibility.ON || visibility == ManualVisibility.OFF;
    }

    static boolean shouldRestoreRememberedTrack(int reason, SubtitleManagerInterface manager) {
        if (reason != SELECTION_REASON_TRACKS_LOADED) return false;
        if (!(manager instanceof KnownCaptionLanguages.Dispatcher)) return rememberedVisibility() == ManualVisibility.ON;
        int scope = captionScope(manager);
        return scope >= 0 && rememberedVisibility(scope == 1) == ManualVisibility.ON;
    }

    static boolean isManualSelection(int reason) {
        return reason == SELECTION_REASON_USER;
    }

    static int selectionReason() {
        return captionSelectionReason;
    }

    static void rememberManualChoice(boolean enabled, String source, SubtitleManagerInterface manager) {
        int scope = manager instanceof KnownCaptionLanguages.Dispatcher
                ? captionScope(manager) : shortsInFront() ? 1 : 0;
        if (scope < 0) return;
        boolean shorts = scope == 1;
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
        int scope = captionScope(manager);
        if (scope == -1) return original;
        Boolean shorts = KnownCaptionLanguages.selectionUsesShorts(dispatcher, event, scope == -2 ? null : scope == 1);
        // Global policies still apply to an owned player whose host is not yet classified.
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
