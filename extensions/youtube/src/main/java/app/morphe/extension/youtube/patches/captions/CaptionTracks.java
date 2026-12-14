/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/4213
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import androidx.annotation.Nullable;

import org.w3c.dom.Document;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.StringRef;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.VideoState;

/**
 * Captures the caption source selected by the native player, and binds the caption
 * timelines of that source to a single {@link CaptionSession}.
 */
@SuppressWarnings("unused")
public final class CaptionTracks {
    /**
     * Number of timelines kept bound to a session. The native player caches recent timelines.
     */
    private static final int MAX_BOUND_STATES = 4;
    /**
     * Time to wait for the uploaded tracks of the output languages, before they are translated.
     */
    private static final long UPLOADED_TRACK_TIMEOUT_MS = 5000;

    private static final Map<StableCaptionBlocks.Timeline, NativeRequest> nativeSourceRequests = new WeakHashMap<>();
    private static final ThreadLocal<Track> parsing = new ThreadLocal<>();
    private static final List<WeakReference<StableCaptionBlocks.State>> translatedStates = new ArrayList<>();

    @Nullable
    private static volatile String video;
    @Nullable
    private static String source, selectedInputLanguage;
    @Nullable
    private static String requestedSource, requestedTarget;
    private static boolean selectionDisabled;

    @Nullable
    private static CaptionSession translatedSession;
    @Nullable
    private static StableCaptionBlockPolicy translatedPolicy;
    @Nullable
    private static String translatedKey;
    @Nullable
    private static volatile Object translatedToken;

    /**
     * Native caption track handler. Methods are added during patching.
     */
    public interface CaptionTrackHandlerInterface {
        PreferredCaptionLanguagePatch.SubtitleManagerInterface patch_getCaptionManager();

        /**
         * Requests a track with the native loader, without selecting it.
         */
        void patch_fetchCaption(Object track, UploadedCaptionCallback callback);

        /**
         * Selects the current track of the subtitle manager again.
         */
        void patch_reloadCaption();

        /**
         * Updates the installed caption renderer with the playback time.
         */
        void patch_updateCaption(long time, float speed);
    }

    record UploadedCandidate(Object track, String language, String video) {}

    private record UploadedLoad(UploadedCandidate candidate, boolean primary) {}
    private record UploadedPlan(String primary, String secondary, @Nullable String firstSource,
                                @Nullable String secondSource, Object account, @Nullable String nonce) {}

    /**
     * Uploaded tracks of the output languages, requested with the next track selection.
     */
    private static List<UploadedLoad> pendingUploads = List.of();
    /**
     * If an uploaded track is used for the language, instead of a translation.
     */
    private static boolean primaryUploadPlanned, secondaryUploadPlanned;
    /**
     * If the uploaded track of the primary language is the track the native player selected.
     * Its native result is used, instead of loading and parsing the same track again.
     */
    private static boolean primaryFromNative;
    @Nullable
    private static UploadedCaptionPair uploaded;
    private static Object uploadedToken = new Object();
    @Nullable
    private static UploadedPlan uploadedKey;
    private static WeakReference<CaptionTrackHandlerInterface> uploadedHandler = new WeakReference<>(null);
    private static WeakReference<CaptionTrackHandlerInterface> selectedHandler = new WeakReference<>(null);
    private static WeakReference<Object> uploadedCatalog = new WeakReference<>(null);
    @Nullable
    private static NativeRequest nativeRequest;

    record NativeRequest(WeakReference<Object> handler, WeakReference<Object> request, WeakReference<Object> catalog,
                         Object account, @Nullable String nonce) {
        NativeRequest(WeakReference<Object> handler, WeakReference<Object> request, WeakReference<Object> catalog) {
            this(handler, request, catalog, AuthUtils.getAccountEpoch(),
                    handler.get() instanceof CaptionTrackHandlerInterface owner
                            ? playbackNonce(owner.patch_getCaptionManager()) : null);
        }
        boolean isInstalled() {
            if (!(handler.get() instanceof CaptionTrackHandlerInterface owner)) return false;
            var manager = owner.patch_getCaptionManager();
            Object expectedCatalog = catalog.get();
            return expectedCatalog != null && manager != null && manager.patch_getCaptionCatalogIdentity() == expectedCatalog
                    && account == AuthUtils.getAccountEpoch()
                    && (nonce == null || Objects.equals(nonce, playbackNonce(manager)));
        }

        boolean matches(Object owner, @Nullable Object incoming, @Nullable Object currentCatalog) {
            return incoming != null && currentCatalog != null && handler.get() == owner
                    && request.get() == incoming && catalog.get() == currentCatalog
                    && account == AuthUtils.getAccountEpoch()
                    && (!(owner instanceof CaptionTrackHandlerInterface) || isInstalled());
        }
    }

    @Nullable
    private static String playbackNonce(@Nullable Object manager) {
        return manager instanceof KnownCaptionLanguages.Dispatcher dispatcher ? dispatcher.patch_captionPlaybackNonce() : null;
    }

    static synchronized boolean isCurrentPresentation(StableCaptionBlocks.State state) {
        NativeRequest stateRequest = state.nativeRequest;
        return stateRequest == null || (stateRequest == nativeRequest && stateRequest.isInstalled());
    }

    @Nullable
    static synchronized CaptionSession currentTranslation(StableCaptionBlocks.State state) {
        CaptionSession session = state.translation;
        return session != null && session == translatedSession && session.isActive()
                && state.nativeRequest != null && isCurrentPresentation(state) ? session : null;
    }

    private CaptionTracks() {}

    @SuppressWarnings("ClassCanBeRecord")
    private static final class Track {
        final String source, language, video;
        @Nullable
        final String secondary;
        final boolean automatic, translated;

        Track(String source, String language, @Nullable String secondary, String video,
              boolean automatic, boolean translated) {
            this.source = source;
            this.language = language;
            this.secondary = secondary;
            this.video = video;
            this.automatic = automatic;
            this.translated = translated;
        }

        Track withSecondary(@Nullable String secondary) {
            return new Track(source, language, secondary, video, automatic, translated);
        }
    }

    @SuppressWarnings("ClassCanBeRecord")
    static final class Captured {
        final Track track;
        final StableCaptionBlockPolicy policy;

        Captured(Track track, StableCaptionBlockPolicy policy) {
            this.track = track;
            this.policy = policy;
        }
    }

    /**
     * @return If a secondary language is selected, whether the captions menu toggle is on or off.
     */
    static boolean hasSecondaryLanguage() {
        return StableCaptionBlocks.isEnabled()
                && CaptionLanguage.hasSecondaryPreference(Settings.SECONDARY_CAPTION_LANGUAGE.get());
    }

    static synchronized CaptionSession.SecondaryStatus secondaryStatus() {
        if (!Settings.DUAL_CAPTIONS_ENABLED.get() || !hasSecondaryLanguage() || !isSelectedVideo(video)
                || nativeRequest == null || !nativeRequest.isInstalled()) {
            return CaptionSession.SecondaryStatus.NONE;
        }
        if (secondaryLanguage() == null) return CaptionSession.SecondaryStatus.UNAVAILABLE;
        if (uploadedEnabled() && secondaryUploadPlanned) {
            return uploaded == null || uploaded.second() == null
                    ? CaptionSession.SecondaryStatus.PREPARING : CaptionSession.SecondaryStatus.NONE;
        }
        for (WeakReference<StableCaptionBlocks.State> reference : translatedStates) {
            StableCaptionBlocks.State state = reference.get();
            CaptionSession session = state == null ? null : currentTranslation(state);
            if (session != null) return session.secondaryStatus();
        }
        return CaptionSession.SecondaryStatus.NONE;
    }

    static boolean dualCaptionEnabled() {
        return dualCaptionEnabled(video);
    }

    /** Keep the same profile through gaps and pending translations of the selected track. */
    static synchronized boolean hasBilingualAppearance() {
        if (!dualCaptionEnabled() || !isSelectedVideo(video) || nativeRequest == null
                || !nativeRequest.isInstalled()) return false;
        // The upload plan owns native second tracks only. Provider sessions have their
        // own ownership and may never create an upload handler or catalog entry.
        return uploadedEnabled() && secondaryUploadPlanned
                || translatedSession != null && translatedSession.isActive()
                        && translatedSession.secondaryLanguage != null;
    }

    /** Rebind a paused native presenter without selecting or fetching a new track. */
    static void refreshAppearance() {
        CaptionTrackHandlerInterface handler;
        synchronized (CaptionTracks.class) {
            handler = selectedHandler.get();
            if (handler == null || !isSelectedVideo(VideoInformation.getVideoId())
                    || nativeRequest == null || !nativeRequest.isInstalled()) return;
        }
        long time = VideoInformation.getVideoTime();
        if (time >= 0) handler.patch_updateCaption(time, VideoInformation.getPlaybackSpeed());
    }

    static boolean dualCaptionEnabledForTrack(@Nullable Object track) {
        if (!Settings.DUAL_CAPTIONS_ENABLED.get() || !StableCaptionBlocks.isEnabled()) return false;
        String preference = Settings.SECONDARY_CAPTION_LANGUAGE.get();
        return CaptionOriginalLanguage.isVideoLanguage(preference)
                ? CaptionOriginalLanguage.forSecondaryCaption(CaptionOriginalLanguage.videoId(track)) != null
                : CaptionLanguage.hasSecondaryPreference(preference);
    }

    private static boolean dualCaptionEnabled(@Nullable String videoId) {
        if (!Settings.DUAL_CAPTIONS_ENABLED.get() || !hasSecondaryLanguage()) return false;
        return !CaptionOriginalLanguage.isVideoLanguage(Settings.SECONDARY_CAPTION_LANGUAGE.get())
                || CaptionOriginalLanguage.forSecondaryCaption(videoId) != null;
    }

    @Nullable
    private static String secondaryLanguage() {
        return secondaryLanguage(video);
    }

    @Nullable
    private static String secondaryLanguage(@Nullable String videoId) {
        if (!Settings.DUAL_CAPTIONS_ENABLED.get() || !hasSecondaryLanguage()) return null;
        String preference = Settings.SECONDARY_CAPTION_LANGUAGE.get();
        if (CaptionOriginalLanguage.isVideoLanguage(preference)) return CaptionOriginalLanguage.forSecondaryCaption(videoId);
        return CaptionLanguage.isAppLanguage(preference)
                ? CaptionLanguage.secondaryTranslationTarget(preference, Requester.getAppLocale())
                : AutoTranslateCaptionsPatch.getLanguageKey(preference);
    }

    /**
     * Applies a change of the captions menu toggle.
     * The native selection is applied again, but a cached original track may not load again.
     */
    static void setDualCaptionsEnabled(boolean enabled) {
        Map<StableCaptionBlocks.State, Long> cached = new LinkedHashMap<>();
        synchronized (CaptionTracks.class) {
            if (!enabled && translatedSession != null && source != null
                    && !translatedSession.primaryLanguage.equals(translatedSession.sourceLanguage)) {
                requestedSource = source;
                requestedTarget = translatedSession.primaryLanguage;
            }
            Settings.DUAL_CAPTIONS_ENABLED.save(enabled);
            for (WeakReference<StableCaptionBlocks.State> reference : translatedStates) {
                StableCaptionBlocks.State state = reference.get();
                CaptionSession translation = state == null ? null : state.translation;
                if (state != null && state.captured != null && translation != null && isCurrentPresentation(state)) {
                    cached.put(state, translation.playbackTime());
                }
            }
            invalidateTranslation();
        }

        PreferredCaptionLanguagePatch.refreshCaptionSelection();

        synchronized (CaptionTracks.class) {
            for (Map.Entry<StableCaptionBlocks.State, Long> entry : cached.entrySet()) {
                StableCaptionBlocks.State state = entry.getKey();
                Captured captured = state.captured;
                if (captured == null || !isCurrentPresentation(state)) continue;
                Track previous = captured.track;
                if (!isCurrent(previous) || (enabled && previous.translated)) continue;

                Track next = previous.withSecondary(secondaryLanguage());
                state.captured = new Captured(next, captured.policy);
                attachTranslation(next, captured.policy, state);
                CaptionSession translation = state.translation;
                if (translation != null) translation.demand(entry.getValue());
            }
            translationChanged(translatedToken);
            for (StableCaptionBlocks.State state : cached.keySet()) {
                StableCaptionBlocks.requestLayout(state);
            }
        }
        // A cached styled track may already be selected, including when both outputs are translations.
        if (enabled) reloadUploaded();
    }

    static synchronized boolean isCurrentVideo(@Nullable String id) {
        return id != null && id.equals(video);
    }

    static synchronized boolean isSelectedVideo(@Nullable String id) {
        return !selectionDisabled && source != null && isCurrentVideo(id);
    }

    /**
     * @return Validated identity shared by the original and the translated forms of a source.
     */
    @Nullable
    static String sourceIdentity(@Nullable AutoTranslateCaptionsPatch.CaptionTrackInterface track) {
        if (track == null) return null;
        return sourceIdentity(track, AutoTranslateCaptionsPatch.captionParameters(track.patch_getUrl()));
    }

    @Nullable
    static String sourceIdentity(AutoTranslateCaptionsPatch.CaptionTrackInterface track,
            @Nullable Map<String, String> fields) {
        String lang = fields == null ? null : fields.get("lang");
        if (fields == null
                || !VideoInformation.isVideoId(fields.get("v"))
                || lang == null
                || !lang.matches("[A-Za-z]{2,8}(-[A-Za-z0-9]{2,8})*")) {
            return null;
        }

        String vss = track.patch_getVssId();
        if (vss == null) return null;

        String translated = fields.get("tlang");
        if (translated != null) {
            if (AutoTranslateCaptionsPatch.translationLanguage(translated) == null
                    || !translated.equals(track.patch_getLanguageCode())
                    || !vss.startsWith("t")
                    || !vss.endsWith("." + translated)) {
                return null;
            }
            vss = vss.substring(1, vss.length() - translated.length() - 1);
        } else if (mismatchesSourceLanguage(lang, track.patch_getLanguageCode())) {
            return null;
        }
        if (!vss.matches("a?\\.[A-Za-z0-9_-]+(?:\\.[A-Za-z0-9_-]+)*")) return null;

        final boolean asr = vss.startsWith("a.");
        String vssLanguage = vss.substring(asr ? 2 : 1).split("\\.", 2)[0];
        if (mismatchesSourceLanguage(lang, vssLanguage)) {
            return null;
        }
        String kind = fields.get("kind");
        if (asr ? !"asr".equals(kind) : kind != null && !kind.isEmpty()) return null;

        String name = fields.get("name");
        String variant = fields.get("variant");
        return fields.get("v") + "|" + vss + "|" + AutoTranslateCaptionsPatch.normalizeLanguageCode(lang)
                + "|" + (name == null ? "-1:" : name.length() + ":" + name)
                + "|" + (variant == null ? "-1:" : variant.length() + ":" + variant);
    }

    private static boolean mismatchesSourceLanguage(String source, @Nullable String metadata) {
        String first = AutoTranslateCaptionsPatch.normalizeLanguageCode(source);
        String second = AutoTranslateCaptionsPatch.normalizeLanguageCode(metadata);
        // Generic metadata may describe a qualified source, but two distinct qualified
        // tags cannot identify the same track merely because they share a translation target.
        return !first.equals(second) && ((first.indexOf('-') >= 0 && second.indexOf('-') >= 0)
                || CaptionLanguage.matchRank(first, second) < 2);
    }

    @Nullable
    private static Track track(@Nullable Object object) {
        if (!StableCaptionBlocks.isEnabled()
                || !(object instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface track)) {
            return null;
        }
        try {
            var parameters = AutoTranslateCaptionsPatch.captionParameters(track.patch_getUrl());
            String key = sourceIdentity(track, parameters);
            if (key == null) return null;

            Objects.requireNonNull(parameters);
            final boolean translated = parameters.containsKey("tlang");
            String secondary = secondaryLanguage(parameters.get("v"));
            // A single language keeps the text and clock of the track. A translated response
            // must never become the source of a translation to a second language.
            if (secondary != null && translated) return null;

            return new Track(
                    key,
                    AutoTranslateCaptionsPatch.getLanguageKey(track.patch_getLanguageCode()),
                    secondary,
                    parameters.get("v"),
                    "asr".equals(parameters.get("kind")),
                    translated);
        } catch (Exception ex) {
            Logger.printException(() -> "track failure", ex);
            return null;
        }
    }

    /**
     * Injection point.
     */
    public static synchronized void onVideoId(@Nullable String id) {
        if (!StableCaptionBlocks.isEnabled() || (id != null && id.equals(video))) return;

        PreferredCaptionLanguagePatch.forgetSelectionForVideo(id);
        invalidateUploaded();
        selectedHandler.clear();
        nativeRequest = null;
        nativeSourceRequests.clear();
        video = id;
        source = null;
        selectedInputLanguage = null;
        selectionDisabled = false;
        clearRequestedOutput();
        invalidateTranslation();
    }

    /**
     * Injection point.
     * Only an actual selection of the player can change the source, never a late response.
     */
    public static synchronized void onSelectedTrack(Object owner, @Nullable Object object) {
        if (!StableCaptionBlocks.isEnabled()) return;
        if (!(owner instanceof CaptionTrackHandlerInterface handler)) return;

        Track track = track(object);
        if (track == null) {
            if (selectedHandler.get() == handler) clearSelection();
            return;
        }

        onVideoId(track.video);
        if (handler != selectedHandler.get() || !track.source.equals(source) || !track.language.equals(selectedInputLanguage)
                || nativeRequest != null && !nativeRequest.isInstalled()) {
            nativeRequest = null;
            invalidateTranslation();
        }
        if (handler != selectedHandler.get()) selectedHandler = new WeakReference<>(handler);
        selectionDisabled = false;
        selectedInputLanguage = track.language;
        if (!track.source.equals(requestedSource)) clearRequestedOutput();
        if (translatedKey != null && !translatedKey.startsWith(track.source + "|" + track.language + "|")) {
            invalidateTranslation();
        }
        source = track.source;
    }

    static synchronized void onSelectionCleared(PreferredCaptionLanguagePatch.SubtitleManagerInterface manager) {
        CaptionTrackHandlerInterface handler = selectedHandler.get();
        if (handler != null && handler.patch_getCaptionManager() == manager) clearSelection();
    }

    private static void clearSelection() {
        nativeRequest = null;
        if (!dualCaptionEnabled()) {
            clearRequestedOutput();
        } else if (translatedSession != null && source != null) {
            requestedSource = source;
            requestedTarget = translatedSession.primaryLanguage;
        }
        selectionDisabled = true;
        selectedInputLanguage = null;
        invalidateTranslation();
    }

    /** Injection point before the native loader receives the request. */
    public static synchronized void onNativeRequest(Object owner, Object request) {
        if (!StableCaptionBlocks.isEnabled() || owner != selectedHandler.get() || selectionDisabled) {
            traceResult("request", owner, request, null, !StableCaptionBlocks.isEnabled()
                    ? "disabled" : selectionDisabled ? "selection-disabled" : "other-handler");
            return;
        }
        try {
            Object catalog = ((CaptionTrackHandlerInterface) owner).patch_getCaptionManager().patch_getCaptionCatalogIdentity();
            if (nativeRequest != null && nativeRequest.matches(owner, request, catalog)) return;
            nativeRequest = catalog == null ? null : new NativeRequest(
                    new WeakReference<>(owner), new WeakReference<>(request), new WeakReference<>(catalog));
            traceResult("request", owner, request, null, catalog == null ? "no-catalog" : "bound");
        } catch (Exception ex) {
            Logger.printException(() -> "onNativeRequest failure", ex);
        }
    }

    private static void traceResult(String stage, Object owner, Object request, Object timeline, String status) {
        if (CaptionWidthTrace.enabled()) CaptionWidthTrace.log("diag-" + stage,
                "owner=" + CaptionWidthTrace.id(owner) + " request=" + CaptionWidthTrace.id(request)
                        + " timeline=" + CaptionWidthTrace.id(timeline) + " status=" + status);
    }

    private static boolean isUnselectedRequest(Object owner, @Nullable Object request) {
        return nativeRequest == null || !(owner instanceof CaptionTrackHandlerInterface handler)
                || !nativeRequest.matches(owner, request, handler.patch_getCaptionManager().patch_getCaptionCatalogIdentity());
    }

    /**
     * Sets the language to show as primary language of the given original track.
     *
     * @return If the track is a valid source.
     */
    static synchronized boolean requestOutput(AutoTranslateCaptionsPatch.CaptionTrackInterface original,
                                              String target) {
        Track selected = track(original);
        if (selected == null) return false;

        onVideoId(selected.video);
        String output = AutoTranslateCaptionsPatch.getLanguageKey(target);
        if (CaptionWidthTrace.enabled()) CaptionWidthTrace.log("diag-output",
                CaptionWidthTrace.track(original) + " target=" + CaptionPlaybackTrace.token(output));
        if (selected.source.equals(requestedSource) && output.equals(requestedTarget)) return true;
        requestedSource = selected.source;
        requestedTarget = output;

        List<StableCaptionBlocks.State> cached = new ArrayList<>();
        for (WeakReference<StableCaptionBlocks.State> reference : translatedStates) {
            StableCaptionBlocks.State state = reference.get();
            if (state != null && state.captured != null
                    && !state.captured.track.translated
                    && state.captured.track.source.equals(requestedSource)
                    && state.captured.track.language.equals(selected.language)) {
                cached.add(state);
            }
        }
        invalidateTranslation();
        for (StableCaptionBlocks.State state : cached) {
            Captured captured = state.captured;
            if (captured != null) attachTranslation(selected, captured.policy, state);
        }
        translationChanged(translatedToken);
        return true;
    }

    /**
     * @return The track to select to keep the primary language. The native player remembers the
     *         source track, while bilingual captions can use another language as primary language.
     */
    static synchronized PreferredCaptionLanguagePatch.CaptionTrackInterface primaryTrack(
            PreferredCaptionLanguagePatch.CaptionTrackInterface track) {
        try {
            if (track instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface original
                    && requestedSource != null && requestedSource.equals(sourceIdentity(original))) {
                var translated = AutoTranslateCaptionsPatch.createTranslation(
                        original, requestedTarget, Requester.getAppLocale());
                if (translated != null) return translated;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "primaryTrack failure", ex);
        }
        return track;
    }

    static synchronized void clearRequestedOutput() {
        requestedSource = null;
        requestedTarget = null;
    }

    /**
     * Called before a caption track is parsed.
     */
    static void setTrack(@Nullable Object object) {
        parsing.remove();
        Track track = track(object);
        if (track != null) parsing.set(track);
    }

    static boolean observing() {
        return parsing.get() != null;
    }

    /**
     * Injection point.
     * Result of a track request. Can be a cached native timeline.
     */
    public static synchronized void onNativeResult(Object owner, @Nullable Object request, @Nullable Object result) {
        if (!StableCaptionBlocks.isEnabled()) {
            traceResult("result", owner, request, result, "disabled");
            return;
        }

        try {
            if (isUnselectedRequest(owner, request)) {
                traceResult("result", owner, request, result, "owner-rejected");
                return;
            }
            if (!(request instanceof TranslatedCaptionPensPatch.CaptionRequestInterface captionRequest)
                    || !(result instanceof StableCaptionBlocks.Timeline timeline)) {
                traceResult("result", owner, request, result, "not-caption-timeline");
                return;
            }

            var input = captionRequest.patch_getCaptionTrack();
            Track track = track(input);
            if (CaptionWidthTrace.enabled()) CaptionWidthTrace.log("diag-result-track",
                    "request=" + CaptionWidthTrace.id(request) + " "
                            + CaptionWidthTrace.track(input instanceof PreferredCaptionLanguagePatch.CaptionTrackInterface caption ? caption : null));
            if (track == null || !isCurrent(track)) {
                traceResult("result", owner, request, timeline, track == null ? "track-rejected" : "track-stale");
                return;
            }
            StableCaptionBlocks.State state = timeline.patch_getBlockState();
            if (CaptionWidthTrace.enabled()) traceResult("result", owner, request, timeline,
                    state == null ? "no-state" : "state-" + CaptionWidthTrace.id(state)
                            + "/policy-" + (state.policy != null) + "/captured-" + (state.captured != null));
            if ((state == null || state.captured == null) && track.secondary != null && !track.translated
                    && !hasUploadedPair()) {
                traceResult("result", owner, request, timeline, "native-sample-queued");
                captureNativeSource(track, timeline, nativeRequest);
                return;
            }
            Captured captured = state == null ? null : state.captured;
            if (captured == null
                    || !track.source.equals(captured.track.source)
                    || !track.language.equals(captured.track.language)) {
                traceResult("result", owner, request, timeline, captured == null ? "no-capture" : "capture-track-mismatch");
                return;
            }

            state.nativeRequest = nativeRequest;
            attachTranslation(track, captured.policy, state);
            traceResult("result", owner, request, timeline, "accepted");
        } catch (Exception ex) {
            Logger.printException(() -> "onNativeResult failure", ex);
        }
    }

    /**
     * Injection point.
     * Called after the native handler installed a result. A new renderer is not updated
     * by the player while the video is paused, so this updates it once.
     */
    public static void onNativeResultReady(Object handler, @Nullable Object request, @Nullable Object result) {
        traceResult("install", handler, request, result, "native-handler-returned");
        if (!StableCaptionBlocks.isEnabled()) return;

        Utils.runOnMainThreadNowOrLater(() -> {
            try {
                // Playback updates the installed producer normally; only paused playback needs a preview.
                if (VideoState.getCurrent() != VideoState.PAUSED) return;
                if (!(request instanceof TranslatedCaptionPensPatch.CaptionRequestInterface captionRequest)
                        || !(result instanceof StableCaptionBlocks.Timeline timeline)) return;
                Track selected = track(captionRequest.patch_getCaptionTrack());
                StableCaptionBlocks.State state = timeline.patch_getBlockState();
                if (selected == null) return;
                synchronized (CaptionTracks.class) {
                    if (isUnselectedRequest(handler, request) || !isCurrent(selected)) return;
                    if (state == null || state.nativeSource && !dualCaptionEnabled()) {
                        // Turning bilingual captions off can install a cached styled primary.
                        if (dualCaptionEnabled()) return;
                    } else if (state.nativePair != null) {
                        if (isStaleMerge(state)) return;
                    } else {
                        CaptionSession translation = state.translation;
                        if (translation == null ? dualCaptionEnabled()
                                : translation != translatedSession || !translation.isActive()) return;
                    }
                }
                final long time = VideoInformation.getVideoTime();
                if (time >= 0 && Objects.equals(selected.video, VideoInformation.getVideoId())) {
                    ((CaptionTrackHandlerInterface) handler).patch_updateCaption(
                            time, VideoInformation.getPlaybackSpeed());
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onNativeResultReady failure", ex);
            }
        });
    }

    /** Sample immutable native windows off the UI thread; cache source metadata on the parsed result. */
    private static void captureNativeSource(Track track, StableCaptionBlocks.Timeline timeline, NativeRequest origin) {
        NativeRequest pending = nativeSourceRequests.get(timeline);
        if (pending == origin || pending == null && nativeSourceRequests.size() >= MAX_BOUND_STATES) return;
        nativeSourceRequests.put(timeline, origin);
        Utils.runOnBackgroundThread(() -> {
            StableCaptionBlockPolicy captured = null;
            try {
                captured = StableCaptionBlockPolicy.fromNative(timeline, () -> {
                    synchronized (CaptionTracks.class) {
                        return nativeSourceRequests.get(timeline) == origin && nativeRequest == origin && origin.isInstalled() && isCurrent(track);
                    }
                });
            } catch (Exception ex) {
                Logger.printException(() -> "captureNativeSource failure", ex);
            }
            StableCaptionBlockPolicy policy = captured;
            Utils.runOnMainThread(() -> {
                synchronized (CaptionTracks.class) {
                    if (nativeSourceRequests.get(timeline) != origin) return;
                    nativeSourceRequests.remove(timeline);
                    if (policy == null || nativeRequest != origin || !origin.isInstalled() || !isCurrent(track)) {
                        traceResult("native-sample", origin.handler().get(), origin.request().get(), timeline,
                                policy == null ? "no-policy" : "owner-rejected");
                        return;
                    }
                    StableCaptionBlocks.State state = timeline.patch_getBlockState();
                    if (state == null) state = new StableCaptionBlocks.State(track.automatic);
                    state.nativeSource = true;
                    state.captured = new Captured(track, policy);
                    state.nativeRequest = origin;
                    timeline.patch_setBlockState(state);
                    traceResult("native-sample", origin.handler().get(), origin.request().get(), timeline, "accepted");
                    if (dualCaptionEnabled()) attachTranslation(track.withSecondary(secondaryLanguage()), policy, state);
                }
                if (!dualCaptionEnabled()) return;
                if (hasUploadedTracks()) {
                    reloadUploaded();
                } else {
                    Object handler = origin.handler().get();
                    Object request = origin.request().get();
                    if (handler != null && request != null) onNativeResultReady(handler, request, timeline);
                }
            });
        });
    }

    private static boolean isCurrent(Track track) {
        return !selectionDisabled
                && (video == null || track.video.equals(video))
                && (source == null || track.source.equals(source))
                && (selectedInputLanguage == null || selectedInputLanguage.equals(track.language));
    }

    /**
     * Called with the document of the track given to {@link #setTrack(Object)}.
     */
    static void observe(@Nullable Document document, @Nullable StableCaptionBlocks.State state) {
        Track track = parsing.get();
        parsing.remove();
        if (track == null || state == null) return;
        StableCaptionBlockPolicy primary;
        if (state.policy != null) {
            primary = state.policy;
        } else {
            primary = track.automatic
                    ? StableCaptionBlockPolicy.parseSource(document)
                    : StableCaptionBlockPolicy.parseManual(document);
        }
        if (primary == null) return;
        // Keep prefetched metadata on the timeline. Only its native callback may activate it.
        if (track.secondary != null) primary.sourceBlocks(track.language);
        state.captured = new Captured(track, primary);
    }

    /**
     * Toggling captions can reuse a cached timeline without another result callback.
     */
    static synchronized void restoreTranslation(StableCaptionBlocks.State state) {
        Captured captured = state.captured;
        if (captured == null || nativeRequest == null || state.nativeRequest != nativeRequest
                || !nativeRequest.isInstalled() || !isCurrent(captured.track)) return;

        String secondary = secondaryLanguage();
        if (secondary != null && captured.track.translated) return;

        attachTranslation(captured.track.withSecondary(secondary), captured.policy, state);
    }

    private static void invalidateTranslation() {
        CaptionSession session = translatedSession;
        translatedSession = null;
        translatedPolicy = null;
        translatedKey = null;
        translatedToken = null;
        translatedStates.clear();
        CaptionMenu.requestStatusRefresh();

        if (session != null) {
            session.invalidate();
            Utils.runOnBackgroundThread(CaptionBlockTranslator.DEFAULT::cancelInactive);
        }
    }

    private static void attachTranslation(Track track, StableCaptionBlockPolicy policy,
                                          @Nullable StableCaptionBlocks.State state) {
        if (state == null) return;

        String primary = track.source.equals(requestedSource) && requestedTarget != null
                ? requestedTarget : track.language;
        if (track.secondary != null && !track.source.equals(requestedSource)) {
            primary = PreferredCaptionLanguagePatch.blockTranslationTarget(
                    track.language,
                    CaptionLanguage.primaryPreference(),
                    PreferredCaptionLanguagePatch.hasUserSelectedTrack(),
                    Requester.getAppLocale());
        }

        boolean firstUploaded = primaryUploadPlanned && uploadedEnabled();
        boolean secondUploaded = secondaryUploadPlanned && uploadedEnabled();
        String secondary = track.secondary;
        if (secondary != null && CaptionOriginalLanguage.isVideoLanguage(Settings.SECONDARY_CAPTION_LANGUAGE.get())) {
            secondary = originalSecondaryOutput(secondary, track.language, primary, secondUploaded,
                    CaptionOriginalLanguage.forVideo(track.video) != null);
        }
        if (secondary == null && track.language.equals(primary) && !firstUploaded && !secondUploaded) {
            if (translatedSession != null) invalidateTranslation();
            state.translation = null;
            return;
        }
        String key = track.source + "|" + track.language + "|" + primary + "|" + secondary
                + "|" + firstUploaded + "|" + secondUploaded;
        if (translatedSession == null || !translatedSession.isActive()
                || translatedPolicy != policy || !key.equals(translatedKey)) {
            invalidateTranslation();

            Object token = new Object();
            translatedToken = token;
            translatedKey = key;
            translatedPolicy = policy;
            translatedSession = new CaptionSession(
                    policy.sourceBlocks(track.language),
                    track.language,
                    primary,
                    secondary,
                    CaptionBlockTranslator.DEFAULT,
                    Utils::runOnBackgroundThread,
                    () -> translationChanged(token),
                    () -> translationFailed(token), !firstUploaded, !secondUploaded);
        }

        state.translation = translatedSession;
        if (CaptionWidthTrace.enabled()) {
            NativeRequest stateRequest = state.nativeRequest;
            CaptionWidthTrace.log("diag-session",
                    "state=" + CaptionWidthTrace.id(state) + " session=" + CaptionWidthTrace.id(translatedSession)
                            + " request=" + (stateRequest == null ? "none" : CaptionWidthTrace.id(stateRequest.request().get()))
                            + " source=" + CaptionPlaybackTrace.token(track.language)
                            + " primary=" + CaptionPlaybackTrace.token(primary)
                            + " secondary=" + CaptionPlaybackTrace.token(secondary)
                            + " primaryNative=" + firstUploaded + " secondaryNative=" + secondUploaded);
        }

        translatedStates.removeIf(reference -> reference.get() == null || reference.get() == state);
        if (translatedStates.size() == MAX_BOUND_STATES) translatedStates.remove(0);
        translatedStates.add(new WeakReference<>(state));
        CaptionMenu.requestStatusRefresh();
    }

    @Nullable
    static String originalSecondaryOutput(@Nullable String original, String source, String primary,
                                          boolean direct, boolean verifiedLanguage) {
        if (original == null) return null;
        if (direct) return AutoTranslateCaptionsPatch.normalizeLanguageCode(original);
        String target = AutoTranslateCaptionsPatch.getLanguageKey(original);
        if (target.equals(primary)) return null;
        // The source itself can supply the second line without a translation request.
        if (target.equals(source)) return target;
        return verifiedLanguage ? CaptionLanguage.secondaryTranslationTarget(original, Locale.ROOT) : null;
    }

    private static void translationChanged(@Nullable Object token) {
        Utils.runOnMainThread(() -> {
            synchronized (CaptionTracks.class) {
                if (token != translatedToken || translatedSession == null) return;

                for (WeakReference<StableCaptionBlocks.State> reference : translatedStates) {
                    StableCaptionBlocks.State state = reference.get();
                    if (state != null && isCurrentPresentation(state))
                        StableCaptionBlocks.refreshTranslation(state, translatedSession);
                }
                CaptionMenu.requestStatusRefresh();
            }
        });
    }

    private static void translationFailed(Object token) {
        Utils.runOnMainThread(() -> {
            synchronized (CaptionTracks.class) {
                if (token != translatedToken || translatedSession == null) return;
                CaptionMenu.requestStatusRefresh();
                if (translatedSession.translatesPrimary()) {
                    Utils.showToastShort(StringRef.str("morphe_caption_block_translation_failed"));
                }
            }
        });
    }

    /**
     * Plans requests of the uploaded tracks of the output languages, so bilingual captions
     * can show uploaded text instead of a machine translation.
     * Called when the subtitle manager selects a track.
     */
    static synchronized void inspectUploadedTracks(
            PreferredCaptionLanguagePatch.SubtitleManagerInterface manager,
            @Nullable PreferredCaptionLanguagePatch.CaptionTrackInterface selected) {
        if (!Settings.DUAL_CAPTIONS_ENABLED.get()) return;
        Object catalogIdentity = manager.patch_getCaptionCatalogIdentity();
        if (catalogIdentity == null) return;
        String secondary = Settings.SECONDARY_CAPTION_LANGUAGE.get();
        if ("off".equalsIgnoreCase(secondary)) {
            invalidateUploaded();
            return;
        }
        String primary = CaptionLanguage.primaryPreference();
        boolean appLanguage = CaptionLanguage.isAppLanguage(primary);
        boolean secondaryAppLanguage = CaptionLanguage.isAppLanguage(secondary);
        boolean secondaryVideoLanguage = CaptionOriginalLanguage.isVideoLanguage(secondary);
        String selectedVideo = CaptionOriginalLanguage.videoId(selected);
        if (secondaryVideoLanguage) {
            secondary = CaptionOriginalLanguage.forSecondaryCaption(selectedVideo);
            if (secondary == null) {
                invalidateUploaded();
                return;
            }
        }
        if (appLanguage || secondaryAppLanguage) {
            String appTag = Requester.getAppLocale().toLanguageTag();
            if (appLanguage) primary = appTag;
            if (secondaryAppLanguage) secondary = appTag;
        }
        if ("off".equalsIgnoreCase(primary) || CaptionOriginalLanguage.isVideoLanguage(primary)
                || PreferredCaptionLanguagePatch.hasUserSelectedTrack()
                || (requestedSource != null && requestedTarget != null
                    && selected instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface track
                    && requestedSource.equals(sourceIdentity(track))
                    && requestedTarget.equals(AutoTranslateCaptionsPatch.getLanguageKey(track.patch_getLanguageCode())))) {
            primary = selected == null ? "" : selected.patch_getLanguageCode();
            appLanguage = false;
        }
        List<PreferredCaptionLanguagePatch.CaptionTrackInterface> catalog = manager.patch_getAllCaptionTracks();
        if (catalog == null) return;
        UploadedCandidate first = findUploadedTrack(catalog, primary, appLanguage);
        UploadedCandidate second;
        if (secondaryVideoLanguage) {
            second = findOriginalSecondaryTrack(catalog, selectedVideo, secondary, primary);
            if (second != null && selected instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface input
                    && second.track instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface candidate
                    && candidate.patch_getVssId().startsWith("a.")
                    && AutoTranslateCaptionsPatch.getLanguageKey(second.language)
                    .equals(AutoTranslateCaptionsPatch.getLanguageKey(secondary))
                    && isSameSource(input, candidate)) {
                // The native player already requests this ASR track. Reuse its source blocks.
                second = null;
            }
        } else {
            second = findUploadedTrack(catalog, secondary, secondaryAppLanguage);
        }
        if (selectedVideo != null) {
            if (first != null && !selectedVideo.equals(first.video)) first = null;
            if (second != null && !selectedVideo.equals(second.video)) second = null;
        }
        if (first != null && second != null && first.language.equals(second.language)) second = null;
        if ((first == null && second == null)
                || (first != null && second != null && !first.video.equals(second.video))) {
            invalidateUploaded();
            return;
        }
        onVideoId(first != null ? first.video : second.video);
        var key = new UploadedPlan(primary, secondary, sourceIdentity(first), sourceIdentity(second),
                AuthUtils.getAccountEpoch(), playbackNonce(manager));
        if (key.equals(uploadedKey) && uploadedCatalog.get() == catalogIdentity) return;

        uploadedKey = key;
        uploadedCatalog = new WeakReference<>(catalogIdentity);
        uploadedToken = new Object();
        uploaded = null;
        primaryUploadPlanned = first != null;
        secondaryUploadPlanned = second != null;
        primaryFromNative = false;
        List<UploadedLoad> loads = new ArrayList<>();
        if (first != null) loads.add(new UploadedLoad(first, true));
        if (second != null) loads.add(new UploadedLoad(second, false));
        pendingUploads = List.copyOf(loads);
        CaptionMenu.requestStatusRefresh();
        String primaryTrack = first == null ? null : first.language;
        String secondaryTrack = second == null ? null : second.language;
        Logger.printDebug(() -> "Uploaded caption tracks: primary=" + primaryTrack
                + " secondary=" + secondaryTrack);

        // A track that does not load in time is translated instead.
        Object token = uploadedToken;
        Utils.runOnMainThreadDelayed(() -> {
            final boolean missing;
            synchronized (CaptionTracks.class) {
                if (token != uploadedToken) return;
                // A native primary is only used together with the loaded secondary track.
                missing = primaryUploadPlanned && !primaryFromNative && (uploaded == null || uploaded.first() == null)
                        || secondaryUploadPlanned && (uploaded == null || uploaded.second() == null);
                if (uploaded == null || (uploaded.first() == null && !primaryFromNative)) primaryUploadPlanned = false;
                if (uploaded == null || uploaded.second() == null) secondaryUploadPlanned = false;
            }
            if (missing) {
                CaptionMenu.requestStatusRefresh();
                reloadUploaded();
            }
        }, UPLOADED_TRACK_TIMEOUT_MS);
    }

    @Nullable
    private static String sourceIdentity(@Nullable UploadedCandidate candidate) {
        return candidate != null
                && candidate.track instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface track
                ? sourceIdentity(track) : null;
    }

    @Nullable
    static UploadedCandidate findOriginalSecondaryTrack(List<PreferredCaptionLanguagePatch.CaptionTrackInterface> catalog,
                                                        @Nullable String videoId, String language, String primary) {
        if (CaptionLanguage.matchRank(language, primary) >= 2
                && AutoTranslateCaptionsPatch.getLanguageKey(language)
                .equals(AutoTranslateCaptionsPatch.getLanguageKey(primary))) return null;
        var candidate = PreferredCaptionLanguagePatch.findOriginalTrack(catalog, videoId, language, true);
        if (candidate == null) return null;
        String resolved = AutoTranslateCaptionsPatch.normalizeLanguageCode(candidate.patch_getLanguageCode());
        if (resolved.equals(AutoTranslateCaptionsPatch.normalizeLanguageCode(primary))) return null;
        return new UploadedCandidate(candidate, resolved, videoId);
    }

    /**
     * @param appLanguage If the language is the app language, which can also use
     *                    an uploaded track of the language without a region.
     */
    @Nullable
    static UploadedCandidate findUploadedTrack(
            List<PreferredCaptionLanguagePatch.CaptionTrackInterface> catalog, String language,
            boolean appLanguage) {
        UploadedCandidate exact = findUploadedTrack(catalog, language);
        if (exact != null || !appLanguage) return exact;
        String fallback = AutoTranslateCaptionsPatch.getLanguageKey(language);
        String script = Locale.forLanguageTag(language).getScript();
        if (!script.isEmpty() && !script.equals(Locale.forLanguageTag(fallback).getScript())) return null;
        return findUploadedTrack(catalog, fallback);
    }

    /**
     * @return The uploaded (not auto-generated and not translated) track of the language.
     */
    @Nullable
    static UploadedCandidate findUploadedTrack(
            List<PreferredCaptionLanguagePatch.CaptionTrackInterface> catalog, String language) {
        String target = AutoTranslateCaptionsPatch.normalizeLanguageCode(language);
        for (var item : catalog) {
            if (!(item instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface track)
                    || !target.equals(AutoTranslateCaptionsPatch.normalizeLanguageCode(track.patch_getLanguageCode()))
                    || sourceIdentity(track) == null || !track.patch_getVssId().startsWith(".")) continue;
            var fields = AutoTranslateCaptionsPatch.captionParameters(track.patch_getUrl());
            if (fields == null || fields.containsKey("tlang") || fields.containsKey("kind")) continue;
            return new UploadedCandidate(track, target, fields.get("v"));
        }
        return null;
    }

    /**
     * Injection point.
     * Called when the native caption track handler selects a track,
     * and requests the planned uploaded tracks with the same handler.
     */
    public static void fetchUploadedTracks(Object handler, @Nullable Object selected) {
        if (!StableCaptionBlocks.isEnabled()) return;

        try {
            if (!(selected instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface selectedTrack)) return;
            CaptionTrackHandlerInterface trackHandler = (CaptionTrackHandlerInterface) handler;
            var fields = AutoTranslateCaptionsPatch.captionParameters(selectedTrack.patch_getUrl());
            List<UploadedLoad> loads = new ArrayList<>();
            Object token;
            synchronized (CaptionTracks.class) {
                var manager = trackHandler.patch_getCaptionManager();
                if (fields == null || !isCurrentVideo(fields.get("v")) || selectedHandler.get() != trackHandler
                        || !ownsUploadedPlan(manager)) return;
                uploadedHandler = new WeakReference<>(trackHandler);
                if (pendingUploads.isEmpty()) return;
                for (UploadedLoad load : pendingUploads) {
                    // A caption file can take hundreds of megabytes once parsed. Reuse the native
                    // result of the selected track, if a secondary track is merged with it.
                    if (load.primary && pendingUploads.size() > 1
                            && isSameTrack(load.candidate.track, selectedTrack)) {
                        primaryFromNative = true;
                    } else {
                        loads.add(load);
                    }
                }
                pendingUploads = List.of();
                token = uploadedToken;
            }
            for (UploadedLoad load : loads) {
                trackHandler.patch_fetchCaption(load.candidate.track,
                        new UploadedCaptionCallback(token, load.primary));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "fetchUploadedTracks failure: " + ex.getClass().getSimpleName());
        }
    }

    private static void invalidateUploaded() {
        uploadedToken = new Object();
        uploadedKey = null;
        uploadedCatalog.clear();
        pendingUploads = List.of();
        uploaded = null;
        primaryUploadPlanned = secondaryUploadPlanned = primaryFromNative = false;
        uploadedHandler.clear();
    }

    private static boolean isSameTrack(Object candidate, AutoTranslateCaptionsPatch.CaptionTrackInterface selected) {
        if (candidate == selected) return true;
        return candidate instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface track
                && isSameSource(track, selected) && Objects.equals(track.patch_getUrl(), selected.patch_getUrl());
    }

    private static boolean isSameSource(AutoTranslateCaptionsPatch.CaptionTrackInterface first,
            AutoTranslateCaptionsPatch.CaptionTrackInterface second) {
        String identity = sourceIdentity(first);
        return identity != null && identity.equals(sourceIdentity(second));
    }

    /**
     * @return If both languages have an uploaded timeline, including a native primary that is
     *         merged with the next native result.
     */
    private static boolean hasUploadedPair() {
        UploadedCaptionPair pair = uploaded;
        return pair != null && uploadedEnabled() && (pair.first() != null || primaryFromNative)
                && pair.second() != null;
    }

    /**
     * Selects the current track again, so the native result is merged with the uploaded tracks.
     */
    private static void reloadUploaded() {
        try {
            CaptionTrackHandlerInterface handler;
            synchronized (CaptionTracks.class) {
                // A delayed result must not reload the native track after CC was turned off.
                if (selectionDisabled) return;
                handler = uploadedHandler.get();
                if (handler != null && (handler != selectedHandler.get() || uploadedCatalog.get() == null
                        || uploadedCatalog.get() != handler.patch_getCaptionManager().patch_getCaptionCatalogIdentity())) return;
            }
            if (handler != null) handler.patch_reloadCaption();
            else PreferredCaptionLanguagePatch.refreshCaptionSelection();
        } catch (Exception ex) {
            Logger.printException(() -> "reloadUploaded failure", ex);
        }
    }

    private static boolean uploadedEnabled() {
        if (!dualCaptionEnabled() || !isSelectedVideo(video)) return false;
        CaptionTrackHandlerInterface handler = uploadedHandler.get();
        return handler != null && handler == selectedHandler.get() && ownsUploadedPlan(handler.patch_getCaptionManager());
    }

    private static boolean ownsUploadedPlan(@Nullable PreferredCaptionLanguagePatch.SubtitleManagerInterface manager) {
        var plan = uploadedKey;
        Object catalog = uploadedCatalog.get();
        return plan != null && manager != null && catalog != null && manager.patch_getCaptionCatalogIdentity() == catalog
                && plan.account == AuthUtils.getAccountEpoch()
                && (plan.nonce == null || Objects.equals(plan.nonce, playbackNonce(manager)));
    }

    static synchronized boolean hasUploadedTracks() {
        return uploaded != null && uploadedEnabled();
    }

    /**
     * Injection point.
     * Adds the windows of the uploaded tracks to a result the native renderer installs,
     * so the renderer keeps the timing of all languages. Cached results are not changed.
     */
    @Nullable
    public static synchronized Object mergeUploadedTracks(Object handler, @Nullable Object request,
                                                           @Nullable Object result) {
        if (!StableCaptionBlocks.isEnabled()) return result;

        try {
            if (handler != uploadedHandler.get() || isUnselectedRequest(handler, request)
                    || !(result instanceof StableCaptionBlocks.Timeline timeline)
                    || !(request instanceof TranslatedCaptionPensPatch.CaptionRequestInterface captionRequest)
                    || !hasUploadedTracks()) return result;
            Track incoming = track(captionRequest.patch_getCaptionTrack());
            if (incoming == null || !isSelectedVideo(incoming.video) || !isCurrent(incoming)) return result;
            if (primaryFromNative) {
                // The native result is the primary track. Keep only the newest native result.
                if (Objects.requireNonNull(uploaded).second() == null) return result;
                StableCaptionBlocks.State merged = timeline.patch_getBlockState();
                if (merged != null && merged.unmergedPrimary != null) timeline = merged.unmergedPrimary;
                if (uploaded.first() != timeline) uploaded = new UploadedCaptionPair(timeline, uploaded.second());
            }
            if (nativeWindows(Objects.requireNonNull(uploaded).first()) || nativeWindows(uploaded.second())) {
                // Keep uploaded windows native; a missing output uses a separate translated window.
                // Cached windows and event lists remain unchanged.
                StableCaptionBlocks.Timeline sourceTimeline = timeline;
                boolean fallback = uploaded.first() == null || uploaded.second() == null;
                StableCaptionBlocks.State sourceState = sourceTimeline.patch_getBlockState();
                if (fallback) {
                    if (uploaded.first() != null) timeline = timeline.patch_mergeWith(uploaded.first());
                    if (uploaded.second() != null) timeline = timeline.patch_mergeWith(uploaded.second());
                } else timeline = uploaded.first().patch_mergeWith(uploaded.second());
                StableCaptionBlocks.State state = new StableCaptionBlocks.State(false);
                state.nativePair = new NativeCaptionPair(uploaded, fallback ? sourceTimeline : null);
                state.unmergedPrimary = sourceTimeline;
                state.nativeRequest = nativeRequest;
                state.mergedTracks = uploaded;
                if (fallback && sourceState != null && sourceState.captured != null) {
                    Captured captured = sourceState.captured;
                    state.captured = captured;
                    attachTranslation(captured.track.withSecondary(secondaryLanguage()), captured.policy, state);
                }
                timeline.patch_setBlockState(state);
                return timeline;
            }
            StableCaptionBlocks.State primary = timeline.patch_getBlockState();
            if (primary == null || primary.captured == null) return result;
            StableCaptionBlocks.State state = new StableCaptionBlocks.State(primary.automatic);
            state.unmergedPrimary = timeline;
            state.mergedTracks = uploaded;
            state.nativeRequest = nativeRequest;
            state.nativeSource = primary.nativeSource;
            state.policy = primary.policy;
            state.captured = primary.captured;
            // A native primary is already the base of the merge.
            if (uploaded.first() != null && uploaded.first() != timeline) {
                timeline = timeline.patch_mergeWith(uploaded.first());
            }
            if (uploaded.second() != null) timeline = timeline.patch_mergeWith(uploaded.second());
            attachTranslation(incoming, primary.captured.policy, state);
            timeline.patch_setBlockState(state);
            return timeline;
        } catch (Exception ex) {
            Logger.printException(() -> "mergeUploadedTracks failure", ex);
            return result;
        }
    }

    private static boolean nativeWindows(@Nullable StableCaptionBlocks.Timeline timeline) {
        if (timeline == null) return false;
        StableCaptionBlocks.State state = timeline.patch_getBlockState();
        return state == null || state.nativeSource;
    }

    static synchronized boolean isStaleMerge(StableCaptionBlocks.State state) {
        return state.mergedTracks == null || uploaded != state.mergedTracks
                || nativeRequest == null || nativeRequest != state.nativeRequest
                || !nativeRequest.isInstalled() || !uploadedEnabled();
    }

    /**
     * @param fallback Session that translates the languages without an uploaded track.
     * @return Text of the uploaded tracks at the time, or null if there are no uploaded tracks.
     */
    @Nullable
    static synchronized UploadedCaptionPair.Frame uploadedFrame(long time, @Nullable CaptionSession fallback) {
        UploadedCaptionPair current = uploaded;
        if (current == null || !uploadedEnabled()) return null;
        CaptionSession.Snapshot translated = fallback == null ? null
                : fallback.snapshot(time, VideoState.getCurrent() == VideoState.PAUSED);
        return current.at(time, translated == null ? "" : translated.primary,
                translated == null ? "" : translated.secondary, translated == null ? -1 : translated.start);
    }

    private static void publishUploaded(UploadedCaptionCallback callback,
                                        @Nullable StableCaptionBlocks.Timeline timeline) {
        synchronized (CaptionTracks.class) {
            CaptionTrackHandlerInterface handler = uploadedHandler.get();
            if (callback.token != uploadedToken || handler == null || handler != selectedHandler.get()
                    || !ownsUploadedPlan(handler.patch_getCaptionManager())) return;
            StableCaptionBlocks.Timeline first = uploaded == null ? null : uploaded.first();
            StableCaptionBlocks.Timeline second = uploaded == null ? null : uploaded.second();
            if (callback.primary) {
                first = timeline;
                primaryUploadPlanned = timeline != null;
            } else {
                second = timeline;
                secondaryUploadPlanned = timeline != null;
            }
            uploaded = first == null && second == null ? null : new UploadedCaptionPair(first, second);
        }
        Utils.runOnMainThread(() -> {
            synchronized (CaptionTracks.class) {
                if (callback.token != uploadedToken || !uploadedEnabled()) return;
            }
            CaptionMenu.requestStatusRefresh();
            reloadUploaded();
        });
    }

    /**
     * Result callback of an uploaded track request.
     * During patching this class implements the request callback interface of the native loader.
     */
    public static final class UploadedCaptionCallback {
        private final Object token;
        private final boolean primary;

        UploadedCaptionCallback(Object token, boolean primary) {
            this.token = token;
            this.primary = primary;
        }

        /**
         * Called by the native loader.
         */
        public void onResult(@Nullable Object result) {
            try {
                // A track without any cues has at most one event time.
                publishUploaded(this, result instanceof StableCaptionBlocks.Timeline timeline
                        && timeline.patch_getCaptionEventTimes().size() > 1 ? timeline : null);
            } catch (Exception ex) {
                Logger.printException(() -> "onResult failure", ex);
            }
        }

        /**
         * Called by the native loader.
         */
        public void onError(@Nullable Exception error) {
            try {
                Logger.printDebug(() -> "Uploaded caption track request failed: " + (error == null ? "unknown" : error.getClass().getSimpleName()));
                publishUploaded(this, null);
            } catch (Exception ex) {
                Logger.printException(() -> "onError failure", ex);
            }
        }
    }
}
