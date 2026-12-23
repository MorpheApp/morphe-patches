/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6700
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics;

import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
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
import app.morphe.extension.shared.patches.OfflineVideoExporter;
import app.morphe.extension.shared.utils.DaemonThreads;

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
    /** How often the downloads are checked for songs without saved lyrics. */
    private static final long BACKFILL_INTERVAL_MS = TimeUnit.MINUTES.toMillis(30);

    private static final ExecutorService executor = DaemonThreads.newLowPriorityExecutor("DownloadLyricsSync");

    private static final Object STORE_LOCK = new Object();
    private static final Set<String> pendingVideoIds = ConcurrentHashMap.newKeySet();
    private static final Set<String> cancelledVideoIds = ConcurrentHashMap.newKeySet();
    private static final Map<String, Integer> videoGenerations = new ConcurrentHashMap<>();
    private static final AtomicInteger resolvingPlaylists = new AtomicInteger();
    private static final AtomicInteger queuedTotal = new AtomicInteger();
    private static final AtomicInteger processedCount = new AtomicInteger();
    private static final AtomicInteger savedCount = new AtomicInteger();
    /** The earliest time of the next backfill. Zero starts it right away. */
    private static final AtomicLong nextBackfill = new AtomicLong();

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
        resolvingPlaylists.incrementAndGet();
        executor.submit(() -> {
            try {
                if (!isEnabled()) {
                    return;
                }
                // Do not require network here: cached lyrics and sidecars can still be promoted
                // while offline; network fetch is gated later per track.
                DownloadLyricsNotification.showResolving();
                List<String> videoIds = AlbumRequests.getPlaylistVideoIds(playlistId);
                Logger.printDebug(() -> "Queued " + videoIds.size()
                        + " tracks for offline lyrics from playlist " + playlistId);
                enqueuePlaylistBatch(videoIds);
            } catch (Exception ex) {
                Logger.printException(() -> "onPlaylistDownloaded failure for " + playlistId, ex);
            } finally {
                resolvingPlaylists.decrementAndGet();
                maybeFinishSession();
            }
        });
    }

    /**
     * Queues the downloads that no hook reported: songs downloaded before the setting was turned
     * on, and playlists the app keeps downloaded by itself. Called when the metadata of the player
     * changes, and does nothing if the last check was a short time ago.
     */
    public static void backfillDownloads() {
        if (!isEnabled()) {
            nextBackfill.set(0);
            return;
        }
        final long now = SystemClock.elapsedRealtime();
        final long next = nextBackfill.get();
        if (now < next || !nextBackfill.compareAndSet(next, now + BACKFILL_INTERVAL_MS)) {
            return;
        }
        executor.submit(() -> {
            try {
                if (!isEnabled() || !Utils.isNetworkConnected()) {
                    return;
                }
                List<String> videoIds = OfflineVideoExporter.getExportableVideoIds(Integer.MAX_VALUE);
                videoIds.removeIf(videoId -> DownloadedLyricsStore.contains(videoId)
                        || DownloadedLyricsStore.isRecentlyMissing(videoId));
                Logger.printDebug(() -> "Downloads without offline lyrics: " + videoIds.size());
                enqueuePlaylistBatch(videoIds);
            } catch (Exception ex) {
                Logger.printException(() -> "backfillDownloads failure", ex);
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
        // Only the worker's finally block removes from pendingVideoIds so notification
        // progress counters cannot reset while a task is still running.
        if (pendingVideoIds.contains(videoId)) {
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
     * @return If the download was removed, and its lyrics must not be saved.
     */
    private static boolean isStale(String videoId) {
        return !pendingVideoIds.contains(videoId) || cancelledVideoIds.contains(videoId);
    }

    private static boolean saveIfCurrent(String videoId, Runnable write) {
        synchronized (STORE_LOCK) {
            if (isStale(videoId)) {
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

    private static void enqueuePlaylistBatch(List<String> videoIds) {
        List<String> newIds = new ArrayList<>(videoIds.size());
        for (String videoId : videoIds) {
            if (videoId == null || videoId.isEmpty() || cancelledVideoIds.contains(videoId)) {
                continue;
            }
            if (pendingVideoIds.add(videoId)) {
                newIds.add(videoId);
            }
        }
        if (newIds.isEmpty()) {
            return;
        }
        int total = queuedTotal.addAndGet(newIds.size());
        DownloadLyricsNotification.showProgress(processedCount.get(), total);
        for (String videoId : newIds) {
            submitVideoTask(videoId, true);
        }
    }

    private static void enqueueVideo(String videoId) {
        if (!pendingVideoIds.add(videoId)) {
            return;
        }
        queuedTotal.incrementAndGet();
        // Notification updates run on the background executor to avoid binder IPC on UI hooks.
        submitVideoTask(videoId, false);
    }

    private static void submitVideoTask(String videoId, boolean throttle) {
        executor.submit(() -> {
            boolean savedNow = false;
            boolean skippedByCancel = false;
            try {
                if (isStale(videoId)) {
                    skippedByCancel = true;
                    return;
                }
                if (!isEnabled()) {
                    return;
                }
                DownloadLyricsNotification.showProgress(processedCount.get(), queuedTotal.get());
                boolean didNetworkFetch = fetchAndSave(videoId);
                if (isStale(videoId)) {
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
                pendingVideoIds.remove(videoId);
                if (skippedByCancel) {
                    queuedTotal.updateAndGet(v -> Math.max(0, v - 1));
                    if (!maybeFinishSession()) {
                        DownloadLyricsNotification.showProgress(
                                processedCount.get(), queuedTotal.get());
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
            if (!pendingVideoIds.isEmpty() || resolvingPlaylists.get() > 0) {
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
    private static boolean fetchAndSave(String videoId) throws InterruptedException {
        TrackInfo track = resolveTrackInfo(videoId);
        if (isStale(videoId)) {
            return false;
        }

        boolean didNetwork = false;
        if (DownloadedLyricsStore.load(videoId) == null) {
            List<LyricsProvider> allProviders =
                    LyricsProviders.providersInOrder(Settings.LYRICS_SOURCE.get());
            boolean wantWordSync = Settings.LYRICS_WORD_SYNC.get();
            if (!promoteFromCache(videoId, track, allProviders, wantWordSync)
                    && !isStale(videoId)) {
                if (LyricsMatch.isInstrumentalTitle(track)) {
                    saveIfCurrent(videoId, () -> DownloadedLyricsStore.markMissing(videoId));
                    return false;
                }
                if (!Utils.isNetworkConnected()) {
                    Logger.printDebug(() -> "Skipped " + videoId
                            + " (offline and not cached)");
                    return false;
                }
                fetchBaseLyrics(videoId, track, allProviders, wantWordSync);
                didNetwork = true;
            }
        }

        // The cache is keyed by the track, and the requests need its title.
        if (track != null && !isStale(videoId)) {
            didNetwork |= addDerivedState(videoId, track);
        }
        return didNetwork;
    }

    /**
     * @return If cached lyrics were saved.
     */
    private static boolean promoteFromCache(String videoId, @Nullable TrackInfo track,
                                            List<LyricsProvider> allProviders,
                                            boolean wantWordSync) {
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
            return saveIfCurrent(videoId,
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
        return saveIfCurrent(videoId, () -> {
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
                                        boolean wantWordSync) throws InterruptedException {
        LyricsProvider.RequestContext context =
                new LyricsProvider.RequestContext(videoId, track == null ? 0L : track.durationSeconds() * 1000L);
        List<TrackInfo> queryVariants = track == null
                ? List.of(new TrackInfo("", "", "", 0))
                : buildQueryVariants(track);

        List<LyricsProvider> firstStage = LyricsManager.ProviderStages.of(allProviders).first();
        Lyrics fallback = null;
        boolean answered = false;
        String instrumentalSource = null;
        for (LyricsProvider provider : allProviders) {
            if (isStale(videoId)) {
                return;
            }
            // Like in the panel, only lyrics of the first providers win over an instrumental.
            if (instrumentalSource != null && !firstStage.contains(provider)) {
                continue;
            }
            try {
                Lyrics lyrics = fetchWithVariants(provider, track, queryVariants, context);
                answered = true;
                if (lyrics == Lyrics.INSTRUMENTAL) {
                    Logger.printDebug(() -> "Instrumental " + videoId + " via " + provider.name());
                    instrumentalSource = provider.name();
                    continue;
                }
                if (lyrics == null) {
                    continue;
                }
                if (!wantWordSync || LyricsRequests.syncRank(lyrics) == 2) {
                    Logger.printDebug(() -> "Fetched " + videoId + " via " + provider.name());
                    saveIfCurrent(videoId, () -> DownloadedLyricsStore.save(videoId, lyrics));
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
        Lyrics fallbackToSave = fallback;
        if (fallbackToSave != null) {
            saveIfCurrent(videoId, () -> DownloadedLyricsStore.save(videoId, fallbackToSave));
            return;
        }
        // If every provider failed, then the next backfill tries again.
        if (answered) {
            saveIfCurrent(videoId, () -> DownloadedLyricsStore.markMissing(videoId));
        }
        if (instrumentalSource != null && track != null) {
            // The panel reads this cache, so it also shows the instrumental while offline.
            LyricsCache.put(track, instrumentalSource, Lyrics.INSTRUMENTAL, videoId);
        }
    }

    /**
     * @param track The track of the download, or null if it is unknown.
     * @return The first result that is safe to pin to the download, or
     *         {@link Lyrics#INSTRUMENTAL}, or null if the provider has nothing.
     */
    @Nullable
    private static Lyrics fetchWithVariants(LyricsProvider provider, @Nullable TrackInfo track,
                                            List<TrackInfo> queryVariants,
                                            LyricsProvider.RequestContext context) throws Exception {
        for (TrackInfo variant : queryVariants) {
            LyricsProvider.FetchResult result = LyricsManager.fetchWithRetry(
                    provider, new LyricsManager.VariantQuery(variant, 0, false), context);
            if (result == null || !isTrustedResult(result, track, context)) {
                continue;
            }
            if (LyricsMatch.isInstrumental(result.lyrics(), track)) {
                return Lyrics.INSTRUMENTAL;
            }
            if (track == null || LyricsMatch.isValidLyrics(result.lyrics(), track)) {
                return result.lyrics();
            }
        }
        return null;
    }

    private static boolean isTrustedResult(LyricsProvider.FetchResult result,
                                           @Nullable TrackInfo track,
                                           LyricsProvider.RequestContext context) {
        if (track == null) {
            // Without metadata only a result bound to the requested video can be trusted.
            return result.isVideoIdKeyed();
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
    private static boolean addDerivedState(String videoId, TrackInfo track)
            throws InterruptedException {
        // Loaded again, so the translations and romanization promoted from the cache are included.
        Lyrics lyrics = DownloadedLyricsStore.load(videoId);
        if (lyrics == null) {
            return false;
        }
        String source = lyrics.providerName() != null ? lyrics.providerName() : "";
        List<String> sourceLines = LyricsLine.texts(lyrics.lines());

        boolean didNetwork = addSections(videoId, track, lyrics, source, sourceLines);
        didNetwork |= addTranslation(videoId, track, lyrics, source, sourceLines);
        didNetwork |= addRomanization(videoId, track, lyrics, source, sourceLines);
        return didNetwork;
    }

    private static boolean addSections(String videoId, TrackInfo track, Lyrics lyrics, String source,
                                       List<String> sourceLines)
            throws InterruptedException {
        if (!SectionDetector.needsDetection(lyrics)
                || DownloadedLyricsStore.loadSections(videoId, sourceLines.size()) != null) {
            return false;
        }
        List<String> cached = LyricsCache.getSectionAI(track, source, sourceLines);
        if (cached != null) {
            saveIfCurrent(videoId, () -> DownloadedLyricsStore.saveSections(videoId, cached));
            return false;
        }
        if (!SectionDetector.isEnabled() || !canRequest(videoId)) {
            return false;
        }
        awaitCallback(done -> SectionDetector.detectInBackground(track, lyrics,
                () -> !isStale(videoId),
                sections -> {
                    try {
                        saveIfCurrent(videoId,
                                () -> DownloadedLyricsStore.saveSections(videoId, sections));
                    } finally {
                        done.run();
                    }
                }));
        return true;
    }

    private static boolean addTranslation(String videoId, TrackInfo track, Lyrics lyrics, String source,
                                          List<String> sourceLines)
            throws InterruptedException {
        String language = LyricsAvailability.translationLanguage();
        if (LyricsTranslator.embeddedTranslationKey(lyrics, language, sourceLines.size()) != null) {
            return false;
        }
        List<String> cached = LyricsCache.findCachedTranslation(track, source, language, sourceLines);
        if (cached != null) {
            saveIfCurrent(videoId,
                    () -> DownloadedLyricsStore.saveTranslation(videoId, language, cached));
            return false;
        }
        final boolean wanted = LyricsAvailability.translation()
                && (Settings.LYRICS_TRANSLATE.get() || Settings.LYRICS_TRANSLATE_ONLY.get());
        if (!wanted || !canRequest(videoId)) {
            return false;
        }
        awaitCallback(done -> LyricsTranslator.translateInBackground(track, lyrics, source,
                (lines, fromGoogle, fromAI, aiModel, skipped, failureReason) -> {
                    try {
                        if (lines != null) {
                            saveIfCurrent(videoId,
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
                                           List<String> sourceLines)
            throws InterruptedException {
        if (LyricsMerge.hasText(lyrics.romanization())) {
            return false;
        }
        List<LyricsLine> cached = LyricsCache.getRomanization(track, source, sourceLines);
        if (LyricsMerge.hasText(cached)) {
            saveIfCurrent(videoId,
                    () -> DownloadedLyricsStore.saveRomanization(videoId, cached, sourceLines));
            return false;
        }
        final boolean wanted = LyricsAvailability.romanization()
                && !LyricsRequests.isRomanizationOff()
                && (Settings.LYRICS_ROMANIZE.get() || Settings.LYRICS_ROMANIZE_ONLY.get());
        if (!wanted || isStale(videoId)) {
            return false;
        }
        // Also asked while offline, because the local dictionaries need no network.
        String language = LyricsRequests.romanizationLanguage();
        awaitCallback(done -> LyricsRomanizer.romanizeInBackground(track, lyrics, source,
                (lines, fromGoogle, fromAI, aiModel, perWord, localDictionary, fromEmbedded, skipped) -> {
                    try {
                        if (lines != null) {
                            saveIfCurrent(videoId,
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

    private static boolean canRequest(String videoId) {
        return !isStale(videoId) && Utils.isNetworkConnected();
    }

    /**
     * @param request Starts a request, and calls the given runnable when it is done.
     */
    private static void awaitCallback(Consumer<Runnable> request) throws InterruptedException {
        CountDownLatch latch = new CountDownLatch(1);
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
