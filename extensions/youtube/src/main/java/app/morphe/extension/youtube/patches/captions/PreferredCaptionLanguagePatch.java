/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3566
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 * Additional adaptations from https://github.com/itolkien/morphe-universal-captions
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.AutoTranslateCaptionsPatch.getLanguageKey;
import static app.morphe.extension.youtube.patches.captions.AutoTranslateCaptionsPatch.normalizeLanguageCode;

import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiPredicate;
import java.util.function.Function;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public class PreferredCaptionLanguagePatch {

    /**
     * Interface to use obfuscated methods.
     */
    public interface SubtitleManagerInterface {
        /** Native track catalog installed for the current playback. */
        default Object patch_getCaptionCatalogIdentity() { return null; }
        /** Playback session of the manager. Added in 21.30+. */
        @Nullable
        default Object patch_getCaptionNativeSession() { return null; }
        // Methods are added during patching.

        /**
         * @return Direct caption tracks, including the disable and auto-translate pseudo options.
         *         Null if no video is loaded.
         */
        @Nullable
        List<CaptionTrackInterface> patch_getDirectCaptionTracks();

        /**
         * @return All caption tracks of the video, including the tracks of other audio tracks.
         *         Null if no video is loaded.
         */
        @Nullable
        List<CaptionTrackInterface> patch_getAllCaptionTracks();

        /**
         * @return Auto-translated caption tracks. Null if no video is loaded.
         */
        @Nullable
        List<CaptionTrackInterface> patch_getAutoTranslateCaptionTracks();

        /**
         * @return Original caption track YouTube translates captions of the current audio track from,
         *         otherwise the default caption track of the current audio track. Null if not available.
         */
        @Nullable
        CaptionTrackInterface patch_getCaptionTranslationSource();

        /**
         * @return Default caption track of the current audio track,
         *         independent of the source order of the translation menu. Null if not available.
         */
        @Nullable
        CaptionTrackInterface patch_getCurrentAudioCaptionSource();

        /** Whether the full caption audio catalog contains only the current, unlabelled audio entry. */
        default boolean patch_hasSingleUnlabelledCaptionAudio() {
            return false;
        }

        /**
         * Selects a track as the native player does for a default selection.
         * Added only for YouTube 21.10 and newer, where it is used.
         */
        @SuppressWarnings("EmptyMethod")
        default void patch_selectCaptionTrack(CaptionTrackInterface track) {
        }
    }

    /**
     * Interface to use obfuscated methods.
     */
    public interface CaptionTrackInterface {
        // Methods are added during patching.

        /**
         * @return Language code (e.g. "ko", "en"), or a pseudo option such as {@link #DISABLE_OPTION}.
         */
        String patch_getLanguageCode();

        /**
         * @return Track vss id (e.g. ".ko", "a.en", "t.ko"), or "-" for the disable option.
         */
        String patch_getVssId();

        /** Native video ID on targets with the known-language visibility patch. */
        @Nullable
        default String patch_getCaptionTrackVideoId() {
            return null;
        }
    }

    static final String DISABLE_OPTION = "DISABLE_CAPTIONS_OPTION";
    static final String AUTO_TRANSLATE_OPTION = "AUTO_TRANSLATE_CAPTIONS_OPTION";
    private static final String PREFERRED_TRACK_SELECT_TYPE = "PREFERRED_TRACK";

    /**
     * Time after a new video starts where explicit track selections are not considered user selections.
     */
    private static final long USER_SELECTION_GRACE_PERIOD_MILLISECONDS = 500;

    private static final AtomicBoolean userSelectedTrack = new AtomicBoolean(false);
    private static final AtomicLong userInteractionAllowedAt = new AtomicLong(Long.MAX_VALUE);
    private static volatile long videoStartTime;
    private static volatile WeakReference<SubtitleManagerInterface> activeManager = new WeakReference<>(null);
    private static volatile CaptionTrackInterface activeTrack;
    private static volatile String managerVideo;
    private static final ThreadLocal<Boolean> replayingSelection = new ThreadLocal<>();

    /**
     * Language of the caption track the player shows, or null if captions are off.
     */
    @Nullable
    private static volatile SelectedLanguage selectedLanguage;
    private record SelectedLanguage(String video, String language) {}

    @Nullable
    private static volatile String lastProgrammaticTrackLang;
    @Nullable
    private static volatile String lastProgrammaticTrackVss;

    /**
     * Restores a valid track when YouTube's shared CC state suppressed the default track.
     * The event still follows the native dispatch and loading path.
     */
    @Nullable
    public static CaptionTrackInterface restoreRememberedTrack(
            SubtitleManagerInterface subtitleManager, @Nullable CaptionTrackInterface track) {
        return restoreRememberedTrack(subtitleManager, track, AutoCaptionsPatch.selectionReason());
    }

    @Nullable
    public static CaptionTrackInterface restoreRememberedTrackForEvent(
            SubtitleManagerInterface subtitleManager, @Nullable CaptionTrackInterface track,
            KnownCaptionLanguages.Event event) {
        int reason = event.patch_captionSelectionReason();
        if (subtitleManager instanceof KnownCaptionLanguages.Dispatcher dispatcher) {
            String nonce = KnownCaptionLanguages.selectionNonce(event.patch_captionPlaybackNonce(),
                    dispatcher.patch_captionPlaybackNonce());
            CaptionPlaybackTrace.ccNativeSelection(dispatcher, reason, nonce != null, track != null);
            if (track == null && nonce != null) KnownCaptionLanguages.onNativeTrackCleared(dispatcher, nonce);
        }
        return restoreRememberedTrack(subtitleManager, track, reason);
    }

    @Nullable
    private static CaptionTrackInterface restoreRememberedTrack(
            SubtitleManagerInterface subtitleManager, @Nullable CaptionTrackInterface track, int reason) {
        try {
            if (Boolean.TRUE.equals(replayingSelection.get())) return track;
            if (AutoCaptionsPatch.isManualSelection(reason)) {
                if (track != null && AUTO_TRANSLATE_OPTION.equals(track.patch_getLanguageCode())) return track;
                boolean enabled = canDisplayTrack(track);
                AutoCaptionsPatch.rememberManualChoice(enabled, "player-button", subtitleManager);
                rememberSelectedLanguage(enabled ? track : null);
                if (CaptionPlaybackTrace.enabled()) CaptionPlaybackTrace.ccSelection(track, "player");
                return track;
            }
            if (canDisplayTrack(track)) return track;
            if (!AutoCaptionsPatch.shouldRestoreRememberedTrack(reason, subtitleManager)) return track;
            CaptionTrackInterface fallback = subtitleManager.patch_getCurrentAudioCaptionSource();
            if (!canDisplayTrack(fallback)) {
                fallback = firstDisplayableTrack(subtitleManager.patch_getDirectCaptionTracks());
            }
            return fallback == null ? track : getPreferredCaptionTrack(subtitleManager, fallback);
        } catch (Exception ex) {
            Logger.printException(() -> "restoreRememberedTrack failure", ex);
            return track;
        }
    }

    @Nullable
    static CaptionTrackInterface firstDisplayableTrack(@Nullable List<CaptionTrackInterface> tracks) {
        if (tracks != null) {
            for (CaptionTrackInterface track : tracks) {
                if (canDisplayTrack(track)) return track;
            }
        }
        return null;
    }

    static boolean canDisplayTrack(@Nullable CaptionTrackInterface track) {
        return track != null && !isExplicitlyDisabled(track)
                && !AUTO_TRANSLATE_OPTION.equals(track.patch_getLanguageCode());
    }

    /**
     * Injection point: Called after SubtitleManager.getDefaultCaptionTrack() at caller-site.
     */
    public static CaptionTrackInterface getPreferredCaptionTrack(
            SubtitleManagerInterface subtitleManager, @Nullable CaptionTrackInterface originalTrack) {
        CaptionTrackInterface selected = choosePreferredCaptionTrack(subtitleManager, originalTrack);
        rememberSelection(subtitleManager, selected);
        return selected;
    }

    private static CaptionTrackInterface choosePreferredCaptionTrack(
            SubtitleManagerInterface subtitleManager, @Nullable CaptionTrackInterface originalTrack) {
        try {
            // CC off guard: Preserve explicitly disabled caption option.
            if (isExplicitlyDisabled(originalTrack)) {
                return originalTrack;
            }

            String prefLang = CaptionLanguage.primaryPreference();
            if (CaptionOriginalLanguage.isVideoLanguage(prefLang) && !userSelectedTrack.get()) {
                String videoId = CaptionOriginalLanguage.videoId(originalTrack);
                String language = CaptionOriginalLanguage.forVideo(videoId);
                if (CaptionWidthTrace.enabled()) CaptionWidthTrace.log("diag-original",
                        "video=" + CaptionPlaybackTrace.token(videoId) + " purpose=primary evidence="
                                + CaptionOriginalLanguage.Catalog.evidence(videoId)
                                + " target=" + CaptionPlaybackTrace.token(language));
                if (language != null) {
                    CaptionTrackInterface original = findOriginalTrack(
                            subtitleManager.patch_getAllCaptionTracks(), videoId, language);
                    if (original != null) return recordProgrammaticSelection(original);
                }
            }

            CaptionOriginalLanguage.observeSecondaryAsr(subtitleManager, originalTrack);
            boolean dual = CaptionTracks.dualCaptionEnabledForTrack(originalTrack);
            if (!dual && ("off".equalsIgnoreCase(prefLang) || userSelectedTrack.get())) return originalTrack;
            Locale appLocale = Requester.getAppLocale();
            List<String> targets = CaptionLanguage.orderedTargets(appLocale, CaptionLanguage.preferredOrder());
            if (dual && !userSelectedTrack.get()) {
                CaptionTrackInterface preferred = preferredDualTrack(subtitleManager, originalTrack, targets,
                        appLocale, CaptionTracks::requestOutput);
                if (preferred != null) return recordProgrammaticSelection(preferred);
                // The native default is not an explicit source choice. Only an existing
                // translation needs its exact original resolved to retain the requested target.
                final boolean isTranslation = originalTrack instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface input
                        && AutoTranslateCaptionsPatch.isTranslationTrack(input);
                CaptionTrackInterface source = blockTranslationSource(subtitleManager, isTranslation ? originalTrack : null);
                if (source != null) {
                    if (isTranslation
                            && ("off".equalsIgnoreCase(prefLang) || CaptionOriginalLanguage.isVideoLanguage(prefLang))
                            && source instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface original
                            && !CaptionTracks.requestOutput(original, originalTrack.patch_getLanguageCode())) {
                        return originalTrack;
                    }
                    return recordProgrammaticSelection(source);
                }
            }
            Logger.printDebug(() -> "getPreferredCaptionTrack orig: " + originalTrack + " prefLang: " + prefLang);

            if ("off".equalsIgnoreCase(prefLang)) {
                return originalTrack;
            }

            if (userSelectedTrack.get()) {
                Logger.printDebug(() -> "User manually selected caption track, preserving: " + originalTrack);
                return originalTrack;
            }

            if (targets.isEmpty()) return originalTrack;

            List<CaptionTrackInterface> directTracks = subtitleManager.patch_getDirectCaptionTracks();
            CaptionTrackInterface preferred = findOrderedTrack(targets,
                    target -> preferredDirectTrack(subtitleManager, originalTrack, directTracks, target),
                    target -> CaptionOriginalLanguage.isVideoLanguage(target) ? null : findAutoTranslatedTrack(
                            directTracks, subtitleManager.patch_getAutoTranslateCaptionTracks(),
                            subtitleManager.patch_getCaptionTranslationSource(), target, appLocale));
            if (preferred != null) {
                if (CaptionWidthTrace.enabled() && preferred instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface input
                        && AutoTranslateCaptionsPatch.isTranslationTrack(input)) {
                    CaptionWidthTrace.route(subtitleManager, "native-translation", preferred.patch_getLanguageCode(), preferred);
                }
                return recordProgrammaticSelection(preferred);
            }

            Logger.printDebug(() -> "Falling back to original track: " + originalTrack);
            return recordProgrammaticSelection(originalTrack);
        } catch (Exception ex) {
            Logger.printException(() -> "getPreferredCaptionTrack failure", ex);
            return originalTrack;
        }
    }

    @Nullable
    static CaptionTrackInterface preferredDualTrack(SubtitleManagerInterface manager,
            @Nullable CaptionTrackInterface originalTrack, List<String> targets, Locale locale,
            BiPredicate<AutoTranslateCaptionsPatch.CaptionTrackInterface, String> requestOutput) {
        if (targets.isEmpty()) return null;
        List<CaptionTrackInterface> directTracks = manager.patch_getDirectCaptionTracks();
        // Existing tracks in any preferred language take priority over translation.
        for (String target : targets) {
            CaptionTrackInterface direct = preferredDirectTrack(manager, originalTrack, directTracks, target);
            if (direct != null) {
                if (direct instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface source)
                    requestOutput.test(source, direct.patch_getLanguageCode());
                return direct;
            }
        }
        for (String target : targets) {
            if (CaptionOriginalLanguage.isVideoLanguage(target)) continue;

            CaptionTrackInterface translated = findAutoTranslatedTrack(directTracks,
                    manager.patch_getAutoTranslateCaptionTracks(), manager.patch_getCaptionTranslationSource(),
                    target, locale);
            if (translated != null) {
                CaptionTrackInterface source = blockTranslationSource(manager, translated);
                if (source instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface input
                        && requestOutput.test(input, translated.patch_getLanguageCode())) {
                    CaptionWidthTrace.route(manager, "provider", translated.patch_getLanguageCode(), source);
                    return source;
                }
                CaptionWidthTrace.route(manager, "native-translation", translated.patch_getLanguageCode(), translated);
                return translated;
            }

            // The current audio source can be available even without a native translation menu source.
            String language = AutoTranslateCaptionsPatch.translationLanguage(target);
            if (language != null && blockTranslationSource(manager, null)
                    instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface source
                    && requestOutput.test(source, language)) {
                CaptionWidthTrace.route(manager, "provider", language, source);
                return source;
            }
        }
        return null;
    }

    @Nullable
    private static CaptionTrackInterface preferredDirectTrack(SubtitleManagerInterface manager,
            @Nullable CaptionTrackInterface originalTrack, @Nullable List<CaptionTrackInterface> directTracks,
            String target) {
        if (!CaptionOriginalLanguage.isVideoLanguage(target)) return findBestLanguageTrack(directTracks, target, true);
        String videoId = CaptionOriginalLanguage.videoId(originalTrack);
        String language = CaptionOriginalLanguage.forVideo(videoId);
        return language == null ? null : findOriginalTrack(manager.patch_getAllCaptionTracks(), videoId, language);
    }

    @Nullable
    static CaptionTrackInterface findOriginalTrack(@Nullable List<CaptionTrackInterface> tracks,
            @Nullable String videoId, String language) {
        return findOriginalTrack(tracks, videoId, language, false);
    }

    @Nullable
    static CaptionTrackInterface findOriginalTrack(@Nullable List<CaptionTrackInterface> tracks,
            @Nullable String videoId, String language, boolean authoredFirst) {
        if (tracks == null || videoId == null) return null;
        CaptionTrackInterface best = null;
        int bestRank = 0;
        for (CaptionTrackInterface track : tracks) {
            if (!(track instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface candidate)) continue;
            int match = CaptionLanguage.matchRank(candidate.patch_getLanguageCode(), language);
            if (match < 2) continue;
            var fields = AutoTranslateCaptionsPatch.captionParameters(candidate.patch_getUrl());
            if (fields == null || !videoId.equals(fields.get("v")) || fields.containsKey("tlang")
                    || CaptionTracks.sourceIdentity(candidate, fields) == null) continue;
            boolean authored = candidate.patch_getVssId().startsWith(".");
            int rank = authoredFirst ? match + (authored ? 4 : 0) : 2 * match + (authored ? 1 : 0);
            if (rank > bestRank) {
                best = candidate;
                bestRank = rank;
            }
        }
        return best;
    }

    @Nullable
    static CaptionTrackInterface findAutoTranslatedTrack(@Nullable List<CaptionTrackInterface> directTracks,
            @Nullable List<CaptionTrackInterface> translatedTracks, @Nullable CaptionTrackInterface defaultSource,
            String targetLanguage, Locale locale) {
        CaptionTrackInterface translated = findBestLanguageTrack(translatedTracks, targetLanguage, false);
        if (translated != null) return translated;
        String language = AutoTranslateCaptionsPatch.translationLanguage(targetLanguage);
        return language == null ? null : AutoTranslateCaptionsPatch.createTranslation(
                AutoTranslateCaptionsPatch.findFallbackSource(directTracks, defaultSource), language, locale);
    }

    /**
     * Injection point: SubtitleManager.setSubtitleTrack(SubtitleTrack, SelectType, ...)
     * Intercepts and overrides the subtitle track with preferred language if applicable.
     */
    public static CaptionTrackInterface onSetSubtitleTrack(SubtitleManagerInterface subtitleManager,
                                                           @Nullable CaptionTrackInterface track,
                                                           @Nullable Enum<?> selectType) {
        CaptionTrackInterface selected = chooseSubtitleTrack(subtitleManager, track, selectType);
        rememberSelectedLanguage(selected);
        if (CaptionPlaybackTrace.enabled()) CaptionPlaybackTrace.ccSelection(selected,
                selectType == null ? "unknown" : selectType.name());
        return selected;
    }

    private static CaptionTrackInterface chooseSubtitleTrack(SubtitleManagerInterface subtitleManager,
                                                             @Nullable CaptionTrackInterface track,
                                                             @Nullable Enum<?> selectType) {
        try {
            final boolean manualTrack = selectType != null && PREFERRED_TRACK_SELECT_TYPE.equals(selectType.name())
                    && !Boolean.TRUE.equals(replayingSelection.get());
            if (manualTrack && track != null && !AUTO_TRANSLATE_OPTION.equals(track.patch_getLanguageCode())) {
                boolean disabled = isExplicitlyDisabled(track);
                if (disabled) NekoCapPlayback.onNativeOff();
                AutoCaptionsPatch.rememberManualChoice(!disabled, "track-menu", subtitleManager);
            }
            final boolean interactionAllowed = SystemClock.uptimeMillis() >= userInteractionAllowedAt.get();
            final boolean userSelection = interactionAllowed && selectType != null
                    && PREFERRED_TRACK_SELECT_TYPE.equals(selectType.name())
                    && SystemClock.uptimeMillis() - videoStartTime > USER_SELECTION_GRACE_PERIOD_MILLISECONDS;
            if (userSelection && track != null && Settings.CAPTION_SHOW_RECENT_LANGUAGES.get()
                    && !Boolean.TRUE.equals(replayingSelection.get()) && !isExplicitlyDisabled(track)
                    && !isSameTrack(track, lastProgrammaticTrackLang, lastProgrammaticTrackVss)) {
                String previous = Settings.CAPTION_RECENT_LANGUAGES.get();
                String recent = CaptionLanguageMenu.remember(previous, track.patch_getLanguageCode());
                if (!previous.equals(recent)) Settings.CAPTION_RECENT_LANGUAGES.save(recent);
            }
            CaptionOriginalLanguage.observeSecondaryAsr(subtitleManager, track);
            final boolean dual = CaptionTracks.dualCaptionEnabledForTrack(track);
            if (userSelection && dual
                    && track instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface original
                    && CaptionTracks.sourceIdentity(original) != null) userSelectedTrack.set(true);
            rememberSelection(subtitleManager, track);
            if (dual
                    && track instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface translated
                    && AutoTranslateCaptionsPatch.isTranslationTrack(translated)) {
                if (userSelection) userSelectedTrack.set(true);
                CaptionTrackInterface source = blockTranslationSource(subtitleManager, track);
                if (source instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface original
                        && CaptionTracks.requestOutput(original, translated.patch_getLanguageCode())) {
                    return source;
                }
                return track;
            }
            if (StableCaptionBlocks.isEnabled() && (track == null || isExplicitlyDisabled(track))) {
                CaptionTracks.onSelectionCleared(subtitleManager);
                return track;
            }
            Logger.printDebug(() -> "onSetSubtitleTrack track: " + track
                    + " selectType: " + selectType
                    + " interactionAllowed: " + interactionAllowed
                    + " userSelectedTrack: " + userSelectedTrack.get());

            // Respect explicit user selection only after the initial video load window.
            if (userSelection) {
                if (dual
                        && track instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface original
                        && CaptionTracks.sourceIdentity(original) != null) {
                    userSelectedTrack.set(true);
                    CaptionTracks.requestOutput(original, original.patch_getLanguageCode());
                    return track;
                }
                CaptionTracks.clearRequestedOutput();
                if (isSameTrack(track, lastProgrammaticTrackLang, lastProgrammaticTrackVss)) {
                    Logger.printDebug(() -> "Ignoring PREFERRED_TRACK as it matches programmatic selection");
                    return track;
                }

                userSelectedTrack.set(true);
                Logger.printDebug(() -> "User explicitly selected subtitle track: " + track);
                return track;
            }

            if (userSelectedTrack.get()) {
                Logger.printDebug(() -> "User manually selected caption track previously, preserving: " + track);
                return track;
            }

            if (track == null || isExplicitlyDisabled(track)) {
                Logger.printDebug(() -> "Track is disable option or null, preserving: " + track);
                return track;
            }

            CaptionTrackInterface preferred = getPreferredCaptionTrack(subtitleManager, track);
            if (preferred != null) {
                Logger.printDebug(() -> "Overriding subtitle track with preferred track: " + preferred);
                return preferred;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onSetSubtitleTrack failure", ex);
        }

        return track;
    }

    /**
     * Injection point: Video start hook.
     */
    public static void newVideoStarted(VideoInformation.PlaybackController ignoredController) {
        userInteractionAllowedAt.set(Long.MAX_VALUE);
        userSelectedTrack.set(false);
        recordProgrammaticSelection(null);
        videoStartTime = SystemClock.uptimeMillis();
        Logger.printDebug(() -> "newVideoStarted, user interaction locked startTime: " + videoStartTime);
    }

    /**
     * Injection point: Video information loaded hook.
     */
    public static void videoInformationLoaded() {
        // Only the first loaded event starts the window; later events must not re-lock selection.
        userInteractionAllowedAt.compareAndSet(Long.MAX_VALUE, SystemClock.uptimeMillis() + 300);
    }

    /**
     * Keeps the selection, so it can be applied again if the bilingual captions toggle is changed.
     */
    private static void rememberSelection(SubtitleManagerInterface manager, @Nullable CaptionTrackInterface track) {
        if (!StableCaptionBlocks.isEnabled() || Boolean.TRUE.equals(replayingSelection.get())) return;

        try {
            CaptionTracks.inspectUploadedTracks(manager, track);
        } catch (Exception ex) {
            Logger.printException(() -> "inspectUploadedTracks failure", ex);
        }

        activeManager = new WeakReference<>(manager);
        activeTrack = track;
        managerVideo = null;
        try {
            if (track instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface input
                    && !isExplicitlyDisabled(track)) {
                var parameters = AutoTranslateCaptionsPatch.captionParameters(input.patch_getUrl());
                if (parameters != null) managerVideo = parameters.get("v");
            }
        } catch (Exception ex) {
            Logger.printException(() -> "rememberSelection failure", ex);
        }
    }

    static void forgetSelectionForVideo(@Nullable String id) {
        if (managerVideo != null && managerVideo.equals(id)) return;
        activeManager.clear();
        activeTrack = null;
        managerVideo = null;
    }

    /**
     * Injection point.
     * A selection that is applied again is not a manual selection.
     */
    public static int normalizeSelectionReason(int reason) {
        return AutoCaptionsPatch.isManualSelection(reason) && Boolean.TRUE.equals(replayingSelection.get())
                ? AutoCaptionsPatch.SELECTION_REASON_TRACKS_LOADED : reason;
    }

    /**
     * Applies the current selection again.
     */
    static void refreshCaptionSelection() {
        SubtitleManagerInterface manager = activeManager.get();
        CaptionTrackInterface track = activeTrack;
        if (manager == null || track == null || isExplicitlyDisabled(track)
                || !CaptionTracks.isCurrentVideo(managerVideo)) return;

        CaptionTrackInterface selected = getPreferredCaptionTrack(manager, CaptionTracks.primaryTrack(track));
        if (selected == null) return;

        replayingSelection.set(true);
        try {
            manager.patch_selectCaptionTrack(selected);
        } finally {
            replayingSelection.remove();
        }
    }

    /**
     * @return Language of the caption track the player shows, or null if captions are off.
     */
    @Nullable
    static String getSelectedLanguage(String video) {
        SelectedLanguage selected = selectedLanguage;
        return selected != null && selected.video.equals(video) ? selected.language : null;
    }

    private static void rememberSelectedLanguage(@Nullable CaptionTrackInterface track) {
        try {
            String video = canDisplayTrack(track) ? track.patch_getCaptionTrackVideoId() : null;
            if (!VideoInformation.isVideoId(video) && canDisplayTrack(track)) video = CaptionOriginalLanguage.videoId(track);
            selectedLanguage = video == null ? null : new SelectedLanguage(video, track.patch_getLanguageCode());
        } catch (RuntimeException ex) {
            selectedLanguage = null;
            Logger.printException(() -> "rememberSelectedLanguage failure", ex);
        }
    }

    static boolean hasUserSelectedTrack() {
        return userSelectedTrack.get();
    }

    static String blockTranslationTarget(String actualLanguage, String preferredLanguage,
            boolean explicitSelection, Locale appLocale) {
        if (explicitSelection || "off".equalsIgnoreCase(preferredLanguage)
                || CaptionOriginalLanguage.isVideoLanguage(preferredLanguage))
            return getLanguageKey(actualLanguage);
        String requested = "default".equalsIgnoreCase(preferredLanguage)
                ? appLocale.toLanguageTag() : preferredLanguage;
        String target = AutoTranslateCaptionsPatch.translationLanguage(requested);
        if (target == null) target = AutoTranslateCaptionsPatch.translationLanguage(
                Locale.forLanguageTag(requested).getLanguage());
        return getLanguageKey(target == null ? actualLanguage : target);
    }

    /**
     * Resolves the untranslated source track for dual-caption translation: returns the direct
     * original track matching {@code selected} if given, or falls back to the active audio track's
     * default caption source.
     */
    @Nullable
    static CaptionTrackInterface blockTranslationSource(SubtitleManagerInterface manager,
            @Nullable CaptionTrackInterface selected) {
        if (selected != null) {
            if (!(selected instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface input)) return null;
            String identity = CaptionTracks.sourceIdentity(input);
            List<CaptionTrackInterface> direct = manager.patch_getDirectCaptionTracks();
            if (identity == null || direct == null) return null;
            for (CaptionTrackInterface candidate : direct)
                if (candidate instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface original
                        && identity.equals(CaptionTracks.sourceIdentity(original))
                        && !AutoTranslateCaptionsPatch.isTranslationTrack(original))
                    return candidate;
            return null;
        }
        return AutoTranslateCaptionsPatch.findFallbackSource(manager.patch_getDirectCaptionTracks(),
                manager.patch_getCurrentAudioCaptionSource());
    }

    private static boolean isExplicitlyDisabled(@Nullable CaptionTrackInterface track) {
        if (track == null) return false;
        String lang = track.patch_getLanguageCode();
        return lang.isEmpty() || DISABLE_OPTION.equals(lang) || "-".equals(track.patch_getVssId());
    }

    /**
     * @return The track parameter.
     */
    @Nullable
    private static CaptionTrackInterface recordProgrammaticSelection(@Nullable CaptionTrackInterface track) {
        if (track != null) {
            lastProgrammaticTrackLang = track.patch_getLanguageCode();
            lastProgrammaticTrackVss = track.patch_getVssId();
        } else {
            lastProgrammaticTrackLang = null;
            lastProgrammaticTrackVss = null;
        }
        return track;
    }

    private static boolean isSameTrack(@Nullable CaptionTrackInterface track,
                                       @Nullable String targetLang, @Nullable String targetVss) {
        if (track == null) return false;
        String vss = track.patch_getVssId();
        final boolean hasTargetVss = targetVss != null && !targetVss.isEmpty();

        if (hasTargetVss && targetVss.equals(vss)) {
            return true;
        }

        // Language match is only sufficient if one of the tracks has no vss id.
        return targetLang != null && !targetLang.isEmpty()
                && targetLang.equalsIgnoreCase(track.patch_getLanguageCode())
                && (!hasTargetVss || vss.isEmpty());
    }

    @Nullable
    static CaptionTrackInterface findOrderedTrack(List<String> targets,
            Function<String, CaptionTrackInterface> direct,
            Function<String, CaptionTrackInterface> translated) {
        for (String target : targets) {
            CaptionTrackInterface track = direct.apply(target);
            if (track != null) return track;
        }
        for (String target : targets) {
            CaptionTrackInterface track = translated.apply(target);
            if (track != null) return track;
        }
        return null;
    }

    @Nullable
    static CaptionTrackInterface findPreferredDirectTrack(@Nullable List<CaptionTrackInterface> tracks,
            List<String> targets) {
        for (String target : targets) {
            CaptionTrackInterface match = findBestLanguageTrack(tracks, target, true);
            if (match != null) return match;
        }
        return null;
    }

    @Nullable
    static CaptionTrackInterface findBestLanguageTrack(@Nullable List<CaptionTrackInterface> tracks,
            String target, boolean preferAuthored) {
        if (tracks == null) return null;
        CaptionTrackInterface best = null;
        int bestRank = 0;
        for (CaptionTrackInterface track : tracks) {
            if (track == null) continue;
            int match = CaptionLanguage.matchRank(track.patch_getLanguageCode(), target);
            if (match == 0) continue;
            String vssId = preferAuthored ? track.patch_getVssId() : null;
            int rank = 2 * match + (preferAuthored && vssId != null && vssId.startsWith(".") ? 1 : 0);
            if (rank > bestRank) {
                best = track;
                bestRank = rank;
            }
        }
        return best;
    }
}
