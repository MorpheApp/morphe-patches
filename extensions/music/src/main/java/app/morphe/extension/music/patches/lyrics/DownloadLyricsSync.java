/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6700
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import app.morphe.extension.music.patches.album.AlbumRequests;
import app.morphe.extension.music.patches.album.PlaylistRequest;
import app.morphe.extension.music.patches.lyrics.derive.LyricsRomanizer;
import app.morphe.extension.music.patches.lyrics.derive.LyricsTranslator;
import app.morphe.extension.music.patches.lyrics.derive.SectionDetector;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.LyricsMatch;
import app.morphe.extension.music.patches.lyrics.LyricsAvailability;
import app.morphe.extension.music.patches.lyrics.model.LyricsMerge;
import app.morphe.extension.music.patches.lyrics.model.LyricsPreference;
import app.morphe.extension.music.patches.lyrics.model.MetadataCleaner;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.requests.LyricsProvider;
import app.morphe.extension.music.patches.lyrics.requests.LyricsRequests;
import app.morphe.extension.music.patches.lyrics.romanizers.RubyGenerator;
import app.morphe.extension.music.patches.lyrics.storage.DownloadedLyricsStore;
import app.morphe.extension.music.patches.lyrics.storage.LyricsCache;
import app.morphe.extension.music.patches.lyrics.utils.CharactersConverter;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.queue.PlaylistQueueRenderer;

/**
 * Keeps {@link DownloadedLyricsStore} synchronized with in-app and native offline downloads.
 *
 * <p>Lookup is aligned with the foreground panel: it uses the full enabled provider list in
 * order, passes the captured videoId as an explicit {@link LyricsProvider.RequestContext} (so
 * videoId-keyed providers such as YTMusic/Captions work without a playing song), applies the same
 * match/cut-off gates, and then materializes the same derived state (translation, romanization,
 * ruby, sections) that the foreground would show under the current settings. Only transcription
 * is never requested automatically.
 */
@SuppressWarnings("unused")
public final class DownloadLyricsSync {

    private static final long SONG_METADATA_TIMEOUT_MS = 5_000L;
    private static final long PLAYLIST_TRACK_DELAY_MS = 300L;
    private static final long DERIVE_TIMEOUT_SECONDS = 45L;
    private static final int MIN_CUT_OFF_CHECK_SECONDS = 60;
    private static final long MIN_COMPLETE_MS_PER_SECOND = 500L;

    private static final ExecutorService executor = Executors.newSingleThreadExecutor(
            runnable -> {
                Thread thread = new Thread(runnable, "DownloadLyricsSync");
                thread.setDaemon(true);
                thread.setPriority(Thread.MIN_PRIORITY);
                return thread;
            });

    private static final Object STORE_LOCK = new Object();
    private static final Map<String, Integer> pendingVideoGenerations =
            new ConcurrentHashMap<>();
    private static final Set<String> cancelledVideoIds =
            Collections.newSetFromMap(new ConcurrentHashMap<>());
    private static final Map<String, Integer> videoGenerations = new ConcurrentHashMap<>();
    private static final AtomicInteger batchGeneration = new AtomicInteger();
    private static final AtomicInteger resolvingPlaylists = new AtomicInteger();
    private static final AtomicInteger queuedTotal = new AtomicInteger();
    private static final AtomicInteger processedCount = new AtomicInteger();
    private static final AtomicInteger savedCount = new AtomicInteger();

    private DownloadLyricsSync() {
    }

    /**
     * Injection point. Called when a single song or video download is queued.
     */
    public static void onVideoDownloaded(@Nullable String videoId) {
        if (!isEnabled() || videoId == null || videoId.isEmpty()) {
            return;
        }
        videoGenerations.merge(videoId, 1, Integer::sum);
        cancelledVideoIds.remove(videoId);
        enqueueVideo(videoId);
    }

    /**
     * Injection point. Called when a playlist or album download is queued.
     */
    public static void onPlaylistDownloaded(@Nullable String playlistId) {
        if (!isEnabled() || playlistId == null || playlistId.isEmpty()) {
            return;
        }
        final int batchGen = batchGeneration.get();
        resolvingPlaylists.incrementAndGet();
        executor.submit(() -> {
            try {
                if (batchGeneration.get() != batchGen || !isEnabled()) {
                    return;
                }
                // Do not require network here: cached lyrics and sidecars can still be promoted
                // while offline; network fetch is gated later per track.
                DownloadLyricsNotification.showResolving();
                List<String> videoIds = AlbumRequests.getPlaylistVideoIds(playlistId);
                Logger.printDebug(() -> "Queued " + videoIds.size()
                        + " tracks for offline lyrics from playlist " + playlistId);
                enqueuePlaylistBatch(videoIds, batchGen);
            } catch (Exception ex) {
                Logger.printException(() -> "onPlaylistDownloaded failure for " + playlistId, ex);
            } finally {
                resolvingPlaylists.decrementAndGet();
                maybeFinishSession();
            }
        });
    }

    /**
     * Injection point. Called when a downloaded song or video is removed.
     */
    public static void onVideoRemoved(@Nullable String videoId) {
        if (videoId == null || videoId.isEmpty()) {
            return;
        }
        final int removedGen = videoGenerations.merge(videoId, 1, Integer::sum);
        // Only the worker's finally block removes from pendingVideoGenerations so notification
        // progress counters cannot reset while a task is still running.
        if (pendingVideoGenerations.containsKey(videoId)) {
            cancelledVideoIds.add(videoId);
        }
        executor.submit(() -> {
            try {
                if (videoGenerations.getOrDefault(videoId, 0) == removedGen) {
                    synchronized (STORE_LOCK) {
                        DownloadedLyricsStore.delete(videoId);
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onVideoRemoved failure for " + videoId, ex);
            } finally {
                if (videoGenerations.getOrDefault(videoId, 0) == removedGen) {
                    cancelledVideoIds.remove(videoId);
                }
            }
        });
    }

    /**
     * Cancels all pending sync tasks and clears saved offline lyrics under {@link #STORE_LOCK}
     * so an in-flight worker cannot write files back after the clear completes.
     */
    public static long clearDownloaded() {
        long freed;
        synchronized (STORE_LOCK) {
            batchGeneration.incrementAndGet();
            freed = DownloadedLyricsStore.clear();
        }
        synchronized (DownloadLyricsSync.class) {
            savedCount.set(0);
            queuedTotal.set(0);
            processedCount.set(0);
        }
        DownloadLyricsNotification.cancel();
        return freed;
    }

    private static boolean isStale(String videoId, int batchGen) {
        return batchGeneration.get() != batchGen
                || pendingVideoGenerations.getOrDefault(videoId, -1) != batchGen
                || cancelledVideoIds.contains(videoId);
    }

    private static boolean saveIfCurrent(String videoId, int batchGen, Runnable write) {
        synchronized (STORE_LOCK) {
            if (isStale(videoId, batchGen)) {
                return false;
            }
            write.run();
            return true;
        }
    }

    /**
     * @return If lyrics of downloads are saved and used. When off, the downloaded lyrics are
     *         neither read nor written, as if the feature was not included.
     */
    public static boolean isEnabled() {
        return Settings.LYRICS_ENABLED.get() && Settings.LYRICS_AUTO_FETCH_DOWNLOADS.get();
    }

    private static void enqueuePlaylistBatch(List<String> videoIds, int batchGen) {
        if (batchGeneration.get() != batchGen || videoIds.isEmpty()) {
            return;
        }
        List<String> newIds = new ArrayList<>(videoIds.size());
        for (String videoId : videoIds) {
            if (videoId == null || videoId.isEmpty() || cancelledVideoIds.contains(videoId)) {
                continue;
            }
            if (claimPending(videoId, batchGen)) {
                newIds.add(videoId);
            }
        }
        if (newIds.isEmpty()) {
            return;
        }
        int total = queuedTotal.addAndGet(newIds.size());
        DownloadLyricsNotification.showProgress(processedCount.get(), total);
        for (String videoId : newIds) {
            submitVideoTask(videoId, true, batchGen);
        }
    }

    private static void enqueueVideo(String videoId) {
        final int batchGen = batchGeneration.get();
        if (!claimPending(videoId, batchGen)) {
            return;
        }
        queuedTotal.incrementAndGet();
        // Notification updates run on the background executor to avoid binder IPC on UI hooks.
        submitVideoTask(videoId, false, batchGen);
    }

    /**
     * Claims {@code videoId} for {@code batchGen}, allowing a newer generation (after
     * {@link #clearDownloaded()}) to supersede a stale cancelled entry.
     */
    private static boolean claimPending(String videoId, int batchGen) {
        while (true) {
            Integer existing = pendingVideoGenerations.putIfAbsent(videoId, batchGen);
            if (existing == null) {
                return true;
            }
            if (existing == batchGen) {
                return false;
            }
            if (pendingVideoGenerations.replace(videoId, existing, batchGen)) {
                return true;
            }
        }
    }

    private static void submitVideoTask(String videoId, boolean throttle, int batchGen) {
        executor.submit(() -> {
            boolean savedNow = false;
            boolean skippedByCancel = false;
            try {
                if (isStale(videoId, batchGen)) {
                    skippedByCancel = true;
                    return;
                }
                if (!isEnabled()) {
                    return;
                }
                DownloadLyricsNotification.showProgress(processedCount.get(), queuedTotal.get());
                boolean didNetworkFetch = fetchAndSave(videoId, batchGen);
                if (isStale(videoId, batchGen)) {
                    skippedByCancel = true;
                    return;
                }
                savedNow = DownloadedLyricsStore.contains(videoId);
                if (throttle && didNetworkFetch) {
                    Thread.sleep(PLAYLIST_TRACK_DELAY_MS);
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } catch (Exception ex) {
                Logger.printException(() -> "Download lyrics sync failure for " + videoId, ex);
            } finally {
                if (savedNow) {
                    savedCount.incrementAndGet();
                }
                pendingVideoGenerations.remove(videoId, batchGen);
                if (skippedByCancel) {
                    if (batchGeneration.get() == batchGen) {
                        queuedTotal.updateAndGet(v -> Math.max(0, v - 1));
                        if (!maybeFinishSession()) {
                            DownloadLyricsNotification.showProgress(
                                    processedCount.get(), queuedTotal.get());
                        }
                    } else {
                        maybeFinishSession();
                    }
                } else {
                    int done = processedCount.incrementAndGet();
                    if (!maybeFinishSession()) {
                        DownloadLyricsNotification.showProgress(done, queuedTotal.get());
                    }
                }
            }
        });
    }

    /**
     * Completes the notification session once no playlists are resolving and no tracks remain
     * pending, resetting counters for the next download batch.
     */
    private static boolean maybeFinishSession() {
        final int saved;
        final int total;
        synchronized (DownloadLyricsSync.class) {
            if (!pendingVideoGenerations.isEmpty() || resolvingPlaylists.get() > 0) {
                return false;
            }
            saved = savedCount.getAndSet(0);
            total = queuedTotal.getAndSet(0);
            processedCount.set(0);
        }
        DownloadLyricsNotification.showComplete(saved, total);
        return true;
    }

    /**
     * Promotes cached lyrics if present; otherwise fetches base lyrics from the network and then
     * materializes derived state (translation/romanization/section) as the foreground would.
     *
     * @return {@code true} if a network fetch was attempted.
     */
    private static boolean fetchAndSave(String videoId, int batchGen) {
        TrackInfo track = resolveTrackInfo(videoId);
        if (isStale(videoId, batchGen)) {
            return false;
        }

        Lyrics saved = DownloadedLyricsStore.load(videoId);
        boolean didNetwork = false;
        if (saved == null || saved.isEmpty()) {
            List<LyricsProvider> allProviders =
                    LyricsProviders.providersInOrder(Settings.LYRICS_SOURCE.get());
            boolean wantWordSync = Settings.LYRICS_WORD_SYNC.get();
            saved = tryPromoteFromCache(videoId, track, allProviders, wantWordSync, batchGen);
            if (saved == null && !isStale(videoId, batchGen)) {
                if (!Utils.isNetworkConnected()) {
                    Logger.printDebug(() -> "Skipped " + videoId
                            + " (offline and not cached)");
                    return false;
                }
                saved = fetchBaseLyrics(videoId, track, allProviders, wantWordSync, batchGen);
                didNetwork = true;
            }
        }

        if (saved != null && !saved.isEmpty() && !isStale(videoId, batchGen)) {
            // Always try to complete derived state; each step is a no-op when already present.
            materializeDerivedState(videoId, track, saved, batchGen);
        }
        return didNetwork;
    }

    @Nullable
    private static Lyrics tryPromoteFromCache(String videoId, @Nullable TrackInfo track,
                                              List<LyricsProvider> allProviders,
                                              boolean wantWordSync, int batchGen) {
        LyricsPreference preference = track == null ? null : LyricsCache.getPreference(videoId, track);
        if (preference != null && preference.preferred() != null
                && preference.preferred() != Lyrics.NOT_FOUND
                && !preference.preferred().isEmpty()) {
            Lyrics preferred = preference.preferred();
            if (!saveIfCurrent(videoId, batchGen,
                    () -> DownloadedLyricsStore.save(videoId, preferred))) {
                return null;
            }
            promoteDerivedExtras(videoId, track, preferred, batchGen);
            Logger.printDebug(() -> "Promoted preference for " + videoId
                    + " (" + preferred.providerName() + ")");
            return preferred;
        }

        List<String> providerNames = new ArrayList<>(allProviders.size());
        for (LyricsProvider provider : allProviders) {
            providerNames.add(provider.name());
        }
        LyricsCache.CachedEntry cached = track == null
                ? null
                : LyricsCache.findBestCached(track, videoId, providerNames, wantWordSync);
        if (cached == null) {
            return null;
        }
        Lyrics lyrics = cached.lyrics();
        if (!saveIfCurrent(videoId, batchGen, () -> {
            DownloadedLyricsStore.save(videoId, lyrics);
            DownloadedLyricsStore.promoteSidecars(videoId, cached.cacheKey());
        })) {
            return null;
        }
        promoteDerivedExtras(videoId, track, lyrics, batchGen);
        Logger.printDebug(() -> "Promoted cached lyrics for "
                + videoId + " (" + cached.providerName() + ")");
        return lyrics;
    }

    /**
     * Fetches base lyrics using every enabled source (same order as foreground), with an explicit
     * captured videoId so videoId-keyed providers are eligible. No provider is excluded except
     * what the user disabled; transcription is never invoked.
     */
    @Nullable
    private static Lyrics fetchBaseLyrics(String videoId, @Nullable TrackInfo track,
                                          List<LyricsProvider> allProviders,
                                          boolean wantWordSync, int batchGen) {
        if (allProviders.isEmpty()) {
            return null;
        }
        final LyricsProvider.RequestContext context =
                new LyricsProvider.RequestContext(videoId, track == null ? 0L : track.durationSeconds() * 1000L);
        final TrackInfo queryTrack = track != null ? track : new TrackInfo("", "", "", 0);
        final boolean hasMetadata = hasUsableMetadata(track);

        List<TrackInfo> queryVariants = hasMetadata
                ? buildQueryVariants(track)
                : Collections.singletonList(queryTrack);

        Lyrics fallback = null;
        for (LyricsProvider provider : allProviders) {
            if (isStale(videoId, batchGen) || Thread.currentThread().isInterrupted()) {
                return null;
            }
            try {
                LyricsProvider.FetchResult result = fetchWithVariants(provider, queryTrack, queryVariants,
                        context, hasMetadata);
                if (result == null || result.lyrics() == null || result.lyrics() == Lyrics.NOT_FOUND) {
                    continue;
                }
                Lyrics lyrics = result.lyrics();
                if (hasMetadata && !LyricsMatch.isValidLyrics(lyrics, queryTrack)) {
                    continue;
                }
                // Blind/search results without a verifiable match are unsafe to pin to a download.
                if (hasMetadata && !isAcceptableResult(result, queryTrack, context)) {
                    Logger.printDebug(() -> "Rejected low-match lyrics for " + videoId
                            + " from " + provider.name());
                    continue;
                }
                if (!hasMetadata && !result.isVideoIdKeyed()) {
                    // Without metadata we can only trust a result bound to the requested videoId.
                    continue;
                }
                if (!wantWordSync || LyricsRequests.syncRank(lyrics) == 2) {
                    if (!saveIfCurrent(videoId, batchGen,
                            () -> DownloadedLyricsStore.save(videoId, lyrics))) {
                        return null;
                    }
                    Logger.printDebug(() -> "Fetched " + videoId + " via " + provider.name());
                    return lyrics;
                }
                if (fallback == null) {
                    fallback = lyrics;
                }
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return null;
            } catch (Exception ex) {
                Logger.printDebug(() -> "Offline lyrics fetch failed via "
                        + provider.name() + " for " + videoId, ex);
            }
        }
        final Lyrics fallbackToSave = fallback;
        if (fallbackToSave != null && saveIfCurrent(videoId, batchGen,
                () -> DownloadedLyricsStore.save(videoId, fallbackToSave))) {
            return fallbackToSave;
        }
        return null;
    }

    @Nullable
    private static LyricsProvider.FetchResult fetchWithVariants(LyricsProvider provider,
                                                                TrackInfo primary,
                                                                List<TrackInfo> variants,
                                                                LyricsProvider.RequestContext context,
                                                                boolean hasMetadata) throws Exception {
        // Always give the provider the explicit context (videoId binding). Providers that don't
        // use it ignore it via the default interface method.
        LyricsProvider.FetchResult first = fetchWithRetry(provider, primary, context);
        if (isUsable(first, primary, context, hasMetadata)) {
            return first;
        }
        if (!hasMetadata) {
            // No metadata to derive variants from; videoId-only attempt is the whole lookup.
            return null;
        }
        for (TrackInfo variant : variants) {
            if (variant == primary) {
                continue;
            }
            LyricsProvider.FetchResult r = fetchWithRetry(provider, variant, context);
            if (isUsable(r, primary, context, hasMetadata)) {
                return r;
            }
        }
        return null;
    }

    @Nullable
    private static LyricsProvider.FetchResult fetchWithRetry(LyricsProvider provider,
                                                             TrackInfo track,
                                                             LyricsProvider.RequestContext context)
            throws Exception {
        LyricsProvider.FetchResult result = provider.fetch(track, context);
        if (!hasLyrics(result)) {
            return null;
        }
        if (!isCutOff(result.lyrics(), track)) {
            return result;
        }
        try {
            LyricsProvider.FetchResult retry = provider.fetch(track, context);
            return hasLyrics(retry) ? retry : result;
        } catch (InterruptedException ex) {
            throw ex;
        } catch (Exception ex) {
            Logger.printDebug(() -> "Provider retry failed: " + provider.name(), ex);
            return result;
        }
    }

    private static boolean hasLyrics(@Nullable LyricsProvider.FetchResult result) {
        return result != null && result.lyrics() != null && result.lyrics() != Lyrics.NOT_FOUND;
    }

    private static boolean isUsable(@Nullable LyricsProvider.FetchResult result,
                                    TrackInfo track,
                                    LyricsProvider.RequestContext context,
                                    boolean hasMetadata) {
        if (!hasLyrics(result)) {
            return false;
        }
        if (!hasMetadata) {
            // videoId-bound result is acceptable even without metadata.
            return result.isVideoIdKeyed();
        }
        return isAcceptableResult(result, track, context);
    }

    private static boolean isAcceptableResult(LyricsProvider.FetchResult result,
                                              TrackInfo track,
                                              LyricsProvider.RequestContext context) {
        if (result.isVideoIdKeyed()) {
            // The request videoId is the authoritative id for this background job.
            return result.grantsVideoIdTrust(context.videoId(), context.videoId(), track)
                    || result.isHighMatch(track);
        }
        if (result.isBlind()) {
            return false;
        }
        return result.isHighMatch(track) && LyricsMatch.isValidLyrics(result.lyrics(), track);
    }

    private static boolean isCutOff(Lyrics lyrics, TrackInfo track) {
        if (track == null || track.durationSeconds() < MIN_CUT_OFF_CHECK_SECONDS) {
            return false;
        }
        long lastEndMs = 0;
        for (LyricsLine line : lyrics.lines()) {
            lastEndMs = Math.max(lastEndMs, line.endTimeMs());
        }
        return lastEndMs > 0 && lastEndMs < track.durationSeconds() * MIN_COMPLETE_MS_PER_SECOND;
    }

    private static boolean hasUsableMetadata(@Nullable TrackInfo track) {
        return track != null
                && ((track.title() != null && !track.title().isEmpty())
                || (track.artist() != null && !track.artist().isEmpty()));
    }

    private static List<TrackInfo> buildQueryVariants(TrackInfo track) {
        LinkedHashSet<TrackInfo> ordered = new LinkedHashSet<>();
        ordered.add(track);
        ordered.addAll(CharactersConverter.variants(track));
        if (track.artist() != null) {
            for (String artist : MetadataCleaner.splitArtists(track.artist())) {
                if (!artist.equals(track.artist())) {
                    ordered.add(new TrackInfo(track.title(), artist, track.album(), track.durationSeconds()));
                }
            }
        }
        TrackInfo trusted = MetadataCleaner.trustedDashSplit(track.title(), track.artist(),
                track.album(), track.durationSeconds());
        if (trusted != null) {
            ordered.add(trusted);
        }
        TrackInfo dashSplit = MetadataCleaner.anyDashSplit(track.title(), track.album(), track.durationSeconds());
        if (dashSplit != null) {
            ordered.add(dashSplit);
        }
        TrackInfo dashSplitRev = MetadataCleaner.anyDashSplitReversed(track.title(), track.album(), track.durationSeconds());
        if (dashSplitRev != null) {
            ordered.add(dashSplitRev);
        }
        return new ArrayList<>(ordered);
    }

    /**
     * Materializes foreground-equivalent derived state for a saved base lyric. Runs only the
     * stages enabled by the current settings; never invokes transcription.
     */
    private static void materializeDerivedState(String videoId, @Nullable TrackInfo track,
                                                Lyrics base, int batchGen) {
        if (track == null || isStale(videoId, batchGen)) {
            // Without metadata we cannot run the same text-keyed derived providers; keep base.
            return;
        }
        final String source = base.providerName() != null ? base.providerName() : "";
        final List<String> sourceLines = textLines(base);

        Lyrics current = base;

        // Sections (AI/manual-detected structure) - only when enabled and missing, same as foreground.
        if (SectionDetector.isEnabled() && SectionDetector.needsDetection(current)
                && !isStale(videoId, batchGen)) {
            List<String> cachedSections = DownloadedLyricsStore.loadSections(videoId, sourceLines.size());
            if (cachedSections == null) {
                cachedSections = LyricsCache.getSectionAI(track, source, sourceLines);
            }
            List<String> sections = cachedSections;
            if (sections == null && Utils.isNetworkConnected()) {
                sections = detectSectionsBlocking(videoId, track, current, batchGen);
            }
            if (sections != null && !sections.isEmpty() && !isStale(videoId, batchGen)) {
                final List<String> finalSections = sections;
                Lyrics sectioned = SectionDetector.applySections(current, finalSections);
                if (sectioned != null) {
                    current = sectioned;
                    final Lyrics toSave = current;
                    saveIfCurrent(videoId, batchGen, () -> {
                        DownloadedLyricsStore.replace(videoId, toSave);
                        DownloadedLyricsStore.saveSections(videoId, finalSections);
                    });
                } else {
                    saveIfCurrent(videoId, batchGen,
                            () -> DownloadedLyricsStore.saveSections(videoId, finalSections));
                }
            }
        }

        // Translation - same gate and provider order as foreground.
        if (LyricsAvailability.translation() && !isStale(videoId, batchGen)) {
            final String language = LyricsAvailability.translationLanguage();
            if (!hasLanguageTranslation(current, language, sourceLines.size())) {
                List<String> cached = LyricsCache.findCachedTranslation(track, source, language, sourceLines);
                if (cached != null) {
                    final Lyrics baseForSave = current;
                    saveIfCurrent(videoId, batchGen, () -> {
                        DownloadedLyricsStore.saveTranslation(videoId, language, cached);
                        DownloadedLyricsStore.saveDerivedTranslation(videoId, baseForSave, language,
                                cached, false, false, null);
                    });
                } else if (Utils.isNetworkConnected()) {
                    translateBlocking(videoId, track, current, source, batchGen);
                }
            } else {
                // Persist embedded translation provenance into the derived record for completeness.
                persistEmbeddedTranslationIfMissing(videoId, current, batchGen);
            }
        }

        // Romanization (includes per-word readings/ruby data) - same gate/provider order as foreground.
        if (LyricsAvailability.romanization() && !isStale(videoId, batchGen)) {
            final String romanizationLanguage = LyricsRequests.romanizationLanguage();
            DownloadedLyricsStore.DerivedRomanization existing = loadDerivedRomanization(videoId, current);
            if (existing == null || !LyricsMerge.hasText(existing.lines())) {
                // Try cache before network.
                List<LyricsLine> cachedRoma = LyricsCache.getRomanization(track, source, sourceLines);
                if (LyricsMerge.hasText(cachedRoma)) {
                    final Lyrics baseForSave = current;
                    final List<LyricsLine> roma = cachedRoma;
                    saveIfCurrent(videoId, batchGen, () -> {
                        DownloadedLyricsStore.saveRomanization(videoId, roma, sourceLines);
                        DownloadedLyricsStore.saveDerivedRomanization(videoId, baseForSave, roma,
                                romanizationLanguage,
                                LyricsMerge.anyWordHasRomaji(roma), false, false, false, null, null);
                    });
                } else {
                    romanizeBlocking(videoId, track, current, source, batchGen);
                }
            }
        }

        // Ruby (display reading overlay) follows foreground: local ruby can be applied without AI.
        // We keep it in the derived romanization payload by enriching when romanization exists.
        applyAndPersistLocalRuby(videoId, current, batchGen);
    }

    @Nullable
    private static List<String> detectSectionsBlocking(String videoId, TrackInfo track,
                                                       Lyrics base, int batchGen) {
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<List<String>> result = new AtomicReference<>();
        SectionDetector.detectInBackground(track, base, videoId,
                () -> !isStale(videoId, batchGen),
                sections -> {
                    result.set(sections);
                    latch.countDown();
                });
        awaitLatch(latch);
        return isStale(videoId, batchGen) ? null : result.get();
    }

    private static void translateBlocking(String videoId, TrackInfo track, Lyrics base,
                                          String source, int batchGen) {
        final CountDownLatch latch = new CountDownLatch(1);
        final String language = LyricsAvailability.translationLanguage();
        LyricsTranslator.translateInBackground(track, base, source, videoId,
                (translatedLines, fromGoogle, fromAI, aiModel, skipped, failureReason) -> {
                    try {
                        if (!skipped && translatedLines != null && !isStale(videoId, batchGen)) {
                            saveIfCurrent(videoId, batchGen, () -> {
                                DownloadedLyricsStore.saveTranslation(videoId, language, translatedLines);
                                DownloadedLyricsStore.saveDerivedTranslation(videoId, base, language,
                                        translatedLines, fromGoogle, fromAI, aiModel);
                            });
                        } else if (failureReason != null) {
                            Logger.printDebug(() -> "Offline translation unavailable for " + videoId
                                    + ": " + failureReason);
                        }
                    } finally {
                        latch.countDown();
                    }
                });
        awaitLatch(latch);
    }

    private static void romanizeBlocking(String videoId, TrackInfo track, Lyrics base,
                                         String source, int batchGen) {
        final CountDownLatch latch = new CountDownLatch(1);
        final String romanizationLanguage = LyricsRequests.romanizationLanguage();
        final List<String> sourceLines = textLines(base);
        LyricsRomanizer.romanizeInBackground(track, base, source,
                (romanizedLines, fromGoogle, fromAI, aiModel, perWord, localDictionary, fromEmbedded, skipped) -> {
                    try {
                        if (!skipped && romanizedLines != null && !romanizedLines.isEmpty()
                                && !isStale(videoId, batchGen)) {
                            saveIfCurrent(videoId, batchGen, () -> {
                                DownloadedLyricsStore.saveRomanization(videoId, romanizedLines, sourceLines);
                                DownloadedLyricsStore.saveDerivedRomanization(videoId, base, romanizedLines,
                                        romanizationLanguage, perWord, fromGoogle, fromAI, fromEmbedded,
                                        aiModel, localDictionary);
                            });
                        }
                    } finally {
                        latch.countDown();
                    }
                });
        awaitLatch(latch);
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            latch.await(DERIVE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    @Nullable
    private static DownloadedLyricsStore.DerivedRomanization loadDerivedRomanization(String videoId,
                                                                                     Lyrics base) {
        DownloadedLyricsStore.DerivedState state = DownloadedLyricsStore.loadDerivedState(videoId, base);
        return state == null ? null : state.romanization();
    }

    private static void persistEmbeddedTranslationIfMissing(String videoId, Lyrics base, int batchGen) {
        Map<String, List<LyricsLine>> byLang = base.translations();
        if (byLang == null || byLang.isEmpty()) {
            return;
        }
        String language = LyricsAvailability.translationLanguage();
        DownloadedLyricsStore.DerivedState state = DownloadedLyricsStore.loadDerivedState(videoId, base);
        if (state != null && state.translation() != null
                && state.translation().lines() != null && !state.translation().lines().isEmpty()) {
            return;
        }
        for (Map.Entry<String, List<LyricsLine>> entry : byLang.entrySet()) {
            String key = entry.getKey();
            if (key == null || key.startsWith(LyricsMerge.BACKGROUND_TRACK_PREFIX)) {
                continue;
            }
            if (!LyricsRequests.primarySubtag(key).equals(LyricsRequests.primarySubtag(language))) {
                continue;
            }
            if (!LyricsRequests.resolvedScript(key).equals(LyricsRequests.resolvedScript(language))) {
                continue;
            }
            List<LyricsLine> lines = entry.getValue();
            if (!LyricsMerge.hasText(lines) || lines.size() != base.lines().size()) {
                continue;
            }
            List<String> texts = new ArrayList<>(lines.size());
            for (LyricsLine line : lines) {
                texts.add(line.text());
            }
            saveIfCurrent(videoId, batchGen, () ->
                    DownloadedLyricsStore.saveDerivedTranslation(videoId, base, key, texts,
                            false, false, null));
            return;
        }
    }

    private static void applyAndPersistLocalRuby(String videoId, Lyrics base, int batchGen) {
        // Ruby is applied by the foreground from the saved base/romanization when displayed.
        // We intentionally do not rewrite the base here (it would invalidate fingerprints).
    }

    /** Promotes any already-cached derived translation and AI section labels without API calls. */
    private static void promoteDerivedExtras(String videoId, @Nullable TrackInfo track,
                                             Lyrics lyrics, int batchGen) {
        if (track == null) {
            return;
        }
        List<String> sourceLines = textLines(lyrics);
        String source = lyrics.providerName();

        String language = LyricsAvailability.translationLanguage();
        if (!hasLanguageTranslation(lyrics, language, sourceLines.size())) {
            List<String> cachedTranslation =
                    LyricsCache.findCachedTranslation(track, source, language, sourceLines);
            if (cachedTranslation != null) {
                saveIfCurrent(videoId, batchGen, () -> {
                    DownloadedLyricsStore.saveTranslation(videoId, language, cachedTranslation);
                    DownloadedLyricsStore.saveDerivedTranslation(videoId, lyrics, language,
                            cachedTranslation, false, false, null);
                });
            }
        }

        // Romanization cache promotion.
        List<LyricsLine> cachedRoma = LyricsCache.getRomanization(track, source, sourceLines);
        if (LyricsMerge.hasText(cachedRoma)
                && loadDerivedRomanization(videoId, lyrics) == null) {
            final List<LyricsLine> roma = cachedRoma;
            saveIfCurrent(videoId, batchGen, () -> {
                DownloadedLyricsStore.saveRomanization(videoId, roma, sourceLines);
                DownloadedLyricsStore.saveDerivedRomanization(videoId, lyrics, roma,
                        LyricsRequests.romanizationLanguage(),
                        LyricsMerge.anyWordHasRomaji(roma), false, false, false, null, null);
            });
        }

        List<String> cachedSections = LyricsCache.getSectionAI(track, source, sourceLines);
        if (cachedSections != null) {
            saveIfCurrent(videoId, batchGen, () ->
                    DownloadedLyricsStore.saveSections(videoId, cachedSections));
        }
    }

    private static boolean hasLanguageTranslation(Lyrics lyrics, String target, int lineCount) {
        Map<String, List<LyricsLine>> byLang = lyrics.translations();
        if (byLang == null || byLang.isEmpty()) {
            return false;
        }
        String targetLang = LyricsRequests.primarySubtag(target);
        String targetScript = LyricsRequests.resolvedScript(target);
        for (Map.Entry<String, List<LyricsLine>> entry : byLang.entrySet()) {
            String key = entry.getKey();
            if (key.startsWith(LyricsMerge.BACKGROUND_TRACK_PREFIX)) {
                continue;
            }
            if (!LyricsRequests.primarySubtag(key).equals(targetLang)
                    || !LyricsRequests.resolvedScript(key).equals(targetScript)) {
                continue;
            }
            List<LyricsLine> lines = entry.getValue();
            if (lines != null && lines.size() == lineCount && LyricsMerge.hasText(lines)) {
                return true;
            }
        }
        return false;
    }

    private static List<String> textLines(Lyrics lyrics) {
        List<LyricsLine> lines = lyrics.lines();
        List<String> texts = new ArrayList<>(lines.size());
        for (LyricsLine line : lines) {
            texts.add(line.text());
        }
        return texts;
    }

    @Nullable
    private static TrackInfo resolveTrackInfo(String videoId) {
        try {
            byte[] entry = AlbumRequests.getSongs(List.of(videoId), SONG_METADATA_TIMEOUT_MS)
                    .get(videoId);
            if (entry == null) {
                return null;
            }
            PlaylistQueueRenderer.Video song = PlaylistQueueRenderer.Video.parseFrom(entry);
            TrackInfo track = buildTrackInfo(AlbumRequests.songTitle(song), AlbumRequests.songArtist(song),
                    PlaylistRequest.parseDuration(AlbumRequests.songLength(song)));
            return hasUsableMetadata(track) ? track : null;
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not resolve track metadata for " + videoId, ex);
            return null;
        }
    }

    /**
     * Builds the track as {@link LyricsManager} does for the cache keys.
     */
    static TrackInfo buildTrackInfo(String rawTitle, String rawArtist, int durationSeconds) {
        String[] parsed = MetadataCleaner.parseCleanTitleAndArtist(rawTitle, rawArtist);
        return new TrackInfo(parsed[1], parsed[0], "", durationSeconds);
    }
}
