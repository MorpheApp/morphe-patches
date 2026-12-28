/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/4213
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.AutoTranslateCaptionsPatch.nativeTag;
import static app.morphe.extension.youtube.patches.captions.AutoTranslateCaptionsPatch.sourceIdentity;

import android.os.Handler;
import android.os.Looper;

import androidx.annotation.Nullable;

import org.w3c.dom.Document;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.StringRef;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.captions.CaptionChannelMemory.Choice;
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

    private record Capture(Track track, StableCaptionBlocks.Timeline timeline, NativeRequest origin) {}
    @Nullable
    private static Capture latestCapture;
    private static boolean captureRunning;

    /** The handler event commits these three identities together. Retired requests keep only the weak owner. */
    record InstalledSelection(SelectionOwner owner, Track descriptor,
                              @Nullable PreferredCaptionLanguagePatch.CaptionTrackInterface nativeTrack) {}
    @Nullable private static InstalledSelection installedSelection;
    // Only the weak host binding survives a background selection. Never replay a saved track or request.
    @Nullable private static SelectionOwner waitingForForeground;
    private record OutputChoice(PlaybackCatalog catalog, Track source, String target) {}
    private static final List<OutputChoice> requestedOutputs = new ArrayList<>();

    @Nullable
    private static AcceptedSource acceptedSource;

    // A pending replacement must not keep an evicted timeline's source alive.
    static final class AcceptedSource {
        NativeRequest origin;
        final WeakReference<Captured> source;
        @Nullable CaptionBlockTranslator.Source translation;
        final List<WeakReference<StableCaptionBlocks.State>> states = new ArrayList<>();
        @Nullable CaptionSession session;

        AcceptedSource(NativeRequest origin, WeakReference<Captured> source,
                         @Nullable CaptionBlockTranslator.Source translation) {
            this.origin = origin;
            this.source = source;
            this.translation = translation;
        }

        boolean matches(NativeRequest request, @Nullable Captured captured) {
            return origin == request && captured != null && source.get() == captured;
        }

        void redraw() {
            for (WeakReference<StableCaptionBlocks.State> reference : states) {
                StableCaptionBlocks.State state = reference.get();
                if (state != null) StableCaptionBlocks.requestLayout(state);
            }
        }
    }

    @Nullable
    private static CaptionSession activeTranslation() {
        return acceptedSource == null ? null : acceptedSource.session;
    }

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

    record UploadedCandidate(Object track, UploadSource source) {
        boolean matches(Track selected) {
            return source.identity.equals(selected.source) && source.metadataLanguage.equals(selected.nativeLanguage);
        }
    }

    /** The installed output choice and its accepted native files. Changed only under the selection lock. */
    record Delivery(String primary, @Nullable String fallback, boolean selectedPrimary,
                    @Nullable UploadedCaptionCallback first, @Nullable UploadedCaptionCallback second,
                    @Nullable UploadedCaptionPair tracks) {
        /** Preserve the raw tag for file selection. Only provider keys discard regional detail. */
        static String target(String actual, String preference, boolean explicit, Locale locale) {
            if (explicit || "off".equalsIgnoreCase(preference) || CaptionLanguage.isVideoLanguage(preference))
                return actual;
            return CaptionLanguage.isAppLanguage(preference) ? locale.stripExtensions().toLanguageTag() : preference;
        }

        boolean reuse() { return selectedPrimary && tracks != null && tracks.second() != null; }
        boolean nativeFirst() { return reuse() || first != null && (first.pending() || tracks != null && tracks.first() != null); }
        boolean nativeSecond() { return second != null && (second.pending() || tracks != null && tracks.second() != null); }
        boolean sharedTarget() {
            return fallback != null
                    && CaptionLanguage.getLanguageKey(primary).equals(CaptionLanguage.getLanguageKey(fallback));
        }
        boolean bilingual() { return companion() != null; }

        // Two preferences can resolve to one provider target. Carry that primary through
        // source capture and paused updates even though it has no companion to display.
        boolean needsSource(Track track) {
            return !track.translated && (bilingual() || nativeFirst()
                    || !track.language.equals(CaptionLanguage.getLanguageKey(primary)));
        }

        @Nullable UploadedCaptionCallback failedUpload() {
            if (first != null && !nativeFirst()) return first;
            return second != null && !nativeSecond() ? second : null;
        }
        boolean completeNative() {
            return tracks != null && tracks.second() != null && (selectedPrimary || tracks.first() != null);
        }
        boolean windows() { return reuse() || tracks != null && (nativeWindows(tracks.first()) || nativeWindows(tracks.second())); }
        @Nullable String companion() {
            if (nativeSecond()) {
                String nativeLanguage = second.source.metadataLanguage;
                return CaptionLanguage.sameLanguage(nativeLanguage, primary) ? null : nativeLanguage;
            }
            return sharedTarget() ? null : fallback;
        }

        Delivery accepted(UploadedCaptionCallback attempt, StableCaptionBlocks.Timeline timeline) {
            var a = attempt == first ? timeline : tracks == null ? null : tracks.first();
            var b = attempt == second ? timeline : tracks == null ? null : tracks.second();
            return new Delivery(primary, fallback, selectedPrimary, first, second, new UploadedCaptionPair(a, b));
        }
    }

    /** Exact reciprocal callback descriptor. Native lookup may return a fresh wrapper/track. */
    record UploadSource(String identity, String metadataLanguage, String name) {
        @Nullable
        static UploadSource from(@Nullable Object object) {
            if (!(object instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface track)) return null;
            var fields = AutoTranslateCaptionsPatch.captionParameters(track.patch_getUrl());
            if (fields == null || fields.containsKey("tlang")) return null;
            String id = sourceIdentity(track, fields);
            return id == null ? null : new UploadSource(id, nativeTag(track.patch_getLanguageCode()),
                    fields.getOrDefault("name", ""));
        }
    }

    @Nullable private static Delivery delivery;
    @Nullable
    private static NativeRequest nativeRequest;

    /** Identifies a native catalog installation without keeping a retired player alive. */
    record PlaybackCatalog(WeakReference<PreferredCaptionLanguagePatch.SubtitleManagerInterface> manager,
                           @Nullable WeakReference<Object> identity, @Nullable WeakReference<Object> session,
                           @Nullable WeakReference<VideoInformation.PlaybackController> player, @Nullable Object epoch,
                           Object account, @Nullable String nonce) {
        @Nullable
        static PlaybackCatalog from(@Nullable PreferredCaptionLanguagePatch.SubtitleManagerInterface manager) {
            if (manager == null) return null;
            Object catalog = manager.patch_getCaptionCatalogIdentity();
            Object session = manager.patch_getCaptionNativeSession();
            var player = session instanceof AutoCaptionsPatch.CaptionSession nativeSession
                    ? nativeSession.patch_getCaptionPlayer() : null;
            if (player != null && !AutoCaptionsPatch.ownsSession(player, session)) return null;
            return new PlaybackCatalog(new WeakReference<>(manager), catalog == null ? null : new WeakReference<>(catalog),
                    session == null ? null : new WeakReference<>(session), player == null ? null : new WeakReference<>(player),
                    player == null ? null : VideoInformation.captionPlaybackEpoch(player),
                    AuthUtils.getAccountEpoch(), playbackNonce(manager));
        }

        boolean matches(@Nullable PreferredCaptionLanguagePatch.SubtitleManagerInterface current) {
            Object expected = identity == null ? null : identity.get();
            return expected != null && samePlayback(current) && current.patch_getCaptionCatalogIdentity() == expected;
        }

        // A CC choice survives a track list refresh in the same playback. Without a nonce,
        // the same manager can serve another video, so require the original catalog too.
        boolean matchesViewerChoice(PreferredCaptionLanguagePatch.SubtitleManagerInterface current) {
            return nonce == null || nonce.isEmpty() ? matches(current) : samePlayback(current);
        }

        boolean awaitingPlayer() {
            return player != null && epoch == null;
        }

        // A prefetched selection can precede player registration. Bind an observation once,
        // never a request. A later epoch always requires a new native selection.
        @Nullable PlaybackCatalog published(@Nullable PreferredCaptionLanguagePatch.SubtitleManagerInterface current) {
            if (!awaitingPlayer()) return matches(current) ? this : null;
            if (current == null || current != manager.get() || !VideoInformation.isForegroundCaptionPlayer(player.get())) return null;
            var live = from(current);
            return live != null && same(identity, live.identity) && sameBinding(live) && live.authorized() ? live : null;
        }

        // A missing player binding is supported by older hosts. Request retirement still revokes the source.
        boolean authorized() {
            return account == AuthUtils.getAccountEpoch()
                    && (player == null || epoch != null && epoch == VideoInformation.captionPlaybackEpoch(player.get()));
        }

        // A mid-roll changes the playback epoch and catalog. Only a viewer preference can
        // follow the returning native session. No request or delivery uses this predicate.
        boolean resumes(PlaybackCatalog previous) {
            return epoch != null && previous.epoch != null && epoch != previous.epoch
                    && session != null && player != null && nonce != null && !nonce.isEmpty() && sameBinding(previous);
        }

        // Both readers have validated their snapshots. Do not enter the native manager again.
        boolean sameInstallation(PlaybackCatalog other) {
            return epoch == other.epoch && same(identity, other.identity) && sameBinding(other);
        }

        private boolean sameBinding(PlaybackCatalog other) {
            return account == other.account && Objects.equals(nonce, other.nonce) && same(manager, other.manager)
                    && (session == null ? other.session == null : same(session, other.session))
                    && (player == null ? other.player == null : same(player, other.player));
        }

        private static boolean same(@Nullable WeakReference<?> current, @Nullable WeakReference<?> prior) {
            Object value = current == null ? null : current.get();
            return value != null && prior != null && value == prior.get();
        }

        boolean samePlayback(@Nullable PreferredCaptionLanguagePatch.SubtitleManagerInterface current) {
            if (current == null || manager.get() != current || !authorized()
                    || nonce != null && !nonce.equals(playbackNonce(current))) return false;
            if (session == null) return true;
            Object installed = current.patch_getCaptionNativeSession();
            return installed != null && session.get() == installed && (player == null || AutoCaptionsPatch.ownsSession(player.get(), installed));
        }
    }

    record SelectionOwner(WeakReference<CaptionTrackHandlerInterface> handler, PlaybackCatalog catalog) {
        @Nullable
        static SelectionOwner from(CaptionTrackHandlerInterface handler) {
            var catalog = PlaybackCatalog.from(handler.patch_getCaptionManager());
            return catalog == null ? null : new SelectionOwner(new WeakReference<>(handler), catalog);
        }

        boolean keepsForegroundOver(SelectionOwner other) {
            if (catalog.player == null || other.catalog.player == null) return false;
            var current = catalog.player.get();
            var incoming = other.catalog.player.get();
            return incoming != null && current != incoming && isInstalled() && VideoInformation.isForegroundCaptionPlayer(current);
        }

        boolean isInstalled() {
            try {
                var owner = handler.get();
                return owner != null && catalog.matches(owner.patch_getCaptionManager());
            } catch (RuntimeException ex) {
                Logger.printInfo(() -> "Caption owner unavailable: " + ex.getClass().getSimpleName());
                return false;
            }
        }
    }

    record NativeRequest(SelectionOwner owner, WeakReference<Object> request) {
        boolean identifies(@Nullable Object handler, @Nullable Object incoming) {
            return incoming != null && request.get() == incoming && owner.handler.get() == handler;
        }

        // Under the tracks lock. A native getter can install another request for the same
        // rendition. Revoke the checked installation only, before any more work is admitted.
        boolean confirmCurrent() {
            if (this != nativeRequest) return false;
            final boolean installed = owner.isInstalled();
            if (this != nativeRequest) return false;
            if (!installed) retireSelection();
            return installed;
        }
    }

    @Nullable
    private static CaptionTrackHandlerInterface selectedHandler() {
        return installedSelection == null ? null : installedSelection.owner.handler.get();
    }

    @Nullable
    private static String playbackNonce(@Nullable Object manager) {
        return manager instanceof KnownCaptionLanguages.Dispatcher dispatcher ? dispatcher.patch_captionPlaybackNonce() : null;
    }

    static synchronized boolean isCurrentPresentation(StableCaptionBlocks.State state, @Nullable NativeRequest origin) {
        if (origin == null) return state.nativeRequest == null && state.mergedTracks == null;
        return origin.confirmCurrent() && state.nativeRequest == origin
                && (state.mergedTracks == null || ownsTracks(state.mergedTracks))
                && (state.captured == null || ownsSource(state));
    }

    private static boolean ownsSource(StableCaptionBlocks.State state) {
        return state.captured != null && acceptedSource != null
                && acceptedSource.matches(state.nativeRequest, state.captured);
    }

    @Nullable
    static synchronized CaptionSession currentTranslation(StableCaptionBlocks.State state, @Nullable NativeRequest origin) {
        // The installed check already matches the captured source and request under this lock.
        if (origin == null || state.captured == null || acceptedSource == null
                || !isCurrentPresentation(state, origin)) return null;
        var session = activeTranslation();
        return session != null && session.isActive() ? session : null;
    }

    /** Read-only style queries need the attached document. Sampling and painting also check the installed player. */
    @Nullable
    static synchronized CaptionSession attachedTranslation(StableCaptionBlocks.State state, @Nullable NativeRequest origin) {
        CaptionSession session = activeTranslation();
        return session != null && origin != null && origin == nativeRequest && state.nativeRequest == origin
                && ownsSource(state) && session.isActive() ? session : null;
    }

    private CaptionTracks() {}

    @SuppressWarnings("ClassCanBeRecord")
    static final class Track {
        final String source, nativeLanguage, language, video, name;
        final boolean automatic, translated;

        Track(String source, String language, String video,
              boolean automatic, boolean translated, String name) {
            this.name = name;
            this.source = source;
            this.nativeLanguage = nativeTag(language);
            this.language = CaptionLanguage.getLanguageKey(language);
            this.video = video;
            this.automatic = automatic;
            this.translated = translated;
        }

        boolean sameRendition(@Nullable Track other) {
            return other != null && video.equals(other.video) && source.equals(other.source) && nativeLanguage.equals(other.nativeLanguage)
                    && translated == other.translated;
        }
    }

    /** The returned timeline owns this exact rendition. A native source needs no reading plan. */
    record Captured(Track track, @Nullable StableCaptionBlockPolicy policy,
                    @Nullable List<CaptionInterval.Text> nativeIntervals) {
        /** A prefetched source belongs to its timeline. Installation waits for the matching native result. */
        @Nullable static Captured fromXml(Track track, @Nullable Document document, @Nullable StableCaptionBlockPolicy planned) {
            var policy = planned != null ? planned : track.automatic
                    ? StableCaptionBlockPolicy.parseSource(document) : StableCaptionBlockPolicy.parseManual(document);
            if (policy == null) return null;
            if (!track.translated && dualEnabled(track.video)) {
                // Parsing can precede selection. Matching explicit targets normally produce
                // one provider role. Only warm that key here. intervals() always uses the
                // installed delivery, including a manual override or an uploaded companion.
                String secondary = Settings.SECONDARY_CAPTION_LANGUAGE.get();
                final boolean paired = track.automatic && (CaptionLanguage.translationLanguage(secondary) == null
                        || !secondary.equalsIgnoreCase(CaptionLanguageChoices.primaryPreference()));
                policy.sourceBlocks(track.language, paired);
            }
            return new Captured(track, policy, null);
        }

        List<? extends CaptionInterval> intervals(boolean paired) {
            return nativeIntervals != null ? nativeIntervals
                    : Objects.requireNonNull(policy).sourceBlocks(track.language, paired && track.automatic);
        }
    }

    /**
     * @return If a secondary language is selected, whether the captions menu toggle is on or off.
     */
    static boolean hasSecondaryLanguage() {
        return StableCaptionBlocks.isEnabled()
                && CaptionLanguage.hasSecondaryPreference(Settings.SECONDARY_CAPTION_LANGUAGE.get());
    }

    private static boolean dualEnabled() {
        return dualEnabled(VideoInformation.getVideoId());
    }

    private static boolean dualEnabled(@Nullable String videoId) {
        return hasSecondaryLanguage() && CaptionChannelMemory.isBilingualEnabledForVideo(videoId);
    }

    private static boolean ownsRendition(@Nullable PreferredCaptionLanguagePatch.NativeRendition selection) {
        // A missing menu selection can itself be the first observation of a withdrawn catalog.
        if (nativeRequest == null || !nativeRequest.confirmCurrent() || selection == null
                || !nativeRequest.owner.catalog.sameInstallation(selection.owner())) return false;
        if (selection.track() == installedSelection.nativeTrack) return true;
        // A native handler may rewrap the same exact track.
        return installedSelection.descriptor.sameRendition(track(selection.track()));
    }

    private static final CopyOnWriteArrayList<Runnable> controlListeners =
            new CopyOnWriteArrayList<>();

    static void observeControls(Runnable listener, boolean attached) {
        if (attached) controlListeners.addIfAbsent(listener);
        else controlListeners.remove(listener);
    }

    static void controlsChanged() {
        if (!controlListeners.isEmpty()) for (Runnable listener : controlListeners) listener.run();
    }

    /** Status and recovery belong to the same installed request and observed cue. */
    record Controls(@Nullable NativeRequest request, @Nullable CaptionSession.Retry retry,
                    @Nullable UploadedCaptionCallback upload, CaptionSession.SecondaryStatus status,
                    @Nullable CaptionSession.Snapshot sample, boolean enabled) {}

    /** Rank choices only. Export uses the precise source confirmed in its own catalog. */
    @Nullable static String transcriptLanguage(String video) {
        var selection = PreferredCaptionLanguagePatch.selectedRendition(video);
        synchronized (CaptionTracks.class) {
            if (delivery != null && ownsRendition(selection)) return delivery.primary;
        }
        return selection == null ? null : selection.track().patch_getLanguageCode();
    }

    static Controls controls() {
        var selection = PreferredCaptionLanguagePatch.selectedRendition(VideoInformation.getVideoId());
        synchronized (CaptionTracks.class) {
            final boolean enabled = dualEnabled();
            final boolean owned = ownsRendition(selection);
            if (!enabled || !owned) {
                return new Controls(null, null, null, CaptionSession.SecondaryStatus.NONE, null, enabled);
            }
            var session = activeTranslation();
            var reading = session == null ? null : session.observe(
                    VideoState.getCurrent() == VideoState.PAUSED ? VideoInformation.getVideoTime() : -1);
            var status = CaptionSession.SecondaryStatus.NONE;
            if (delivery != null && delivery.second == null && delivery.sharedTarget()) {
                status = CaptionSession.SecondaryStatus.SAME_LANGUAGE;
            } else if (delivery == null || !delivery.bilingual()) status = CaptionSession.SecondaryStatus.UNAVAILABLE;
            else if (delivery.nativeSecond()) {
                if (delivery.second.pending()) status = CaptionSession.SecondaryStatus.PREPARING;
            } else if (reading != null) status = reading.status();
            else status = latestCapture != null ? CaptionSession.SecondaryStatus.PREPARING
                    : CaptionSession.SecondaryStatus.UNAVAILABLE;
            var retry = reading == null ? null : reading.retry();
            return new Controls(nativeRequest, retry, retry == null && delivery != null ? delivery.failedUpload() : null, status,
                    reading == null ? null : reading.sample(), enabled);
        }
    }

    /** Actions belong to the exact installed request, including a single translated primary. */
    @Nullable static synchronized CaptionSession actionSession(@Nullable NativeRequest request) {
        return request != null && request.confirmCurrent() ? activeTranslation() : null;
    }

    static boolean retry(Controls displayed) {
        if (displayed.upload == null) {
            var session = actionSession(displayed.request);
            return session != null && displayed.retry != null && session.retry(displayed.retry);
        }
        // Ordinary selection echoes must never spin a failed native load. Retry only the displayed file.
        var failed = displayed.upload;
        var handler = failed.owner.handler.get();
        if (handler == null) return false;
        try {
            var catalog = handler.patch_getCaptionManager().patch_getAllCaptionTracks();
            if (catalog == null) return false;
            for (var item : catalog) {
                String tag = item == null ? null : item.patch_getLanguageCode();
                if (tag == null || !failed.source.metadataLanguage.equals(nativeTag(tag))
                        || !failed.source.equals(UploadSource.from(item))) continue;
                var replacement = new UploadedCaptionCallback(failed.owner, failed.source, item);
                synchronized (CaptionTracks.class) {
                    if (displayed.request == null || displayed.request != nativeRequest || !failed.isCurrentAttempt()
                            || failed != delivery.failedUpload()) return false;
                    failed.retire();
                    delivery = new Delivery(delivery.primary, delivery.fallback, delivery.selectedPrimary,
                            failed == delivery.first ? replacement : delivery.first,
                            failed == delivery.second ? replacement : delivery.second, delivery.tracks);
                    configureTranslation();
                    controlsChanged();
                }
                replacement.start(handler);
                return true;
            }
        } catch (RuntimeException ex) {
            Logger.printInfo(() -> "Could not retry native caption file", ex);
        }
        return false;
    }

    /** Presentation follows the installed roles, including pending files and timed-out fallbacks. */
    static synchronized boolean hasBilingualAppearance() {
        return delivery != null && delivery.bilingual() && nativeRequest != null && nativeRequest.confirmCurrent();
    }

    static void refreshAppearance() {
        CaptionTrackHandlerInterface handler;
        synchronized (CaptionTracks.class) {
            handler = selectedHandler();
            if (handler == null || !isSelectedVideo(VideoInformation.getVideoId())
                    || nativeRequest == null || !nativeRequest.confirmCurrent()) return;
        }
        long time = VideoInformation.getVideoTime();
        if (time >= 0) handler.patch_updateCaption(time, VideoInformation.getPlaybackSpeed());
    }

    static boolean dualCaptionEnabledForTrack(PreferredCaptionLanguagePatch.SubtitleManagerInterface manager,
                                              @Nullable Object track) {
        if (!StableCaptionBlocks.isEnabled() || !Settings.DUAL_CAPTIONS_ENABLED.get()) return false;
        String preference = Settings.SECONDARY_CAPTION_LANGUAGE.get();
        String video = CaptionOriginalLanguage.secondaryVideoId(track, preference, manager);
        String secondary = secondaryLanguage(video, preference, manager);
        if (secondary == null) return false;
        if (!CaptionLanguage.isAppLanguage(preference) || CaptionLanguage.translationLanguage(secondary) != null)
            return true;
        // Never replace a native translation with its source for an unavailable native-only locale.
        var catalog = manager.patch_getAllCaptionTracks();
        return video != null && catalog != null && findUploadedTrack(catalog, secondary, true, video) != null;
    }

    @Nullable
    private static String secondaryLanguage(@Nullable String videoId, String preference,
                                            @Nullable PreferredCaptionLanguagePatch.SubtitleManagerInterface manager) {
        if (!CaptionChannelMemory.isBilingualEnabledForVideo(videoId)
                || !CaptionLanguage.hasSecondaryPreference(preference)) return null;
        if (CaptionLanguage.isVideoLanguage(preference)) return CaptionOriginalLanguage.forSecondaryCaption(videoId, manager);
        // Preserve the actual tag until after native lookup. Providers support a smaller language set.
        return CaptionLanguage.isAppLanguage(preference) ? Requester.getAppLocale().stripExtensions().toLanguageTag() : preference;
    }

    /**
     * Applies a change of the captions menu toggle.
     * The native selection is applied again, but a cached original track may not load again.
     */
    static void setDualCaptionsEnabled(boolean enabled) {
        ChannelObservers.ensureRegistered();
        SelectionOwner owner;
        AcceptedSource previous;
        synchronized (CaptionTracks.class) {
            owner = installedSelection == null ? null : installedSelection.owner;
            if (!enabled) rememberPrimary();
            if (CaptionChannelMemory.isBilingualMemoryEnabled()) {
                // Save the choice only for the channel of the video in front, so the default
                // of other channels stays unchanged. Shorts use the default switch.
                if (VideoInformation.isShortsPlayerInFront()) {
                    Settings.DUAL_CAPTIONS_ENABLED.save(enabled);
                } else {
                    String video = installedSelection == null
                            ? VideoInformation.getVideoId() : installedSelection.descriptor.video;
                    String channelId = CaptionChannelMemory.resolveChannelIdForVideo(
                            video, VideoInformation.getVideoId(), VideoInformation.isVideoIdSet(),
                            VideoInformation.getChannelId());
                    CaptionChannelMemory.recordBilingualChoice(video, channelId, enabled);
                }
            } else {
                Settings.DUAL_CAPTIONS_ENABLED.save(enabled);
                // Turning on channel memory again must not restore choices older than this one.
                CaptionChannelMemory.clear(Choice.BILINGUAL);
            }
            previous = acceptedSource;
            // Revoke external work before native reselection, which may be delayed or reentrant.
            if (!enabled && installedSelection != null) {
                latestCapture = null;
                invalidateTranslation();
                resolveDelivery(installedSelection);
            }
        }

        applyDualCaptionsState(owner, previous, enabled);
    }

    private static void applyDualCaptionsState(@Nullable SelectionOwner owner, @Nullable AcceptedSource previous,
                                               boolean enabled) {
        refreshCaptionSelection(owner);
        // Never read a different player's position to resume a cached document.
        var player = owner == null ? null : owner.catalog.player;
        final long time = previous == null || player != null && !VideoInformation.isForegroundCaptionPlayer(player.get())
                ? -1 : VideoInformation.getVideoTime();

        Delivery next;
        synchronized (CaptionTracks.class) {
            next = enabled && owner != null && ownsSelection(owner) ? resolveDelivery(installedSelection) : null;
            if (previous != null) {
                if (previous == acceptedSource && previous.session != null && next != null && time >= 0)
                    previous.session.demand(time, VideoInformation.getPlaybackSpeed());
                previous.redraw();
            }
        }
        if (next != null) startUploads(owner.handler.get(), next);
        // A cached styled track may already be selected, including when both outputs are translations.
        if (enabled) reloadUploaded(owner, null);
        controlsChanged();
    }

    // Registered lazily so JVM unit tests that do not load Android ICU/VideoInformation keep working.
    private static final class ChannelObservers {
        static {
            VideoInformation.onChannelIdChange.addObserver(CaptionTracks::onChannelIdChanged);
        }

        static void ensureRegistered() {
            // Triggers class initialization once.
        }
    }

    private static void onChannelIdChanged(String channelId) {
        if (!StableCaptionBlocks.isEnabled()) return;
        try {
            CaptionChannelMemory.flushPendingBilingual(
                    VideoInformation.getVideoId(), channelId);
            if (!CaptionChannelMemory.isBilingualMemoryEnabled()) return;
            Utils.runOnMainThreadNowOrLater(CaptionTracks::reapplyChannelBilingual);
        } catch (Exception ex) {
            Logger.printException(() -> "onChannelIdChanged failure", ex);
        }
    }

    private static void reapplyChannelBilingual() {
        try {
            SelectionOwner owner = null;
            AcceptedSource previous = null;
            boolean desired = false;
            boolean needsUpdate = false;
            synchronized (CaptionTracks.class) {
                var waiting = waitingForForeground;
                String currentVideo = VideoInformation.getVideoId();
                if (waiting != null && !currentVideo.isEmpty()) {
                    UploadQueue.main.post(() -> resumeForeground(waiting, currentVideo));
                }
                if (installedSelection != null
                        && installedSelection.descriptor.video.equals(currentVideo)
                        && ownsSelection(installedSelection.owner)) {
                    desired = dualEnabled(installedSelection.descriptor.video);
                    boolean active = delivery != null && (delivery.fallback != null || delivery.second != null);
                    var manager = installedSelection.owner.catalog.manager.get();
                    boolean desiredPossible = desired
                            && manager != null
                            && dualCaptionEnabledForTrack(manager, installedSelection.nativeTrack);
                    if (active != desiredPossible) {
                        needsUpdate = true;
                        owner = installedSelection.owner;
                        previous = acceptedSource;
                        if (!desiredPossible) {
                            rememberPrimary();
                            latestCapture = null;
                            invalidateTranslation();
                            resolveDelivery(installedSelection);
                        }
                        desired = desiredPossible;
                    }
                }
            }
            if (needsUpdate) {
                applyDualCaptionsState(owner, previous, desired);
            } else {
                controlsChanged();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "reapplyChannelBilingual failure", ex);
        }
    }

    @Nullable
    static synchronized SelectionOwner selectionForVideo(String id) {
        return isSelectedVideo(id) ? installedSelection.owner : null;
    }

    static void refreshCaptionSelection(@Nullable SelectionOwner owner) {
        InstalledSelection selection;
        String target;
        synchronized (CaptionTracks.class) {
            if (owner == null || !ownsSelection(owner)) return;
            selection = installedSelection;
            target = requestedTarget(owner.catalog.manager.get(), selection.descriptor);
        }
        // The installer already validated this exact source. Only rebuild a requested
        // native translation, outside the lock. The setter rechecks the owner on reentry.
        var track = selection.nativeTrack;
        if (target != null && track instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface original) {
            try {
                var translated = AutoTranslateCaptionsPatch.createTranslation(original, target, Requester.getAppLocale());
                if (translated != null) track = translated;
            } catch (RuntimeException ex) {
                Logger.printException(() -> "Could not restore primary translation", ex);
            }
        }
        PreferredCaptionLanguagePatch.refreshCaptionSelection(owner, track);
    }

    static synchronized boolean ownsSelection(SelectionOwner owner) {
        return owner.isInstalled() && installedSelection != null && installedSelection.owner == owner;
    }

    static synchronized boolean isSelectedVideo(@Nullable String id) {
        return installedSelection != null && installedSelection.descriptor.video.equals(id);
    }

    @Nullable
    static Track track(@Nullable Object object) {
        if (!(object instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface track)) {
            return null;
        }
        try {
            var parameters = AutoTranslateCaptionsPatch.captionParameters(track.patch_getUrl());
            String key = sourceIdentity(track, parameters);
            if (key == null) return null;

            Objects.requireNonNull(parameters);

            // Track identity is independent of the bilingual toggle and of provider support.

            return new Track(
                    key,
                    track.patch_getLanguageCode(),
                    parameters.get("v"),
                    "asr".equals(parameters.get("kind")),
                    parameters.containsKey("tlang"), parameters.getOrDefault("name", ""));
        } catch (Exception ex) {
            Logger.printException(() -> "track failure", ex);
            return null;
        }
    }

    /**
     * Injection point.
     */
    public static void onVideoId(@Nullable String id) {
        if (!StableCaptionBlocks.isEnabled()) return;
        ChannelObservers.ensureRegistered();
        try {
            synchronized (CaptionTracks.class) {
                var waiting = waitingForForeground;
                if (waiting != null && id != null) UploadQueue.main.post(() -> resumeForeground(waiting, id));
                retireOtherVideo(id);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onVideoId failure", ex);
        }
    }

    private static void resumeForeground(SelectionOwner waiting, String video) {
        try {
            var handler = waiting.handler.get();
            synchronized (CaptionTracks.class) {
                if (waiting != waitingForForeground || handler == null
                        || !VideoInformation.isForegroundCaptionPlayer(waiting.catalog.player.get())) return;
                var manager = handler.patch_getCaptionManager();
                if (waiting.catalog.published(manager) == null) return;
                var committed = manager.patch_getSelectedCaptionTrack();
                if (!video.equals(CaptionOriginalLanguage.videoId(committed)) || waiting != waitingForForeground) return;
                waitingForForeground = null;
                if (!dualEnabled(video)) {
                    // Keep the handler for a later menu action. The native source is already loading.
                    select(handler, committed);
                    return;
                }
            }
            // The injected reload reads the current native selection, including a subsequent OFF.
            handler.patch_reloadCaption();
        } catch (RuntimeException ex) {
            Logger.printInfo(() -> "Caption owner no longer available", ex);
        }
    }

    private static void retireOtherVideo(@Nullable String id) {
        if (isSelectedVideo(id)) return;
        if (installedSelection != null) {
            var owner = installedSelection.owner;
            var player = owner.catalog.player;
            if (player != null && VideoInformation.isForegroundCaptionPlayer(player.get())
                    && isSelectedVideo(VideoInformation.getVideoId()) && owner.isInstalled()) return;
            retireSelection();
        }
        requestedOutputs.removeIf(choice -> !choice.source.video.equals(id) || choice.catalog.manager.get() == null);
    }

    /**
     * Injection point.
     * Only an actual selection of the player can change the source, never a late response.
     */
    public static void onSelectedTrack(Object owner, @Nullable Object object) {
        if (!StableCaptionBlocks.isEnabled() || !(owner instanceof CaptionTrackHandlerInterface handler)) return;
        ChannelObservers.ensureRegistered();
        try {
            Delivery selected;
            synchronized (CaptionTracks.class) {
                selected = select(handler, object);
            }
            startUploads(handler, selected);
        } catch (RuntimeException ex) {
            Logger.printException(() -> "Caption selection failed: " + ex.getClass().getSimpleName());
        }
    }

    @Nullable
    private static Delivery select(CaptionTrackHandlerInterface handler, @Nullable Object object) {
        if (waitingForForeground != null && waitingForForeground.handler.get() == handler) waitingForForeground = null;
        Track track = track(object);
        if (track == null || !(object instanceof PreferredCaptionLanguagePatch.CaptionTrackInterface nativeTrack)) {
            if (selectedHandler() == handler) clearSelection();
            return null;
        }

        var previous = installedSelection;
        var request = nativeRequest;
        SelectionOwner next = previous != null && previous.owner.handler.get() == handler ? previous.owner : null;
        final boolean reuse = next != null && next.isInstalled();
        if (previous != installedSelection || request != nativeRequest) return null;
        if (!reuse) {
            // Loss on this handler ends its authorization even if the successor isn't available yet.
            if (next != null) retireSelection();
            next = SelectionOwner.from(handler);
            if (next == null) return null;
            // A background catalog can be for the same video or a completely different one.
            if (next.catalog.awaitingPlayer()
                    || installedSelection != null && installedSelection.owner.keepsForegroundOver(next)) {
                waitingForForeground = next;
                return null;
            }
        }
        retireOtherVideo(track.video);
        if (installedSelection != null && (next != installedSelection.owner || !track.sameRendition(installedSelection.descriptor))) {
            if (next == installedSelection.owner) next = new SelectionOwner(next.handler, next.catalog);
            retireSelection();
        }
        installedSelection = new InstalledSelection(next, track, nativeTrack);
        var manager = next.catalog.manager.get();
        requestedOutputs.removeIf(choice -> choice.catalog.manager.get() == null
                || choice.catalog.manager.get() == manager && !choice.source.sameRendition(track));
        return reuse || next.isInstalled() ? resolveDelivery(installedSelection) : null;
    }

    /** A stale event can reveal a new installation. A pending selection has no request to revoke. */
    static synchronized void retireIfReplaced(PreferredCaptionLanguagePatch.SubtitleManagerInterface manager) {
        var origin = nativeRequest;
        if (origin != null && origin.owner.catalog.manager.get() == manager) origin.confirmCurrent();
    }

    static synchronized void onSelectionCleared(PreferredCaptionLanguagePatch.SubtitleManagerInterface manager) {
        if (waitingForForeground != null && waitingForForeground.catalog.manager.get() == manager)
            waitingForForeground = null;
        if (installedSelection != null && installedSelection.owner.catalog.manager.get() == manager) clearSelection();
    }

    /** Preserve the chosen target across OFF even when no provider session was needed. */
    private static void rememberPrimary() {
        var selected = installedSelection;
        var plan = delivery;
        if (selected == null || plan == null || selected.descriptor.nativeLanguage.equals(plan.primary)) return;
        var catalog = selected.owner.catalog;
        try {
            if (selected.owner.isInstalled() && requestedTarget(catalog.manager.get(), selected.descriptor) == null
                    && selected == installedSelection && plan == delivery)
                rememberOutput(catalog, selected.descriptor, plan.primary);
        } catch (RuntimeException ex) {
            Logger.printInfo(() -> "Caption preference unavailable: " + ex.getClass().getSimpleName());
        }
    }

    private static void clearSelection() {
        var previous = installedSelection;
        var request = nativeRequest;
        if (previous != null) {
            if (delivery != null && delivery.needsSource(previous.descriptor)) rememberPrimary();
            else clearRequestedOutput(previous.owner.catalog.manager.get());
        }
        if (previous == installedSelection && request == nativeRequest) retireSelection();
    }

    /** Injection point before the native loader receives the request. */
    public static void onNativeRequest(Object owner, Object request) {
        if (StableCaptionBlocks.isEnabled() && request instanceof TranslatedCaptionPensPatch.CaptionRequestInterface input) {
            bindNativeRequest(owner, input);
        }
    }

    static void bindNativeRequest(Object owner, TranslatedCaptionPensPatch.CaptionRequestInterface request) {
        try {
            InstalledSelection selection;
            NativeRequest prior;
            synchronized (CaptionTracks.class) {
                selection = installedSelection;
                prior = nativeRequest;
                if (selection == null || owner != selection.owner.handler.get()
                        || prior != null && prior.request.get() == request) return;
            }
            // Native access can run an inline selection. Never let an older read replace its result.
            Track incoming = track(request.patch_getCaptionTrack());
            if (!selection.descriptor.sameRendition(incoming)) return;
            SelectionOwner confirmed = selection.owner;
            final boolean awaitingCatalog = confirmed.catalog.identity == null;
            if (awaitingCatalog) {
                // A selection can precede catalog installation. Only the matching loader can complete it.
                confirmed = SelectionOwner.from((CaptionTrackHandlerInterface) owner);
                if (confirmed == null || confirmed.catalog.identity == null
                        || !selection.owner.catalog.samePlayback(confirmed.catalog.manager.get())) return;
            }
            final boolean installed = confirmed.isInstalled();
            Delivery deferred = null;
            synchronized (CaptionTracks.class) {
                if (selection != installedSelection || prior != nativeRequest) return;
                if (!installed) {
                    if (prior != null) retireSelection();
                    return;
                }
                latestCapture = null;
                nativeRequest = new NativeRequest(confirmed, new WeakReference<>(request));
                // Leave the previous cache dormant until the matching result arrives.
                invalidateTranslation();
                if (awaitingCatalog) {
                    installedSelection = new InstalledSelection(confirmed, selection.descriptor, selection.nativeTrack);
                    deferred = resolveDelivery(installedSelection);
                }
                controlsChanged();
                if (CaptionWidthTrace.enabled()) traceResult("request", owner, request, null, "bound");
            }
            if (deferred != null) startUploads((CaptionTrackHandlerInterface) owner, deferred);
        } catch (Exception ex) {
            Logger.printException(() -> "onNativeRequest failure", ex);
        }
    }

    private static void traceResult(String stage, @Nullable Object owner, @Nullable Object request,
                                    @Nullable Object timeline, String status) {
        CaptionWidthTrace.log("diag-" + stage,
                "owner=" + CaptionWidthTrace.id(owner) + " request=" + CaptionWidthTrace.id(request)
                        + " timeline=" + CaptionWidthTrace.id(timeline) + " status=" + status);
    }

    /**
     * Sets the language to show as primary language of the given original track.
     *
     * @return If the track is a valid source.
     */
    static boolean requestOutput(PreferredCaptionLanguagePatch.SubtitleManagerInterface manager,
                                              AutoTranslateCaptionsPatch.CaptionTrackInterface original,
                                              String target) {
        Track selected = track(original);
        if (selected == null || selected.translated) return false;

        var catalog = PlaybackCatalog.from(manager);
        if (catalog == null || catalog.identity == null) return false;
        String output = nativeTag(target);
        if (CaptionWidthTrace.enabled()) CaptionWidthTrace.log("diag-output",
                "track=" + CaptionWidthTrace.id(original) + " target=" + CaptionWidthTrace.token(output));
        Delivery next;
        CaptionTrackHandlerInterface handler;
        synchronized (CaptionTracks.class) {
            if (output.equals(requestedTarget(manager, selected))) return true;
            rememberOutput(catalog, selected, output);
            // The selector can run before the handler, or for a different installed player.
            if (installedSelection == null || !installedSelection.owner.catalog.matches(manager) || !isCurrent(selected)) return true;
            handler = selectedHandler();
            next = resolveDelivery(installedSelection);
            translationChanged(activeTranslation());
        }
        // A cached source may not generate another selection callback.
        startUploads(handler, next);
        return true;
    }

    private static void rememberOutput(PlaybackCatalog catalog, Track track, String target) {
        clearRequestedOutput(catalog.manager.get());
        requestedOutputs.add(new OutputChoice(catalog, track, target));
    }

    static synchronized void clearRequestedOutput(@Nullable PreferredCaptionLanguagePatch.SubtitleManagerInterface manager) {
        requestedOutputs.removeIf(choice -> choice.catalog.manager.get() == null || choice.catalog.manager.get() == manager);
    }

    @Nullable
    private static String requestedTarget(@Nullable PreferredCaptionLanguagePatch.SubtitleManagerInterface manager,
                                          @Nullable Track source) {
        for (int i = 0; i < requestedOutputs.size(); i++) {
            var choice = requestedOutputs.get(i);
            if (!choice.source.sameRendition(source) || manager != choice.catalog.manager.get()) continue;
            var live = choice.catalog.published(manager);
            if (live == null || i >= requestedOutputs.size() || requestedOutputs.get(i) != choice) return null;
            if (live != choice.catalog) requestedOutputs.set(i, new OutputChoice(live, choice.source, choice.target));
            return choice.target;
        }
        return null;
    }

    /**
     * Injection point.
     * Result of a track request. Can be a cached native timeline.
     */
    @Nullable
    public static Object mergeUploadedTracks(Object handler, @Nullable Object request, @Nullable Object result) {
        if (!StableCaptionBlocks.isEnabled() || !(result instanceof StableCaptionBlocks.Timeline timeline)
                || !(request instanceof TranslatedCaptionPensPatch.CaptionRequestInterface input)) return result;
        return bindNativeResult(handler, input, timeline);
    }

    static synchronized Object bindNativeResult(Object handler, TranslatedCaptionPensPatch.CaptionRequestInterface request,
                                                StableCaptionBlocks.Timeline result) {
        try {
            NativeRequest origin = nativeRequest;
            if (origin == null) return result;
            var timeline = result;
            if (!origin.identifies(handler, request) || !origin.confirmCurrent()) return result;
            Track selected = track(request.patch_getCaptionTrack());
            var state = timeline.patch_getBlockState();
            // The host can return a cached composite. Bind only its original, never its other lanes.
            if (state != null && state.unmergedPrimary != null) {
                if (state.nativeRequest != origin) return result;
                timeline = state.unmergedPrimary;
                state = timeline.patch_getBlockState();
            }
            if (selected == null || !isCurrent(selected) || !origin.confirmCurrent())
                return result;

            var captured = state == null ? null : state.captured;
            if (captured != null && !selected.sameRendition(captured.track)) {
                if (CaptionWidthTrace.enabled()) traceResult("result", handler, request, timeline, "capture-track-mismatch");
                return timeline;
            }
            acceptSource(captured);
            if (captured == null && delivery != null && delivery.needsSource(selected) && !delivery.completeNative()) {
                captureNativeSource(selected, timeline, origin);
            } else {
                latestCapture = null;
                if (captured != null) {
                    state.nativeRequest = origin;
                    attachTranslation(state);
                }
            }
            if (CaptionWidthTrace.enabled()) traceResult("result", handler, request, timeline,
                    captured == null ? "no-capture" : "accepted");
            if (origin != nativeRequest || delivery == null || delivery.tracks == null) return timeline;
            return merge(timeline, state, origin, delivery);
        } catch (Exception ex) {
            Logger.printException(() -> "mergeUploadedTracks failure", ex);
            return result;
        }
    }

    /** Only the newly composed timeline receives the merged state. The original belongs to YouTube. */
    private static StableCaptionBlocks.Timeline merge(StableCaptionBlocks.Timeline timeline,
            @Nullable StableCaptionBlocks.State primary, NativeRequest origin, Delivery plan) {
        UploadedCaptionPair loads = plan.tracks;
        // Native results belong to this request only. Never retain one in the loader slots.
        final boolean reuse = plan.reuse();
        var first = reuse ? timeline : loads.first();
        var second = loads.second();
        final boolean windows = plan.windows();
        // The overlay and a missing primary window both need an attached source.
        // During capture the original remains installed. A successful capture reloads the pair.
        if ((!windows || first == null) && (primary == null || attachedTranslation(primary, origin) == null))
            return timeline;
        final boolean complete = plan.completeNative();
        var merged = timeline;
        if (windows && complete) merged = first;
        else if (first != null && first != timeline) merged = timeline.patch_mergeWith(first);
        if (second != null && second != merged) merged = merged.patch_mergeWith(second);

        // Native calls may re-enter selection. Publish only to a fresh, still-owned result.
        if (merged == null || merged == timeline || merged == first || merged == second
                || !currentMerge(loads, origin)) return timeline;
        var state = new StableCaptionBlocks.State(!windows && primary.automatic);
        state.unmergedPrimary = timeline;
        state.nativeRequest = origin;
        state.mergedTracks = loads;
        if (windows) {
            var lanes = first == loads.first() ? loads : new UploadedCaptionPair(first, second);
            state.nativePair = new NativeCaptionPair(lanes, complete ? null : timeline);
        } else {
            state.policy = primary.policy;
        }
        if ((!windows || !complete) && primary != null && primary.captured != null) {
            state.captured = primary.captured;
            attachTranslation(state);
        }
        merged.patch_setBlockState(state);
        return merged;
    }

    /**
     * Injection point.
     * Called after the native handler installed a result. A new renderer is not updated
     * by the player while the video is paused, so this updates it once.
     */
    public static void onNativeResultReady(@Nullable Object handler, @Nullable Object request, @Nullable Object result) {
        if (!StableCaptionBlocks.isEnabled()) return;
        try {
            if (CaptionWidthTrace.enabled()) traceResult("install", handler, request, result, "native-handler-returned");
            NativeRequest origin;
            synchronized (CaptionTracks.class) {
                origin = nativeRequest;
                if (origin == null || !origin.identifies(handler, request) || !origin.confirmCurrent()) return;
            }
            Utils.runOnMainThreadNowOrLater(() -> refreshPaused(handler, request, result, origin));
        } catch (Exception ex) {
            Logger.printException(() -> "onNativeResultReady failure", ex);
        }
    }

    private static void refreshPaused(Object handler, @Nullable Object request, @Nullable Object result,
                                      NativeRequest origin) {
        try {
            // Playback updates the installed producer normally; only paused playback needs a preview.
            if (VideoState.getCurrent() != VideoState.PAUSED) return;
            if (!(request instanceof TranslatedCaptionPensPatch.CaptionRequestInterface captionRequest)
                    || !(result instanceof StableCaptionBlocks.Timeline timeline)) return;
            Track selected = track(captionRequest.patch_getCaptionTrack());
            StableCaptionBlocks.State state = timeline.patch_getBlockState();
            if (selected == null) return;
            synchronized (CaptionTracks.class) {
                if (!origin.confirmCurrent() || !isCurrent(selected)) return;
                final boolean needsSource = delivery != null && delivery.needsSource(selected);
                if (state == null || state.nativeRequest == null && state.captured == null) {
                    // Turning bilingual captions off can install a cached styled primary.
                    if (needsSource) return;
                } else if (state.nativePair != null) {
                    if (!isCurrentMerge(state, origin)) return;
                } else if (needsSource || !state.isNativeSource()) {
                    if (!isCurrentPresentation(state, origin) || needsSource && attachedTranslation(state, origin) == null) return;
                }
            }
            final long time = VideoInformation.getVideoTime();
            if (time >= 0 && Objects.equals(selected.video, VideoInformation.getVideoId())) {
                ((CaptionTrackHandlerInterface) handler).patch_updateCaption(
                        time, VideoInformation.getPlaybackSpeed());
            }
        } catch (Exception ex) {
            Logger.printException(() -> "refreshPaused failure", ex);
        }
    }

    /** One reader drains the newest selected timeline. Superseded work cannot publish. */
    private static void captureNativeSource(Track track, StableCaptionBlocks.Timeline timeline, NativeRequest origin) {
        if (latestCapture != null && latestCapture.timeline == timeline && latestCapture.origin == origin) return;
        latestCapture = new Capture(track, timeline, origin);
        controlsChanged();
        if (!captureRunning) startCapture(latestCapture);
    }

    private static synchronized boolean wantsCapture(Capture job) {
        return job.origin.confirmCurrent() && job == latestCapture && isCurrent(job.track);
    }

    private static void startCapture(Capture job) {
        captureRunning = true;
        Utils.runOnBackgroundThread(() -> {
            List<CaptionInterval.Text> intervals = null;
            try {
                if (wantsCapture(job)) {
                    intervals = NativeCaptionSource.read(job.timeline, () -> wantsCapture(job));
                }
            } catch (Exception ex) {
                Logger.printException(() -> "captureNativeSource failure", ex);
            }
            List<CaptionInterval.Text> result = intervals;
            Utils.runOnMainThread(() -> finishCapture(job, result));
        });
    }

    private static void finishCapture(Capture job, @Nullable List<CaptionInterval.Text> intervals) {
        try {
            final boolean reload;
            synchronized (CaptionTracks.class) {
                if (intervals == null || !wantsCapture(job)) return;
                var state = job.timeline.patch_getBlockState();
                if (state == null) state = new StableCaptionBlocks.State(job.track.automatic);
                state.captured = new Captured(job.track, null, intervals);
                state.nativeRequest = job.origin;
                job.timeline.patch_setBlockState(state);
                if (delivery == null || !delivery.needsSource(job.track) || delivery.completeNative()) return;
                acceptSource(state.captured);
                attachTranslation(state);
                reload = delivery != null && delivery.tracks != null;
            }
            if (reload) reloadUploaded(job.origin.owner, null);
            else onNativeResultReady(job.origin.owner.handler.get(), job.origin.request.get(), job.timeline);
        } catch (Exception ex) {
            Logger.printException(() -> "finishCapture failure", ex);
        } finally {
            synchronized (CaptionTracks.class) {
                if (latestCapture == job) {
                    latestCapture = null;
                    controlsChanged();
                }
                captureRunning = false;
                if (latestCapture != null) startCapture(latestCapture);
            }
        }
    }

    private static boolean isCurrent(Track track) {
        return installedSelection != null && track.sameRendition(installedSelection.descriptor);
    }

    private static void invalidateTranslation() {
        CaptionSession session = activeTranslation();
        if (session == null) return;
        acceptedSource.session = null;
        session.invalidate();
        Utils.runOnBackgroundThread(CaptionBlockTranslator.DEFAULT::cancelInactive);
    }

    /** A new request may reuse results only after accepting the very same native document. */
    private static void acceptSource(@Nullable Captured source) {
        var previous = acceptedSource;
        if (previous != null && previous.matches(nativeRequest, source)) return;
        invalidateTranslation();
        var cache = previous == null ? null : previous.translation;
        if (cache != null) {
            if (source != null && previous.source.get() == source && previous.origin.owner == nativeRequest.owner) {
                cache = cache.replaceRequest();
            } else {
                cache.retire();
                cache = null;
            }
        }
        acceptedSource = source == null ? null : new AcceptedSource(nativeRequest, new WeakReference<>(source), cache);
    }

    private static void attachTranslation(StableCaptionBlocks.State state) {
        NativeRequest origin = state.nativeRequest;
        AcceptedSource document = acceptedSource;
        if (document == null || !document.matches(origin, state.captured)) return;

        document.states.removeIf(reference -> reference.get() == null || reference.get() == state);
        if (document.states.size() == MAX_BOUND_STATES) document.states.remove(0);
        document.states.add(new WeakReference<>(state));
        // The composite only subscribes to redraws. Its original already chose both outputs.
        if (state.mergedTracks == null) configureTranslation();
    }

    private static void configureTranslation() {
        var document = acceptedSource;
        if (document == null || !document.origin.confirmCurrent() || document != acceptedSource || delivery == null) return;
        Captured source = document.source.get();
        if (source == null) return;
        var track = source.track;
        if (!delivery.needsSource(track) || delivery.completeNative() && delivery.windows()) {
            invalidateTranslation();
            return;
        }
        String primary = CaptionLanguage.getLanguageKey(delivery.primary);
        String secondary = delivery.companion();
        final boolean firstUploaded = delivery.nativeFirst();
        final boolean secondUploaded = delivery.nativeSecond();
        if (document.session == null || !document.session.isActive()
                || !document.session.matchesOutputs(primary, secondary, !firstUploaded, !secondUploaded)) {
            invalidateTranslation();
            if (document.translation == null)
                document.translation = CaptionBlockTranslator.DEFAULT.forDocument(document.origin.owner.catalog::authorized);
            document.session = new CaptionSession(source.intervals(secondary != null), track.language, primary, secondary,
                    document.translation, Utils::runOnBackgroundThread, CaptionTracks::translationChanged,
                    CaptionTracks::translationFailed, !firstUploaded, !secondUploaded);
        }
        if (CaptionWidthTrace.enabled()) CaptionWidthTrace.log("diag-session",
                "session=" + CaptionWidthTrace.id(document.session)
                        + " request=" + CaptionWidthTrace.id(document.origin.request.get())
                        + " source=" + CaptionWidthTrace.token(track.language)
                        + " primary=" + CaptionWidthTrace.token(primary)
                        + " secondary=" + CaptionWidthTrace.token(secondary)
                        + " primaryNative=" + firstUploaded + " secondaryNative=" + secondUploaded);

        controlsChanged();
    }

    @Nullable
    static String originalSecondaryTarget(@Nullable String original, String source, String primary,
                                          boolean verifiedLanguage) {
        if (original == null) return null;
        String target = CaptionLanguage.getLanguageKey(original);
        // Neither a shared target nor the source itself needs a second translation.
        if (target.equals(primary) || target.equals(source)) return target;
        return verifiedLanguage ? CaptionLanguage.secondaryTranslationTarget(original, Locale.ROOT) : null;
    }

    private static void translationChanged(@Nullable CaptionSession source) {
        if (source == null) return;
        var origin = source.weakSelf;
        Utils.runOnMainThread(() -> {
            synchronized (CaptionTracks.class) {
                CaptionSession current = activeTranslation();
                if (current == null || origin.get() != current || !acceptedSource.origin.confirmCurrent()) return;
                acceptedSource.redraw();
                controlsChanged();
            }
        });
    }

    private static void translationFailed(CaptionSession source) {
        var origin = source.weakSelf;
        Utils.runOnMainThread(() -> {
            synchronized (CaptionTracks.class) {
                CaptionSession current = activeTranslation();
                if (current == null || origin.get() != current || nativeRequest == null || !nativeRequest.confirmCurrent()) return;
                controlsChanged();
                if (current.translatesPrimary()) Utils.showToastShort(StringRef.str("morphe_caption_block_translation_failed"));
            }
        });
    }

    /** Resolve at the native selection boundary. Provider keys never identify a native edition. */
    @Nullable
    private static Delivery resolveDelivery(InstalledSelection selection) {
        var track = selection.descriptor;
        var manager = selection.owner.catalog.manager.get();
        String preference = Settings.SECONDARY_CAPTION_LANGUAGE.get();
        String secondary = secondaryLanguage(track.video, preference, manager);
        if (secondary == null || track.translated) {
            // Remembered intent may guide the native selector, but is never a single-lane provider grant.
            return installDelivery(track.nativeLanguage, null, false, null, null);
        }
        String requested = requestedTarget(manager, track);
        String preferred = requested == null ? CaptionLanguageChoices.primaryPreference() : requested;
        final boolean explicit = PreferredCaptionLanguagePatch.hasUserSelectedTrack(manager);
        final boolean app = !explicit && CaptionLanguage.isAppLanguage(preferred);
        String target = Delivery.target(track.nativeLanguage, preferred, explicit && requested == null,
                app ? Requester.getAppLocale() : Locale.ROOT);
        String output = CaptionLanguage.translationLanguage(target) == null ? track.nativeLanguage : nativeTag(target);
        String primary = CaptionLanguage.getLanguageKey(output);
        final boolean original = CaptionLanguage.isVideoLanguage(preference);
        final boolean selected = CaptionLanguage.sameLanguage(track.nativeLanguage, target);
        List<PreferredCaptionLanguagePatch.CaptionTrackInterface> catalog;
        try {
            catalog = manager.patch_getAllCaptionTracks();
        } catch (RuntimeException unavailable) {
            // A missing catalog cannot authorize reusing the previous target's files.
            Logger.printException(() -> "resolveDelivery failure: " + unavailable.getClass().getSimpleName());
            catalog = null;
        }
        if (catalog == null) catalog = List.of();
        var first = explicit || selected ? null : findUploadedTrack(catalog, target, app, track.video);
        var second = original ? findOriginalSecondaryTrack(catalog, track.video, secondary, target)
                : findUploadedTrack(catalog, secondary, CaptionLanguage.isAppLanguage(preference), track.video, primary);
        if (first != null && first.matches(track)) first = null;
        if (second != null && (second.matches(track)
                || CaptionLanguage.sameLanguage(second.source.metadataLanguage, target))) second = null;
        String fallback = original ? originalSecondaryTarget(secondary, track.language, primary,
                CaptionOriginalLanguage.forVideo(track.video) != null)
                : CaptionLanguage.secondaryTranslationTarget(secondary, Locale.ROOT);
        if (!selection.owner.isInstalled() || selection != installedSelection) return null;
        if (second == null && fallback == null && CaptionLanguage.isAppLanguage(preference))
            return installDelivery(track.nativeLanguage, null, false, null, null);
        // Keep the reason for one output, including a regional primary with the same provider key.
        if (primary.equals(fallback)) fallback = output;
        return installDelivery(output, fallback, selected && !track.automatic, first, second);
    }

    @Nullable
    static UploadedCandidate findOriginalSecondaryTrack(List<PreferredCaptionLanguagePatch.CaptionTrackInterface> catalog,
                                                        @Nullable String videoId, String language, String primary) {
        if (CaptionLanguage.matchRank(language, primary) >= 2
                && CaptionLanguage.getLanguageKey(language)
                .equals(CaptionLanguage.getLanguageKey(primary))) return null;
        var candidate = PreferredCaptionLanguagePatch.findOriginalTrack(catalog, videoId, language, true);
        if (candidate == null) return null;
        String resolved = CaptionLanguage.normalizeLanguageCode(candidate.patch_getLanguageCode());
        if (CaptionLanguage.sameLanguage(resolved, primary)) return null;
        var source = UploadSource.from(candidate);
        return source == null ? null : new UploadedCandidate(candidate, source);
    }

    /**
     * @param appLanguage If the language is the app language, which can also use
     *                    an uploaded track of the language without a region.
     */
    @Nullable
    static UploadedCandidate findUploadedTrack(
            List<PreferredCaptionLanguagePatch.CaptionTrackInterface> catalog, String language,
            boolean appLanguage, String video) {
        return findUploadedTrack(catalog, language, appLanguage, video, null);
    }

    @Nullable
    static UploadedCandidate findUploadedTrack(
            List<PreferredCaptionLanguagePatch.CaptionTrackInterface> catalog, String language,
            boolean appLanguage, String video, @Nullable String primary) {
        String target = CaptionLanguage.normalizeLanguageCode(language);
        String fallback = null;
        if (appLanguage && target.indexOf('-') >= 0) {
            String key = CaptionLanguage.getLanguageKey(target);
            String script = Locale.forLanguageTag(target).getScript();
            if (script.isEmpty() || script.equals(Locale.forLanguageTag(key).getScript())) fallback = key;
        }

        // Only a distinct companion can use a regional upload in place of provider translation.
        boolean regional = primary != null && !primary.equals(target) && target.indexOf('-') < 0;
        // Retain the first qualified fallback, but let any exact file win.
        UploadedCandidate alternative = null;
        for (var item : catalog) {
            if (!(item instanceof AutoTranslateCaptionsPatch.CaptionTrackInterface track)) continue;
            String metadata = track.patch_getLanguageCode();
            String tag = CaptionLanguage.normalizeLanguageCode(metadata);
            final boolean exact = tag.equals(target);
            if (!exact && (alternative != null || !tag.equals(fallback)
                    && !CaptionLanguage.sameLanguage(tag, target)
                    && !(regional && CaptionLanguage.isRegionalVariant(tag, target)))) continue;
            var fields = AutoTranslateCaptionsPatch.captionParameters(track.patch_getUrl());
            if (fields == null || !video.equals(fields.get("v")) || fields.containsKey("tlang") || fields.containsKey("kind")) continue;
            String id = sourceIdentity(track, fields);
            if (id == null) continue;
            var candidate = new UploadedCandidate(track, new UploadSource(id, nativeTag(metadata),
                    fields.getOrDefault("name", "")));
            if (exact) return candidate;
            alternative = candidate;
        }
        return alternative;
    }

    /** Under the selection lock. Install both attempts before starting either native loader. */
    static Delivery installDelivery(String primary, @Nullable String fallback, boolean selected,
                                    @Nullable UploadedCandidate first, @Nullable UploadedCandidate second) {
        var a = retain(delivery == null ? null : delivery.first, first);
        var b = retain(delivery == null ? null : delivery.second, second);
        if (delivery != null && delivery.first == a && delivery.second == b && delivery.selectedPrimary == selected
                && delivery.primary.equals(primary) && Objects.equals(delivery.fallback, fallback)) return delivery;
        var old = delivery == null ? null : delivery.tracks;
        var left = old != null && a == delivery.first ? old.first() : null;
        var right = old != null && b == delivery.second ? old.second() : null;
        var next = new Delivery(primary, fallback, selected, a, b,
                left == null && right == null ? null : new UploadedCaptionPair(left, right));
        delivery = next;
        configureTranslation();
        controlsChanged();
        return next;
    }

    private static void startUploads(@Nullable CaptionTrackHandlerInterface handler, @Nullable Delivery plan) {
        if (handler == null || plan == null) return;
        if (plan.first != null) plan.first.start(handler);
        if (plan.second != null) plan.second.start(handler);
    }

    @Nullable
    private static UploadedCaptionCallback retain(@Nullable UploadedCaptionCallback previous,
                                                   @Nullable UploadedCandidate candidate) {
        UploadSource source = candidate == null ? null : candidate.source;
        if (previous != null) {
            if (previous.owner == installedSelection.owner && previous.source.equals(source)) return previous;
            previous.retire();
        }
        return source == null ? null : new UploadedCaptionCallback(installedSelection.owner, source, candidate.track);
    }

    /** Revoke publication before cancelling native callbacks or notifying observers. */
    private static void retireSelection() {
        installedSelection = null;
        nativeRequest = null;
        latestCapture = null;
        if (delivery != null) {
            if (delivery.first != null) delivery.first.retire();
            if (delivery.second != null) delivery.second.retire();
            delivery = null;
        }
        acceptSource(null);
        controlsChanged();
    }

    /** Re-select through the same still installed handler, never through an unrelated foreground manager. */
    private static void reloadUploaded(@Nullable SelectionOwner expected, @Nullable UploadedCaptionCallback cause) {
        try {
            CaptionTrackHandlerInterface handler;
            synchronized (CaptionTracks.class) {
                if (expected == null || !ownsSelection(expected)
                        || cause != null && !cause.belongsToDelivery()) return;
                handler = expected.handler().get();
            }
            if (handler != null) handler.patch_reloadCaption();
            if (cause != null) controlsChanged();
        } catch (Exception ex) {
            Logger.printException(() -> "reloadUploaded failure", ex);
        }
    }

    private static boolean nativeWindows(@Nullable StableCaptionBlocks.Timeline timeline) {
        if (timeline == null) return false;
        StableCaptionBlocks.State state = timeline.patch_getBlockState();
        return state == null || state.isNativeSource();
    }

    /** One coherent receipt for the rows of a single viewport pass. No receipt is retained between layouts. */
    record MergedOutput(@Nullable NativeRequest request, @Nullable UploadedCaptionPair tracks) {
        boolean contains(StableCaptionBlocks.Frame frame) {
            return request != null && frame.origin == request && frame.state.nativeRequest == request
                    && tracks != null && frame.state.mergedTracks == tracks;
        }

        boolean canPresent() { return currentMerge(tracks, request); }
    }

    static synchronized MergedOutput mergedOutput() { return new MergedOutput(nativeRequest, delivery == null ? null : delivery.tracks); }

    static boolean isCurrentMerge(StableCaptionBlocks.State state, @Nullable NativeRequest origin) {
        return state.mergedTracks != null && isCurrentPresentation(state, origin);
    }

    private static boolean ownsTracks(UploadedCaptionPair tracks) {
        return delivery != null && tracks == delivery.tracks;
    }

    private static synchronized boolean currentMerge(@Nullable UploadedCaptionPair tracks, @Nullable NativeRequest origin) {
        return tracks != null && origin != null && origin.confirmCurrent() && ownsTracks(tracks);
    }

    private static final class UploadQueue {
        static final Handler main = new Handler(Looper.getMainLooper());
    }

    /** One native loader attempt for one role. Only its first matching terminal callback can publish. */
    public static final class UploadedCaptionCallback {
        private final SelectionOwner owner;
        private final UploadSource source;
        @Nullable private Object pendingTrack;
        private boolean finished, timedOut;
        boolean pending() { return !finished && !timedOut; }
        private final Runnable timeout = this::timeout;
        private final Runnable refresh = this::refresh;

        UploadedCaptionCallback(SelectionOwner owner, UploadSource source, Object track) {
            this.owner = owner;
            this.source = source;
            pendingTrack = track;
        }

        private boolean belongsToDelivery() {
            return delivery != null && (this == delivery.first || this == delivery.second);
        }

        private boolean isCurrentAttempt() {
            return ownsSelection(owner) && belongsToDelivery();
        }

        private void start(CaptionTrackHandlerInterface handler) {
            Object nativeTrack;
            synchronized (CaptionTracks.class) {
                if (pendingTrack == null || !isCurrentAttempt()) return;
                nativeTrack = pendingTrack;
                pendingTrack = null;
                UploadQueue.main.postDelayed(timeout, UPLOADED_TRACK_TIMEOUT_MS);
            }
            try {
                handler.patch_fetchCaption(nativeTrack, this);
            } catch (Exception ex) {
                complete(null);
                Logger.printException(() -> "Uploaded caption request failed: " + ex.getClass().getSimpleName());
            }
        }

        private void retire() {
            UploadQueue.main.removeCallbacks(timeout);
            UploadQueue.main.removeCallbacks(refresh);
            pendingTrack = null;
        }

        private void timeout() {
            synchronized (CaptionTracks.class) {
                if (!isCurrentAttempt() || finished || timedOut) return;
                timedOut = true;
                configureTranslation();
            }
            refresh();
        }

        private void refresh() {
            reloadUploaded(owner, this);
        }

        private boolean matches(@Nullable Object request) {
            synchronized (CaptionTracks.class) {
                if (finished || !isCurrentAttempt()) return false;
            }
            return request instanceof TranslatedCaptionPensPatch.CaptionRequestInterface input
                    && source.equals(UploadSource.from(input.patch_getCaptionTrack()));
        }

        private void complete(@Nullable StableCaptionBlocks.Timeline result) {
            synchronized (CaptionTracks.class) {
                if (finished || !isCurrentAttempt()) return;
                finished = true;
                if (result != null) delivery = delivery.accepted(this, result);
                UploadQueue.main.removeCallbacks(timeout);
                if (timedOut && result == null) return;
                configureTranslation();
                UploadQueue.main.post(refresh);
            }
        }

        /** Native callback. Alternate loaders can rewrap the same exact rendition. */
        public void onResult(@Nullable Object request, @Nullable Object result) {
            try {
                if (!matches(request)) return;
                complete(result instanceof StableCaptionBlocks.Timeline timeline
                        && timeline.patch_getCaptionEventTimes().size() > 1 ? timeline : null);
            } catch (Exception ex) {
                Logger.printException(() -> "Uploaded caption result failed: " + ex.getClass().getSimpleName());
            }
        }

        public void onError(@Nullable Object request, @Nullable Exception error) {
            onResult(request, null);
        }
    }
}
