/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3566
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 * Additional adaptations from https://github.com/itolkien/morphe-universal-captions
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.shared.patches.BaseVideoInformation.isVideoId;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.WeakHashMap;
import java.util.function.BiPredicate;
import java.util.function.Function;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.captions.CaptionChannelMemory.Choice;
import app.morphe.extension.youtube.patches.captions.CaptionVisibility.ManualVisibility;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public class PreferredCaptionLanguagePatch {

    /**
     * Interface to use obfuscated methods.
     */
    public interface SubtitleManagerInterface {
        /** Native track catalog installed for the current playback. */
        @Nullable
        default Object patch_getCaptionCatalogIdentity() { return null; }
        /** Currently installed native track, including a forced replacement after a clear. */
        @Nullable
        default CaptionTrackInterface patch_getSelectedCaptionTrack() { return null; }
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
    private static final String DEFAULT_SELECT_TYPE = "DEFAULT";

    private static final ThreadLocal<Boolean> replayingSelection = new ThreadLocal<>();
    public interface SelectionController {
        SubtitleManagerInterface patch_getSelectionManager();
    }

    private record Selection(CaptionTracks.PlaybackCatalog catalog, boolean explicit, ManualVisibility visibility,
                             @Nullable String video) {
        boolean resumed(@Nullable CaptionTracks.PlaybackCatalog next) {
            return visibility != ManualVisibility.UNSET && video != null && next != null && next.resumes(catalog)
                    && VideoInformation.isForegroundCaptionPlayer(next.player().get())
                    && video.equals(VideoInformation.getVideoId());
        }
    }

    // One manager can alternate between content and an ad. Only remember user intent.
    // The returned native track, including its edition, always comes from the current catalog.
    private static final WeakHashMap<Object, Selection> selections = new WeakHashMap<>();

    private static Object scope(SubtitleManagerInterface manager) {
        Object session = manager.patch_getCaptionNativeSession();
        return session != null ? session : manager;
    }

    private static synchronized void observeSelection(SubtitleManagerInterface manager) {
        Object key = scope(manager);
        Selection current = selections.get(key);
        if (current != null && current.catalog.matches(manager)) return;
        var owner = CaptionTracks.PlaybackCatalog.from(manager);
        // A clear can precede the new catalog. matches() already denies the old one.
        if (owner == null || owner.identity() == null) return;
        if (owner.awaitingPlayer()) {
            if (current == null || current.visibility == ManualVisibility.UNSET) {
                selections.put(key, new Selection(owner, false, ManualVisibility.UNSET, null));
            }
            return;
        }
        if (!owner.matches(manager)) return;
        if (current != null && (current.catalog.matchesViewerChoice(manager) || current.resumed(owner))) {
            // The menu choice and CC visibility belong to the playback. Only the track objects change.
            selections.put(key, new Selection(owner, current.explicit, current.visibility, current.video));
        } else {
            selections.put(key, new Selection(owner, false, ManualVisibility.UNSET, null));
        }
    }

    @Nullable
    private static synchronized Selection manualChoice(@Nullable SubtitleManagerInterface manager) {
        if (manager == null) return null;
        Selection current = selections.get(scope(manager));
        if (current == null || current.visibility == ManualVisibility.UNSET) return null;
        return current.catalog.matchesViewerChoice(manager) || current.resumed(CaptionTracks.PlaybackCatalog.from(manager))
                ? current : null;
    }

    static boolean hasManualChoice(@Nullable SubtitleManagerInterface manager) {
        return manualChoice(manager) != null;
    }

    static ManualVisibility manualVisibility(SubtitleManagerInterface manager) {
        return manualVisibility(manager, null);
    }

    static ManualVisibility manualVisibility(SubtitleManagerInterface manager,
                                             @Nullable CaptionTrackInterface track) {
        Selection choice = manualChoice(manager);
        return choice == null ? AutoCaptionsPatch.channelVisibility(manager, track) : choice.visibility;
    }

    static boolean hasUserSelectedTrack(@Nullable SubtitleManagerInterface manager) {
        Selection choice = manualChoice(manager);
        return choice != null && choice.explicit;
    }

    /** Injection points at the native CC button and preferred-track command, before native dispatch. */
    public static void onCaptionButton(SelectionController controller, @Nullable CaptionTrackInterface track) {
        viewerChoice(controller, track, false);
    }

    public static void onPreferredTrack(SelectionController controller, @Nullable CaptionTrackInterface track) {
        viewerChoice(controller, track, true);
    }

    private static void viewerChoice(SelectionController controller, @Nullable CaptionTrackInterface track, boolean preferred) {
        if (!CaptionsActive.captions()) return;
        try {
            if (track == null || AUTO_TRANSLATE_OPTION.equals(track.patch_getLanguageCode()) || Boolean.TRUE.equals(replayingSelection.get())) return;
            var manager = controller.patch_getSelectionManager();
            var owner = CaptionTracks.PlaybackCatalog.from(manager);
            if (owner == null || !owner.matches(manager) || !supportedScope(manager)) return;
            if (manager instanceof KnownCaptionLanguages.Dispatcher && (owner.player() == null
                    || !VideoInformation.isForegroundCaptionPlayer(owner.player().get()))) return;
            final boolean enabled = canDisplayTrack(track);
            if (!enabled && !DISABLE_OPTION.equals(track.patch_getLanguageCode()) && !"-".equals(track.patch_getVssId())) return;
            String video = VideoInformation.getVideoId();
            if (!(manager instanceof KnownCaptionLanguages.Dispatcher)
                    && !video.equals(trackVideo(enabled ? track : manager.patch_getSelectedCaptionTrack()))) return;
            synchronized (PreferredCaptionLanguagePatch.class) {
                // CC toggles visibility. YouTube restores the actual menu track on the next press.
                final boolean explicit = (preferred && enabled) || hasUserSelectedTrack(manager);
                selections.put(scope(manager), new Selection(owner, explicit,
                        enabled ? ManualVisibility.ON : ManualVisibility.OFF, isVideoId(video) ? video : null));
            }
            AutoCaptionsPatch.clearPendingChannelVisibility(manager);
            if (CaptionChannelMemory.isVisibilityMemoryEnabled() && AutoCaptionsPatch.isRegularForeground(manager)) {
                String regularVideo = VideoInformation.getRegularVideoId();
                String trackVideoId = trackVideo(enabled ? track : manager.patch_getSelectedCaptionTrack());
                String channelId = CaptionChannelMemory.resolveChannelIdForVideo(
                        trackVideoId, regularVideo, VideoInformation.isRegularVideoIdSet(),
                        VideoInformation.getRegularChannelId());
                if (channelId != null) {
                    CaptionChannelMemory.set(Choice.VISIBILITY, channelId, enabled);
                }
            }
            if (!enabled) {
                CaptionTracks.onSelectionCleared(manager);
                NekoCapPlayback.onNativeOff();
            } else if (preferred && Settings.CAPTION_SHOW_RECENT_LANGUAGES.get()) {
                String previous = Settings.CAPTION_RECENT_LANGUAGES.get();
                String recent = CaptionLanguageChoices.remember(previous, track.patch_getLanguageCode());
                if (!previous.equals(recent)) Settings.CAPTION_RECENT_LANGUAGES.save(recent);
            }
        } catch (RuntimeException ex) {
            Logger.printException(() -> "Could not record caption selection", ex);
        }
    }

    private static boolean supportedScope(SubtitleManagerInterface manager) {
        return !(manager instanceof KnownCaptionLanguages.Dispatcher) || AutoCaptionsPatch.captionScope(manager).isKnown();
    }

    /**
     * Restores a valid track when YouTube's shared CC state suppressed the default track.
     * The event still follows the native dispatch and loading path.
     */
    @Nullable
    public static CaptionTrackInterface restoreCaptionTrackForEvent(
            @Nullable SubtitleManagerInterface subtitleManager, @Nullable CaptionTrackInterface track,
            KnownCaptionLanguages.Event event) {
        if (!CaptionsActive.captions()) return track;
        try {
            if (subtitleManager == null) return track;
            // Even a stale event can reveal that the live installation has changed.
            CaptionTracks.retireIfReplaced(subtitleManager);
            final int reason = event.patch_captionSelectionReason();
            if (subtitleManager instanceof KnownCaptionLanguages.Dispatcher dispatcher) {
                String nonce = KnownCaptionLanguages.selectionNonce(event.patch_captionPlaybackNonce(),
                        dispatcher.patch_captionPlaybackNonce());
                CaptionPlaybackTrace.ccNativeSelection(dispatcher, reason, nonce != null, track != null);
                if (nonce == null || !supportedScope(subtitleManager)) return track;
                if (track == null) KnownCaptionLanguages.onNativeTrackCleared(dispatcher, nonce);
            }
            observeSelection(subtitleManager);
            CaptionTracks.controlsChanged();
            if (Boolean.TRUE.equals(replayingSelection.get()) || CaptionVisibility.isManualSelection(reason)) return track;
            AutoCaptionsPatch.observeAutomaticEvent(subtitleManager, track, event);
            if (canDisplayTrack(track)) return track;
            if (!AutoCaptionsPatch.shouldRestoreCaptionTrack(reason, subtitleManager)) return track;
            CaptionTrackInterface fallback = subtitleManager.patch_getCurrentAudioCaptionSource();
            if (!canDisplayTrack(fallback)) {
                fallback = firstDisplayableTrack(subtitleManager.patch_getDirectCaptionTracks());
            }
            return fallback == null ? track : getPreferredCaptionTrack(subtitleManager, fallback);
        } catch (Exception ex) {
            Logger.printException(() -> "restoreCaptionTrackForEvent failure", ex);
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
    @Nullable
    public static CaptionTrackInterface getPreferredCaptionTrack(
            SubtitleManagerInterface subtitleManager, @Nullable CaptionTrackInterface originalTrack) {
        if (!CaptionsActive.captions()) return originalTrack;
        try {
            // CC off guard: Preserve explicitly disabled caption option.
            if (isExplicitlyDisabled(originalTrack) || !supportedScope(subtitleManager) || hasUserSelectedTrack(subtitleManager)) {
                return originalTrack;
            }

            List<String> order = CaptionLanguageChoices.preferredOrder();
            String prefLang = order.isEmpty() ? "off" : order.get(0);
            if (CaptionLanguage.isVideoLanguage(prefLang)) {
                String videoId = CaptionOriginalLanguage.videoId(originalTrack);
                String language = CaptionOriginalLanguage.forVideo(videoId);
                if (CaptionWidthTrace.enabled()) CaptionWidthTrace.log("diag-original",
                        "purpose=primary evidence="
                                + CaptionOriginalLanguage.Catalog.evidence(videoId)
                                + " target=" + CaptionWidthTrace.token(language));
                if (language != null) {
                    CaptionTrackInterface original = findOriginalTrack(
                            subtitleManager.patch_getAllCaptionTracks(), videoId, language);
                    if (original != null) return original;
                }
            }

            final boolean dual = CaptionTracks.dualCaptionEnabledForTrack(subtitleManager, originalTrack);
            if (!dual && order.isEmpty()) return originalTrack;
            Locale appLocale = Requester.getAppLocale();
            List<String> targets = CaptionLanguage.orderedTargets(appLocale, order);
            if (dual) {
                CaptionTrackInterface preferred = preferredDualTrack(subtitleManager, originalTrack, targets,
                        appLocale, (source, target) -> CaptionTracks.requestOutput(subtitleManager, source, target));
                if (preferred != null) return preferred;
                // The native default is not an explicit source choice. Only an existing
                // translation needs its exact original resolved to retain the requested target.
                final boolean isTranslation = originalTrack instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface input
                        && AutoTranslateCaptionsPatch.isTranslationTrack(input);
                CaptionTrackInterface source = blockTranslationSource(subtitleManager, isTranslation ? originalTrack : null);
                if (source != null) {
                    if (isTranslation
                            && ("off".equalsIgnoreCase(prefLang) || CaptionLanguage.isVideoLanguage(prefLang))
                            && source instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface original
                            && !CaptionTracks.requestOutput(subtitleManager, original, originalTrack.patch_getLanguageCode())) {
                        return originalTrack;
                    }
                    return source;
                }
            }
            Logger.printDebug(() -> "getPreferredCaptionTrack track=" + CaptionWidthTrace.id(originalTrack)
                    + " preference=" + CaptionWidthTrace.token(prefLang));

            if ("off".equalsIgnoreCase(prefLang)) {
                return originalTrack;
            }

            if (targets.isEmpty()) return originalTrack;

            List<CaptionTrackInterface> directTracks = availableDirectTracks(subtitleManager);
            CaptionTrackInterface preferred = findOrderedTrack(targets,
                    target -> preferredDirectTrack(subtitleManager, originalTrack, directTracks, target),
                    target -> CaptionLanguage.isVideoLanguage(target) ? null : findAutoTranslatedTrack(
                            directTracks, subtitleManager.patch_getAutoTranslateCaptionTracks(),
                            subtitleManager.patch_getCaptionTranslationSource(), target, appLocale));
            if (preferred != null) {
                if (preferred instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface input
                        && AutoTranslateCaptionsPatch.isTranslationTrack(input)) {
                    // Offline catalogs can advertise online targets. Only direct tracks are saved, and the
                    // player reads the captions of a download from its files even with a connection.
                    if ((directTracks == null || !directTracks.contains(preferred)) && (!Utils.isNetworkConnected()
                            || AutoTranslateCaptionsPatch.hasOfflineTranslation(subtitleManager.patch_getDirectCaptionTracks()))) {
                        return originalTrack;
                    }
                    if (CaptionWidthTrace.enabled()) {
                        CaptionWidthTrace.route(subtitleManager, "native-translation", preferred.patch_getLanguageCode(), preferred);
                    }
                }
                return preferred;
            }

            Logger.printDebug(() -> "Falling back to original track=" + CaptionWidthTrace.id(originalTrack));
            return originalTrack;
        } catch (Exception ex) {
            Logger.printException(() -> "getPreferredCaptionTrack failure", ex);
            return originalTrack;
        }
    }

    /**
     * @return The direct tracks, without the translation of a download if its file was not saved.
     */
    @Nullable
    private static List<CaptionTrackInterface> availableDirectTracks(SubtitleManagerInterface manager) {
        List<CaptionTrackInterface> tracks = manager.patch_getDirectCaptionTracks();
        if (tracks == null) return null;
        List<CaptionTrackInterface> available = new ArrayList<>(tracks);
        available.removeIf(AutoTranslateCaptionsPatch::isUnsavedOfflineTranslation);
        return available;
    }

    @Nullable
    static CaptionTrackInterface preferredDualTrack(SubtitleManagerInterface manager,
            @Nullable CaptionTrackInterface originalTrack, List<String> targets, Locale locale,
            BiPredicate<AutoTranslateCaptionsPatch.CaptionTrackInterface, String> requestOutput) {
        if (targets.isEmpty()) return null;
        List<CaptionTrackInterface> directTracks = availableDirectTracks(manager);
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
            if (CaptionLanguage.isVideoLanguage(target)) continue;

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
            String language = CaptionLanguage.translationLanguage(target);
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
        if (!CaptionLanguage.isVideoLanguage(target)) return findBestLanguageTrack(directTracks, target, true);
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
                    || AutoTranslateCaptionsPatch.sourceIdentity(candidate, fields) == null) continue;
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
        String language = CaptionLanguage.translationLanguage(targetLanguage);
        return language == null ? null : AutoTranslateCaptionsPatch.createTranslation(
                AutoTranslateCaptionsPatch.findFallbackSource(directTracks, defaultSource), language, locale);
    }

    static boolean usePreferredLanguageOnToggle(@Nullable Enum<?> type, ManualVisibility visibility, boolean explicit) {
        return !explicit && visibility == ManualVisibility.ON && type != null && DEFAULT_SELECT_TYPE.equals(type.name());
    }

    /**
     * Injection point: SubtitleManager.setSubtitleTrack(SubtitleTrack, SelectType, ...)
     * Intercepts and overrides the subtitle track with preferred language if applicable.
     */
    @Nullable
    public static CaptionTrackInterface onSetSubtitleTrack(SubtitleManagerInterface manager,
            @Nullable CaptionTrackInterface track, @Nullable Enum<?> type, int reason) {
        if (!CaptionsActive.captions()) return track;
        try {
            final boolean replay = Boolean.TRUE.equals(replayingSelection.get());
            CaptionTracks.retireIfReplaced(manager);
            if (!supportedScope(manager)) return track;
            final boolean preferred = type != null && PREFERRED_TRACK_SELECT_TYPE.equals(type.name());
            // Only default, explicit and tracks-loaded events have a qualified routing policy.
            if (reason < -1 || reason > CaptionVisibility.SELECTION_REASON_TRACKS_LOADED) return track;
            if (!canDisplayTrack(track)) {
                if (track == null || isExplicitlyDisabled(track)) CaptionTracks.onSelectionCleared(manager);
                return track;
            }
            // A replay preserves intent, but a manual Auto-translate selection still needs its
            // exact source when the viewer turns on bilingual captions.
            if (track instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface input
                    && CaptionTracks.dualCaptionEnabledForTrack(manager, track)) {
                if (AutoTranslateCaptionsPatch.isTranslationTrack(input)) {
                    var source = blockTranslationSource(manager, track);
                    if (source instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface original
                            && CaptionTracks.requestOutput(manager, original, track.patch_getLanguageCode())) return source;
                    return track;
                }
                if (!replay && preferred) {
                    CaptionTracks.requestOutput(manager, input, track.patch_getLanguageCode());
                    return track;
                }
            }
            if (replay) return track;
            if (preferred) CaptionTracks.clearRequestedOutput(manager);
            if (preferred) return track;
            // A CC press and a menu selection share the same user reason. Only the button
            // supplies a default track, which may be in the video's language.
            if (CaptionVisibility.isManualSelection(reason)) {
                Selection choice = manualChoice(manager);
                if (choice == null || !usePreferredLanguageOnToggle(type, choice.visibility, choice.explicit)) {
                    return track;
                }
            }
            return getPreferredCaptionTrack(manager, track);
        } catch (Exception ex) {
            Logger.printException(() -> "onSetSubtitleTrack failure", ex);
            return track;
        }
    }

    /** Older native setters carry only a selection type. */
    @Nullable
    public static CaptionTrackInterface onSetSubtitleTrack(SubtitleManagerInterface manager,
            @Nullable CaptionTrackInterface track, @Nullable Enum<?> type) {
        return onSetSubtitleTrack(manager, track, type, -1);
    }

    /**
     * Injection point.
     * A selection that is applied again is not a manual selection.
     */
    public static int normalizeSelectionReason(int reason) {
        return CaptionVisibility.isManualSelection(reason) && Boolean.TRUE.equals(replayingSelection.get())
                ? CaptionVisibility.SELECTION_REASON_TRACKS_LOADED : reason;
    }

    /**
     * Applies the current selection again.
     */
    static void refreshCaptionSelection(CaptionTracks.SelectionOwner owner, CaptionTrackInterface track) {
        SubtitleManagerInterface manager = owner.catalog().manager().get();
        if (manager == null || !CaptionTracks.ownsSelection(owner)) return;
        CaptionTrackInterface selected = getPreferredCaptionTrack(manager, track);
        if (selected == null || !CaptionTracks.ownsSelection(owner)) return;

        replayingSelection.set(true);
        try {
            manager.patch_selectCaptionTrack(selected);
        } finally {
            replayingSelection.remove();
        }
    }

    @Nullable
    static String trackVideo(@Nullable CaptionTrackInterface track) {
        if (track == null) return null;
        String id = track.patch_getCaptionTrackVideoId();
        return isVideoId(id) ? id : CaptionOriginalLanguage.videoId(track);
    }

    record NativeRendition(CaptionTracks.PlaybackCatalog owner, CaptionTrackInterface track) {}

    /** Read the committed host field at action time. Refuse ambiguous owners. */
    @Nullable
    static synchronized NativeRendition selectedRendition(String video) {
        if (!isVideoId(video)) return null;
        try {
            NativeRendition selected = null;
            for (var entry : selections.entrySet()) {
                var observed = entry.getValue().catalog;
                var manager = observed.manager().get();
                var owner = observed.published(manager);
                if (owner == null || manager == null || entry.getValue().catalog != observed) continue;
                if (owner != observed) entry.setValue(new Selection(owner, false, ManualVisibility.UNSET, null));
                if (manager instanceof KnownCaptionLanguages.Dispatcher && (owner.player() == null
                        || !VideoInformation.isForegroundCaptionPlayer(owner.player().get()) || !supportedScope(manager))) continue;
                var track = manager.patch_getSelectedCaptionTrack();
                if (!canDisplayTrack(track)) continue;
                if (!video.equals(trackVideo(track))) continue;
                if (selected != null) return null;
                selected = new NativeRendition(owner, track);
            }
            return selected;
        } catch (RuntimeException ex) {
            Logger.printInfo(() -> "Selected caption unavailable: " + ex.getClass().getSimpleName());
            return null;
        }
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
            String identity = AutoTranslateCaptionsPatch.sourceIdentity(input);
            List<CaptionTrackInterface> direct = manager.patch_getDirectCaptionTracks();
            if (identity == null || direct == null) return null;
            for (CaptionTrackInterface candidate : direct)
                if (candidate instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface original
                        && identity.equals(AutoTranslateCaptionsPatch.sourceIdentity(original))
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
    static CaptionTrackInterface findBestLanguageTrack(@Nullable List<CaptionTrackInterface> tracks,
            String target, boolean preferAuthored) {
        if (tracks == null) return null;
        final boolean generic = preferAuthored && target.indexOf('-') < 0;
        CaptionTrackInterface regionalUpload = null;
        CaptionTrackInterface best = null;
        int bestRank = 0;
        for (CaptionTrackInterface track : tracks) {
            if (track == null) continue;
            String language = track.patch_getLanguageCode();
            int match = CaptionLanguage.matchRank(language, target);
            if (match == 0) continue;
            String vssId = preferAuthored ? track.patch_getVssId() : null;
            boolean authored = vssId != null && vssId.startsWith(".");
            int rank = 2 * match + (authored ? 1 : 0);
            // A generic preference (en) can use an uploaded regional track (en-US)
            // instead of automatic captions, without changing the order of uploaded tracks.
            if (generic && authored && regionalUpload == null && CaptionLanguage.isRegionalVariant(language, target)) {
                regionalUpload = track;
            }
            if (rank > bestRank) {
                best = track;
                bestRank = rank;
            }
        }
        if (regionalUpload != null && best != null) {
            String vssId = best.patch_getVssId();
            if (vssId != null && vssId.startsWith("a.")) return regionalUpload;
        }
        return best;
    }
}
