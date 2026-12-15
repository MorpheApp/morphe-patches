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

import static app.morphe.extension.youtube.patches.captions.CaptionVisibility.SELECTION_REASON_TRACKS_LOADED;

import app.morphe.extension.youtube.patches.captions.CaptionVisibility.AutoCaptionsStyle;
import app.morphe.extension.youtube.patches.captions.CaptionVisibility.ManualVisibility;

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

    /** A zero-initialized deadline on the native controller (21.30+). */
    public interface CaptionStartup {
        long patch_getCaptionStartupDeadline();
        void patch_setCaptionStartupDeadline(long deadline);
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

    private static final long STARTUP_GRACE_MS = 150;
    private static final AtomicLong legacyCaptionGuardUntil = new AtomicLong(Long.MAX_VALUE);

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

    @Nullable
    private static VideoInformation.PlaybackController captionPlayer(SubtitleManagerInterface manager) {
        Object nativeSession = manager.patch_getCaptionNativeSession();
        if (!(nativeSession instanceof CaptionSession session)) return null;
        VideoInformation.PlaybackController controller = session.patch_getCaptionPlayer();
        return ownsSession(controller, nativeSession) ? controller : null;
    }

    static boolean ownsSession(@Nullable VideoInformation.PlaybackController controller, Object session) {
        try {
            return controller != null && controller.patch_getCaptionSession() == session;
        } catch (NullPointerException ex) {
            // The current session getter of the player fails while the player is released.
            Logger.printDebug(() -> "Player has no current caption session", ex);
            return false;
        }
    }

    static CaptionScope captionScope(SubtitleManagerInterface manager) {
        return captionScope(captionPlayer(manager));
    }

    private static CaptionScope captionScope(@Nullable VideoInformation.PlaybackController controller) {
        if (controller == null) return CaptionScope.NOT_OWNED;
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
    public static boolean disableAutoCaptions(int reason, boolean original) {
        return disableAutoCaptions(original, reason, rememberedVisibility(),
                SystemClock.uptimeMillis() < legacyCaptionGuardUntil.get());
    }

    private static boolean disableAutoCaptions(boolean original, int reason, ManualVisibility memory, boolean startup) {
        AutoCaptionsStyle style = Settings.AUTO_CAPTIONS_STYLE.get();
        final boolean automaticSelection = reason == SELECTION_REASON_TRACKS_LOADED || startup;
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
        boolean disabled = original;
        try {
            final int reason = event.patch_captionSelectionReason();
            if (!(dispatcher instanceof SubtitleManagerInterface manager)) return original;
            VideoInformation.PlaybackController controller = captionPlayer(manager);
            if (controller == null || KnownCaptionLanguages.selectionNonce(event.patch_captionPlaybackNonce(),
                    dispatcher.patch_captionPlaybackNonce()) == null) return original;
            CaptionScope scope = captionScope(controller);
            if (!scope.isKnown()) return original;
            final boolean shorts = KnownCaptionLanguages.selectionUsesShorts(dispatcher, event, scope == CaptionScope.SHORTS);
            ManualVisibility memory = rememberedVisibility(shorts);
            final boolean startup = controller instanceof CaptionStartup player && inStartup(player, SystemClock.uptimeMillis());
            disabled = disableAutoCaptions(original, reason, memory, startup);
            return KnownCaptionLanguages.filter(disabled, dispatcher, event, track, forced,
                    reason, shorts, memory);
        } catch (Exception ex) {
            Logger.printException(() -> "disableAutoCaptionsForTrack failure", ex);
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

    /** Listener creation has no player scope. Never freeze a foreground player's manual choice here. */
    public static boolean enableMuteListener(boolean original) {
        return Settings.AUTO_CAPTIONS_STYLE.get().disableMuteAutoCaptions(original);
    }

    /** Injection point before the native mute selection, including the unmute clear on Shorts. */
    public static boolean ignoreMuteSelection(KnownCaptionLanguages.Dispatcher dispatcher, int reason) {
        if (reason != CaptionVisibility.SELECTION_REASON_MUTE
                || !(dispatcher instanceof SubtitleManagerInterface manager)) return false;
        try {
            CaptionScope scope = captionScope(manager);
            return scope.isKnown() && !rememberedVisibility(scope == CaptionScope.SHORTS)
                    .useMuteAutoCaptions(Settings.AUTO_CAPTIONS_STYLE.get(), true);
        } catch (RuntimeException ex) {
            Logger.printException(() -> "ignoreMuteSelection failure", ex);
            return false;
        }
    }

    /** Hosts before 21.30 lack a verified controller-scoped dispatch. */
    public static boolean disableMuteAutoCaptions(boolean original) {
        return rememberedVisibility().useMuteAutoCaptions(Settings.AUTO_CAPTIONS_STYLE.get(), original);
    }

    /**
     * Injection point.
     * Called before {@link #disableAutoCaptions(int, boolean)}.
     */
    public static void newVideoStarted(VideoInformation.PlaybackController ignoredPlayerController) {
        legacyCaptionGuardUntil.set(Long.MAX_VALUE);
    }

    /**
     * Injection point.
     * Called after {@link #disableAutoCaptions(int, boolean)}.
     */
    public static void videoInformationLoaded() {
        // Repeated loaded events must not re-lock a video after its initial guard expired.
        legacyCaptionGuardUntil.compareAndSet(Long.MAX_VALUE, SystemClock.uptimeMillis() + STARTUP_GRACE_MS);
    }

    /** Injection point for the native ready callback that supplies its controller (21.30+). */
    public static synchronized void videoInformationLoaded(@Nullable Object controller) {
        if (controller instanceof CaptionStartup player && player.patch_getCaptionStartupDeadline() == 0) {
            player.patch_setCaptionStartupDeadline(SystemClock.uptimeMillis() + STARTUP_GRACE_MS);
        }
    }

    static boolean inStartup(CaptionStartup player, long uptime) {
        final long deadline = player.patch_getCaptionStartupDeadline();
        return deadline == 0 || uptime < deadline;
    }
}
