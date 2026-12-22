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
import java.util.function.Consumer;

import app.morphe.extension.music.patches.album.AlbumRequests;
import app.morphe.extension.music.patches.album.PlaylistRequest;
import app.morphe.extension.music.patches.lyrics.derive.LyricsRomanizer;
import app.morphe.extension.music.patches.lyrics.derive.LyricsTranslator;
import app.morphe.extension.music.patches.lyrics.derive.SectionDetector;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.LyricsMerge;
import app.morphe.extension.music.patches.lyrics.model.LyricsPreference;
import app.morphe.extension.music.patches.lyrics.model.MetadataCleaner;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.requests.LyricsProvider;
import app.morphe.extension.music.patches.lyrics.requests.LyricsRequests;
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
 * videoId-keyed providers such as YTMusic/Captions work without a playing song), and applies the
 * same match/cut-off gates. The translation, romanization and sections are saved too, but they are
 * only requested if the panel would request them by itself when the song is played. Transcription
 * is never requested.
 */
@SuppressWarnings("unused")
public final class DownloadLyricsSync {

    private static final long SONG_METADATA_TIMEOUT_MS = 5_000L;
    private static final long PLAYLIST_TRACK_DELAY_MS = 300L;
    private static final long DERIVE_TIMEOUT_SECONDS = 45L;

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
     * Promotes cached lyrics if present; otherwise fetches base lyrics from the network. Then adds
     * the translation, romanization and sections that are still missing.
     *
     * @return {@code true} if a network request was attempted.
     */
    private static boolean fetchAndSave(String videoId, int batchGen) throws InterruptedException {
        TrackInfo track = resolveTrackInfo(videoId);
        if (isStale(videoId, batchGen)) {
            return false;
        }

        boolean didNetwork = false;
        if (DownloadedLyricsStore.load(videoId) == null) {
            List<LyricsProvider> allProviders =
                    LyricsProviders.providersInOrder(Settings.LYRICS_SOURCE.get());
            boolean wantWordSync = Settings.LYRICS_WORD_SYNC.get();
            if (!promoteFromCache(videoId, track, allProviders, wantWordSync, batchGen)
                    && !isStale(videoId, batchGen)) {
                if (!Utils.isNetworkConnected()) {
                    Logger.printDebug(() -> "Skipped " + videoId
                            + " (offline and not cached)");
                    return false;
                }
                fetchBaseLyrics(videoId, track, allProviders, wantWordSync, batchGen);
                didNetwork = true;
            }
        }

        // The cache is keyed by the track, and the requests need its title.
        if (track != null && !isStale(videoId, batchGen)) {
            didNetwork |= addDerivedState(videoId, track, batchGen);
        }
        return didNetwork;
    }

    /**
     * @return If cached lyrics were saved.
     */
    private static boolean promoteFromCache(String videoId, @Nullable TrackInfo track,
                                            List<LyricsProvider> allProviders,
                                            boolean wantWordSync, int batchGen) {
        if (track == null) {
            return false;
        }
        LyricsPreference preference = LyricsCache.getPreference(videoId, track);
        if (preference != null && preference.preferred() != null
                && preference.preferred() != Lyrics.NOT_FOUND
                && !preference.preferred().isEmpty()) {
            Lyrics preferred = preference.preferred();
            Logger.printDebug(() -> "Promoting preference for " + videoId
                    + " (" + preferred.providerName() + ")");
            return saveIfCurrent(videoId, batchGen,
                    () -> DownloadedLyricsStore.save(videoId, preferred));
        }

        List<String> providerNames = new ArrayList<>(allProviders.size());
        for (LyricsProvider provider : allProviders) {
            providerNames.add(provider.name());
        }
        LyricsCache.CachedEntry cached =
                LyricsCache.findBestCached(track, videoId, providerNames, wantWordSync);
        if (cached == null) {
            return false;
        }
        Logger.printDebug(() -> "Promoting cached lyrics for "
                + videoId + " (" + cached.providerName() + ")");
        return saveIfCurrent(videoId, batchGen, () -> {
            DownloadedLyricsStore.save(videoId, cached.lyrics());
            DownloadedLyricsStore.promoteSidecars(videoId, cached.cacheKey());
        });
    }

    /**
     * Fetches base lyrics using every enabled source (same order as foreground), with an explicit
     * captured videoId so videoId-keyed providers are eligible. No provider is excluded except
     * what the user disabled; transcription is never invoked.
     */
    private static void fetchBaseLyrics(String videoId, @Nullable TrackInfo track,
                                        List<LyricsProvider> allProviders,
                                        boolean wantWordSync, int batchGen) throws InterruptedException {
        final LyricsProvider.RequestContext context =
                new LyricsProvider.RequestContext(videoId, track == null ? 0L : track.durationSeconds() * 1000L);
        final List<TrackInfo> queryVariants = track == null
                ? List.of(new TrackInfo("", "", "", 0))
                : buildQueryVariants(track);

        Lyrics fallback = null;
        for (LyricsProvider provider : allProviders) {
            if (isStale(videoId, batchGen)) {
                return;
            }
            try {
                Lyrics lyrics = fetchWithVariants(provider, track, queryVariants, context);
                if (lyrics == null) {
                    continue;
                }
                if (!wantWordSync || LyricsRequests.syncRank(lyrics) == 2) {
                    Logger.printDebug(() -> "Fetched " + videoId + " via " + provider.name());
                    saveIfCurrent(videoId, batchGen, () -> DownloadedLyricsStore.save(videoId, lyrics));
                    return;
                }
                if (fallback == null) {
                    fallback = lyrics;
                }
            } catch (InterruptedException ex) {
                throw ex;
            } catch (Exception ex) {
                Logger.printDebug(() -> "Offline lyrics fetch failed via "
                        + provider.name() + " for " + videoId, ex);
            }
        }
        final Lyrics fallbackToSave = fallback;
        if (fallbackToSave != null) {
            saveIfCurrent(videoId, batchGen, () -> DownloadedLyricsStore.save(videoId, fallbackToSave));
        }
    }

    /**
     * @param track The track of the download, or null if it is unknown.
     * @return The first result that is safe to pin to the download.
     */
    @Nullable
    private static Lyrics fetchWithVariants(LyricsProvider provider, @Nullable TrackInfo track,
                                            List<TrackInfo> queryVariants,
                                            LyricsProvider.RequestContext context) throws Exception {
        for (TrackInfo variant : queryVariants) {
            LyricsProvider.FetchResult result = LyricsManager.fetchWithRetry(
                    provider, new LyricsManager.VariantQuery(variant, 0, false), context);
            if (result != null && isAcceptableResult(result, track, context)) {
                return result.lyrics();
            }
        }
        return null;
    }

    private static boolean isAcceptableResult(LyricsProvider.FetchResult result,
                                              @Nullable TrackInfo track,
                                              LyricsProvider.RequestContext context) {
        if (track == null) {
            // Without metadata only a result bound to the requested video can be trusted.
            return result.isVideoIdKeyed();
        }
        if (!LyricsMatch.isValidLyrics(result.lyrics(), track)) {
            return false;
        }
        // The request videoId is the authoritative id for this background job.
        return result.isVideoIdKeyed()
                && result.grantsVideoIdTrust(context.videoId(), context.videoId(), track)
                || !result.isBlind() && result.isHighMatch(track);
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
     * Adds what is missing beside the saved lyrics. Cached results are always saved, because they
     * cost nothing.
     *
     * @return {@code true} if a network request was attempted.
     */
    private static boolean addDerivedState(String videoId, TrackInfo track, int batchGen)
            throws InterruptedException {
        // Loaded again, so the translations and romanization promoted from the cache are included.
        final Lyrics lyrics = DownloadedLyricsStore.load(videoId);
        if (lyrics == null) {
            return false;
        }
        final String source = lyrics.providerName() != null ? lyrics.providerName() : "";
        final List<String> sourceLines = textLines(lyrics);

        boolean didNetwork = addSections(videoId, track, lyrics, source, sourceLines, batchGen);
        didNetwork |= addTranslation(videoId, track, lyrics, source, sourceLines, batchGen);
        didNetwork |= addRomanization(videoId, track, lyrics, source, sourceLines, batchGen);
        return didNetwork;
    }

    private static boolean addSections(String videoId, TrackInfo track, Lyrics lyrics, String source,
                                       List<String> sourceLines, int batchGen)
            throws InterruptedException {
        if (!SectionDetector.needsDetection(lyrics)
                || DownloadedLyricsStore.loadSections(videoId, sourceLines.size()) != null) {
            return false;
        }
        List<String> cached = LyricsCache.getSectionAI(track, source, sourceLines);
        if (cached != null) {
            saveIfCurrent(videoId, batchGen, () -> DownloadedLyricsStore.saveSections(videoId, cached));
            return false;
        }
        if (!SectionDetector.isEnabled() || !canRequest(videoId, batchGen)) {
            return false;
        }
        awaitCallback(done -> SectionDetector.detectInBackground(track, lyrics,
                () -> !isStale(videoId, batchGen),
                sections -> {
                    try {
                        saveIfCurrent(videoId, batchGen,
                                () -> DownloadedLyricsStore.saveSections(videoId, sections));
                    } finally {
                        done.run();
                    }
                }));
        return true;
    }

    private static boolean addTranslation(String videoId, TrackInfo track, Lyrics lyrics, String source,
                                          List<String> sourceLines, int batchGen)
            throws InterruptedException {
        final String language = LyricsAvailability.translationLanguage();
        if (hasLanguageTranslation(lyrics, language, sourceLines.size())) {
            return false;
        }
        List<String> cached = LyricsCache.findCachedTranslation(track, source, language, sourceLines);
        if (cached != null) {
            saveIfCurrent(videoId, batchGen,
                    () -> DownloadedLyricsStore.saveTranslation(videoId, language, cached));
            return false;
        }
        final boolean wanted = LyricsAvailability.translation()
                && (Settings.LYRICS_TRANSLATE.get() || Settings.LYRICS_TRANSLATE_ONLY.get());
        if (!wanted || !canRequest(videoId, batchGen)) {
            return false;
        }
        awaitCallback(done -> LyricsTranslator.translateInBackground(track, lyrics, source,
                (lines, fromGoogle, fromAI, aiModel, skipped, failureReason) -> {
                    try {
                        if (lines != null) {
                            saveIfCurrent(videoId, batchGen,
                                    () -> DownloadedLyricsStore.saveDerivedTranslation(videoId, lyrics,
                                            language, lines, fromGoogle, fromAI, aiModel));
                        } else if (failureReason != null) {
                            Logger.printDebug(() -> "Offline translation unavailable for " + videoId
                                    + ": " + failureReason);
                        }
                    } finally {
                        done.run();
                    }
                }));
        return true;
    }

    private static boolean addRomanization(String videoId, TrackInfo track, Lyrics lyrics, String source,
                                           List<String> sourceLines, int batchGen)
            throws InterruptedException {
        if (LyricsMerge.hasText(lyrics.romanization())) {
            return false;
        }
        List<LyricsLine> cached = LyricsCache.getRomanization(track, source, sourceLines);
        if (LyricsMerge.hasText(cached)) {
            saveIfCurrent(videoId, batchGen,
                    () -> DownloadedLyricsStore.saveRomanization(videoId, cached, sourceLines));
            return false;
        }
        final boolean wanted = LyricsAvailability.romanization()
                && !LyricsRequests.isRomanizationOff()
                && (Settings.LYRICS_ROMANIZE.get() || Settings.LYRICS_ROMANIZE_ONLY.get());
        if (!wanted || isStale(videoId, batchGen)) {
            return false;
        }
        // Also asked while offline, because the local dictionaries need no network.
        final String language = LyricsRequests.romanizationLanguage();
        awaitCallback(done -> LyricsRomanizer.romanizeInBackground(track, lyrics, source,
                (lines, fromGoogle, fromAI, aiModel, perWord, localDictionary, fromEmbedded, skipped) -> {
                    try {
                        if (lines != null) {
                            saveIfCurrent(videoId, batchGen,
                                    () -> DownloadedLyricsStore.saveDerivedRomanization(videoId, lyrics,
                                            new DownloadedLyricsStore.DerivedRomanization(lines, language,
                                                    perWord, fromGoogle, fromAI, fromEmbedded, aiModel,
                                                    localDictionary)));
                        }
                    } finally {
                        done.run();
                    }
                }));
        return Utils.isNetworkConnected();
    }

    private static boolean canRequest(String videoId, int batchGen) {
        return !isStale(videoId, batchGen) && Utils.isNetworkConnected();
    }

    /**
     * @param request Starts a request, and calls the given runnable when it is done.
     */
    private static void awaitCallback(Consumer<Runnable> request) throws InterruptedException {
        final CountDownLatch latch = new CountDownLatch(1);
        try {
            request.accept(latch::countDown);
        } catch (RuntimeException ex) {
            latch.countDown();
            throw ex;
        }
        if (!latch.await(DERIVE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            Logger.printDebug(() -> "Timed out waiting for a translation, romanization or sections");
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
