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

import android.os.SystemClock;
import android.view.View;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.ViewParents;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.captions.CaptionChannelMemory.Choice;
import app.morphe.extension.youtube.patches.captions.CaptionVisibility.AutoCaptionsStyle;
import app.morphe.extension.youtube.patches.captions.CaptionVisibility.ManualVisibility;
import app.morphe.extension.youtube.patches.captions.PreferredCaptionLanguagePatch.CaptionTrackInterface;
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

    /**
     * Last automatic selection of the regular player. YouTube can select the captions before the channel
     * of the video is known, and the selection is then dispatched again if the channel has another choice.
     *
     * @param appliedChoice Choice of the channel that was used for the selection.
     */
    private record PendingChannelVisibility(
            WeakReference<KnownCaptionLanguages.Dispatcher> dispatcher,
            WeakReference<Object> catalog,
            KnownCaptionLanguages.Event event,
            String nonce,
            @Nullable String videoId,
            @Nullable Boolean appliedChoice) {}

    @Nullable
    private static PendingChannelVisibility pendingChannelVisibility;

    /**
     * Registers the observers once, and only if they are needed. Unit tests cannot load VideoInformation.
     */
    private static final class ChannelObservers {
        static {
            // Posted, so the app has finished loading the information of the video.
            VideoInformation.onChannelIdChange.addObserver(
                    ignored -> Utils.runOnMainThread(AutoCaptionsPatch::reapplyPendingChannelVisibility));
            VideoInformation.onVideoIdChange.addObserver(
                    ignored -> Utils.runOnMainThread(AutoCaptionsPatch::reapplyPendingChannelVisibility));
        }

        static void ensureRegistered() {
            // Triggers class initialization once.
        }
    }

    private static boolean shortsInFront() {
        return VideoInformation.isShortsPlayerInFront()
                && PlayerType.getCurrent() != PlayerType.WATCH_WHILE_PICTURE_IN_PICTURE;
    }

    private static AutoCaptionsStyle style(boolean shorts) {
        AutoCaptionsStyle regular = Settings.AUTO_CAPTIONS_STYLE.get();
        return shorts ? Settings.SHORTS_AUTO_CAPTIONS_STYLE.get().resolve(regular) : regular;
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
        if (!hasCaptionScope(manager)) return shortsInFront() ? CaptionScope.SHORTS : CaptionScope.REGULAR;
        return captionScope(captionPlayer(manager));
    }

    /**
     * @return If the manager belongs to the regular player, and that player is in front.
     */
    static boolean isRegularForeground(SubtitleManagerInterface manager) {
        if (!hasCaptionScope(manager)) return !shortsInFront();
        VideoInformation.PlaybackController controller = captionPlayer(manager);
        return controller != null && VideoInformation.isForegroundCaptionPlayer(controller)
                && captionScope(controller) == CaptionScope.REGULAR;
    }

    /**
     * @return The saved choice of the channel of the regular video in front.
     */
    static ManualVisibility channelVisibility(SubtitleManagerInterface manager) {
        return channelVisibility(manager, null);
    }

    static ManualVisibility channelVisibility(SubtitleManagerInterface manager,
                                              @Nullable CaptionTrackInterface track) {
        if (!CaptionChannelMemory.isVisibilityMemoryEnabled() || !isRegularForeground(manager)) {
            return ManualVisibility.UNSET;
        }
        Boolean saved = CaptionChannelMemory.get(Choice.VISIBILITY,
                CaptionChannelMemory.regularChannelId(captionVideoId(manager, track)));
        if (saved == null) return ManualVisibility.UNSET;
        return saved ? ManualVisibility.ON : ManualVisibility.OFF;
    }

    /**
     * @return If the channel of the regular video has captions saved as on.
     */
    public static boolean channelPrefersCaptionsOn() {
        return CaptionChannelMemory.isVisibilityMemoryEnabled()
                && Boolean.TRUE.equals(CaptionChannelMemory.get(Choice.VISIBILITY,
                        VideoInformation.getRegularChannelId()));
    }

    /**
     * @return Video that the captions of the manager belong to, or null if it has no captions.
     */
    @Nullable
    private static String captionVideoId(SubtitleManagerInterface manager,
                                         @Nullable CaptionTrackInterface track) {
        String id = PreferredCaptionLanguagePatch.trackVideo(track);
        if (id != null) return id;
        id = PreferredCaptionLanguagePatch.trackVideo(manager.patch_getSelectedCaptionTrack());
        if (id != null) return id;
        id = PreferredCaptionLanguagePatch.trackVideo(manager.patch_getCurrentAudioCaptionSource());
        if (id != null) return id;
        return PreferredCaptionLanguagePatch.trackVideo(
                PreferredCaptionLanguagePatch.firstDisplayableTrack(manager.patch_getDirectCaptionTracks()));
    }

    /**
     * Remembers an automatic selection, in case the channel of the video is not known yet.
     */
    static void observeAutomaticEvent(SubtitleManagerInterface manager, @Nullable CaptionTrackInterface track,
                                      KnownCaptionLanguages.Event event) {
        if (!CaptionChannelMemory.isVisibilityMemoryEnabled()
                || !(manager instanceof KnownCaptionLanguages.Dispatcher dispatcher)) {
            return;
        }
        final int reason = event.patch_captionSelectionReason();
        final boolean hasTrack = PreferredCaptionLanguagePatch.canDisplayTrack(track);
        // Only a track-load event can restore captions from null; reason 0 can still disable a track.
        if (reason != SELECTION_REASON_TRACKS_LOADED && !(hasTrack && reason == 0)) return;
        VideoInformation.PlaybackController controller = captionPlayer(manager);
        if (controller == null || captionScope(controller) != CaptionScope.REGULAR) return;
        String nonce = KnownCaptionLanguages.selectionNonce(event.patch_captionPlaybackNonce(),
                dispatcher.patch_captionPlaybackNonce());
        Object catalog = manager.patch_getCaptionCatalogIdentity();
        if (nonce == null || catalog == null) return;
        ChannelObservers.ensureRegistered();
        String videoId = captionVideoId(manager, track);
        Boolean appliedChoice = isRegularForeground(manager)
                ? CaptionChannelMemory.get(Choice.VISIBILITY, CaptionChannelMemory.regularChannelId(videoId))
                : null;
        synchronized (AutoCaptionsPatch.class) {
            pendingChannelVisibility = new PendingChannelVisibility(
                    new WeakReference<>(dispatcher), new WeakReference<>(catalog),
                    event, nonce, videoId, appliedChoice);
        }
    }

    static synchronized void clearPendingChannelVisibility(SubtitleManagerInterface manager) {
        if (pendingChannelVisibility != null && pendingChannelVisibility.dispatcher.get() == manager) {
            pendingChannelVisibility = null;
        }
    }

    private static void reapplyPendingChannelVisibility() {
        try {
            PendingChannelVisibility pending;
            synchronized (AutoCaptionsPatch.class) {
                pending = pendingChannelVisibility;
            }
            if (pending == null || !CaptionChannelMemory.isVisibilityMemoryEnabled()) return;
            KnownCaptionLanguages.Dispatcher dispatcher = pending.dispatcher.get();
            Object catalog = pending.catalog.get();
            if (!(dispatcher instanceof SubtitleManagerInterface manager) || catalog == null
                    || catalog != manager.patch_getCaptionCatalogIdentity()
                    || !pending.nonce.equals(dispatcher.patch_captionPlaybackNonce())
                    || !isRegularForeground(manager) || PreferredCaptionLanguagePatch.hasManualChoice(manager)) return;

            String channelId = CaptionChannelMemory.regularChannelId(pending.videoId);
            if (channelId == null) return;
            Boolean currentChoice = CaptionChannelMemory.get(Choice.VISIBILITY, channelId);
            if (Objects.equals(pending.appliedChoice, currentChoice)) return;
            synchronized (AutoCaptionsPatch.class) {
                if (pendingChannelVisibility != pending) return;
                pendingChannelVisibility = new PendingChannelVisibility(
                        pending.dispatcher, pending.catalog, pending.event, pending.nonce,
                        pending.videoId, currentChoice);
            }
            dispatcher.patch_dispatchCaptionEvent(pending.event);
        } catch (Exception ex) {
            Logger.printException(() -> "reapplyPendingChannelVisibility failure", ex);
        }
    }

    private static CaptionScope captionScope(@Nullable VideoInformation.PlaybackController controller) {
        if (controller == null) return CaptionScope.NOT_OWNED;
        CaptionScope scope = CaptionScope.UNKNOWN;
        for (View view = controller.patch_getCaptionHostView(); view != null; view = ViewParents.parentOf(view)) {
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
    public static boolean enableCaptionsOnLoad(boolean nativeEnabled, SubtitleManagerInterface manager) {
        if (!CaptionsActive.captions()) return nativeEnabled;
        try {
            CaptionScope scope = captionScope(manager);
            if (!scope.isKnown()) return nativeEnabled;
            return PreferredCaptionLanguagePatch.manualVisibility(manager)
                    .enableDefaultSelection(style(scope == CaptionScope.SHORTS), nativeEnabled);
        } catch (Exception ex) {
            Logger.printException(() -> "enableCaptionsOnLoad failure", ex);
            return nativeEnabled;
        }
    }

    static boolean shouldRestoreCaptionTrack(int reason, SubtitleManagerInterface manager) {
        // Reason 0 also clears native state. Only restore at an actual track load.
        return reason == SELECTION_REASON_TRACKS_LOADED && enableCaptionsOnLoad(false, manager);
    }

    /**
     * Injection point for hosts before 21.30.
     * Their dispatchers expose the manager but no player view.
     */
    public static boolean disableAutoCaptions(SubtitleManagerInterface manager, int reason, boolean original) {
        if (!CaptionsActive.captions()) return original;
        try {
            return disableAutoCaptions(original, reason, style(shortsInFront()),
                    PreferredCaptionLanguagePatch.manualVisibility(manager),
                    SystemClock.uptimeMillis() < legacyCaptionGuardUntil.get());
        } catch (RuntimeException ex) {
            Logger.printException(() -> "disableAutoCaptions failure", ex);
            return original;
        }
    }

    private static boolean disableAutoCaptions(boolean original, int reason, AutoCaptionsStyle style,
                                               ManualVisibility memory, boolean startup) {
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
            ManualVisibility memory = PreferredCaptionLanguagePatch.manualVisibility(manager, track);
            final boolean startup = controller instanceof CaptionStartup player && inStartup(player, SystemClock.uptimeMillis());
            disabled = disableAutoCaptions(original, reason, style(shorts), memory, startup);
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
     * @param manager        Subtitle manager that selects the track, used to find the player mode.
     * @param hasForcedTrack If the audio track of the video has a forced caption track.
     * @return If the forced caption track is shown.
     */
    public static boolean showForcedCaptions(SubtitleManagerInterface manager, boolean hasForcedTrack) {
        if (!CaptionsActive.captions()) return hasForcedTrack;
        if (!hasForcedTrack) return false;
        try {
            CaptionScope scope = captionScope(manager);
            if (!scope.isKnown()) return true;
            AutoCaptionsStyle style = style(scope == CaptionScope.SHORTS);
            // The CC button does not change forced captions, unless its choice is saved for the channel.
            ManualVisibility memory = channelVisibility(manager);
            final boolean shown = showForcedCaptions(style, memory);
            if (CaptionPlaybackTrace.enabled()) {
                CaptionPlaybackTrace.ccDecision("cc-forced", style + " memory=" + memory, true, shown);
            }
            return shown;
        } catch (RuntimeException ex) {
            Logger.printException(() -> "showForcedCaptions failure", ex);
            return true;
        }
    }

    static boolean showForcedCaptions(AutoCaptionsStyle style, ManualVisibility memory) {
        return switch (memory) {
            case ON -> true;
            case OFF -> false;
            case UNSET -> style.allowsForcedCaptions();
        };
    }

    /** This flag controls the Watch mute listener. Shorts has its own subscription. */
    public static boolean enableMuteListener(boolean original) {
        if (!CaptionsActive.captions()) return original;
        return style(false).disableMuteAutoCaptions(original);
    }

    /** Injection point before the native mute selection, including the unmute clear on Shorts. */
    public static boolean ignoreMuteSelection(KnownCaptionLanguages.Dispatcher dispatcher, int reason) {
        if (!CaptionsActive.captions() || reason != CaptionVisibility.SELECTION_REASON_MUTE
                || !(dispatcher instanceof SubtitleManagerInterface manager)) return false;
        try {
            CaptionScope scope = captionScope(manager);
            return scope.isKnown() && !PreferredCaptionLanguagePatch.manualVisibility(manager)
                    .useMuteAutoCaptions(style(scope == CaptionScope.SHORTS), true);
        } catch (RuntimeException ex) {
            Logger.printException(() -> "ignoreMuteSelection failure", ex);
            return false;
        }
    }

    /** Hosts before 21.30 lack a verified controller-scoped dispatch. */
    public static boolean disableMuteAutoCaptions(boolean original) {
        if (!CaptionsActive.captions()) return original;
        return style(shortsInFront()).disableMuteAutoCaptions(original);
    }

    /**
     * Injection point.
     * Called before {@link #disableAutoCaptions(SubtitleManagerInterface, int, boolean)}.
     */
    public static void newVideoStarted(VideoInformation.PlaybackController ignoredPlayerController) {
        if (!CaptionsActive.captions()) return;
        legacyCaptionGuardUntil.set(Long.MAX_VALUE);
    }

    /**
     * Injection point.
     * Called after {@link #disableAutoCaptions(SubtitleManagerInterface, int, boolean)}.
     */
    public static void videoInformationLoaded() {
        if (!CaptionsActive.captions()) return;
        // Repeated loaded events must not re-lock a video after its initial guard expired.
        legacyCaptionGuardUntil.compareAndSet(Long.MAX_VALUE, SystemClock.uptimeMillis() + STARTUP_GRACE_MS);
    }

    /** Injection point for the native ready callback that supplies its controller (21.30+). */
    public static synchronized void videoInformationLoaded(@Nullable Object controller) {
        if (!CaptionsActive.captions()) return;
        if (controller instanceof CaptionStartup player && player.patch_getCaptionStartupDeadline() == 0) {
            player.patch_setCaptionStartupDeadline(SystemClock.uptimeMillis() + STARTUP_GRACE_MS);
        }
    }

    static boolean inStartup(CaptionStartup player, long uptime) {
        final long deadline = player.patch_getCaptionStartupDeadline();
        return deadline == 0 || uptime < deadline;
    }
}
