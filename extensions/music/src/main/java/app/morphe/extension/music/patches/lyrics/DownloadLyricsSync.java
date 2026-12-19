/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import app.morphe.extension.music.patches.album.AlbumRequests;
import app.morphe.extension.music.patches.lyrics.derive.LyricsLanguageDetector;
import app.morphe.extension.music.patches.lyrics.derive.LyricsTranslator;
import app.morphe.extension.music.patches.lyrics.derive.ProcessingProviders;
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
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.queue.PlaylistQueueRenderer;

/**
 * Keeps {@link DownloadedLyricsStore} synchronized with in-app and native offline downloads:
 * promotes existing cached lyrics (including embedded sidecars, derived translations, and AI
 * section tags) first, otherwise fetches base lyrics (and optionally translates) in the
 * background, and removes saved offline files when a download is deleted.
 */
@SuppressWarnings("unused")
public final class DownloadLyricsSync {

    private static final long SONG_METADATA_TIMEOUT_MS = 5_000L;
    private static final long PLAYLIST_TRACK_DELAY_MS = 300L;
    private static final String BYLINE_SEPARATOR = " • ";

    private static final String TRANSLATION_SOURCE_FOLLOW = "follow";
    private static final Set<String> ALLOWED_DOWNLOAD_TRANSLATORS = Set.of(
            ProcessingProviders.GOOGLE,
            ProcessingProviders.DEEPL,
            ProcessingProviders.GEMINI_NANO
    );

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
        enqueueVideo(videoId, false);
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
                if (batchGeneration.get() != batchGen || !isEnabled() || !Utils.isNetworkConnected()) {
                    return;
                }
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
                    DownloadedLyricsStore.delete(videoId);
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
     * Cancels all pending offline lyrics sync tasks (e.g. when clearing downloaded lyrics)
     * without poisoning {@link #cancelledVideoIds} for future downloads.
     */
    public static void cancelPending() {
        batchGeneration.incrementAndGet();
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

    private static boolean isEnabled() {
        return Settings.LYRICS_ENABLED.get() && Settings.LYRICS_AUTO_FETCH_DOWNLOADS.get();
    }

    private static boolean isAutoTranslateEnabled() {
        return Settings.LYRICS_AUTO_TRANSLATE_DOWNLOADS.get();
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

    private static void enqueueVideo(String videoId, boolean throttle) {
        final int batchGen = batchGeneration.get();
        if (!claimPending(videoId, batchGen)) {
            return;
        }
        queuedTotal.incrementAndGet();
        // Notification updates run on the background executor to avoid binder IPC on UI hooks.
        submitVideoTask(videoId, throttle, batchGen);
    }

    /**
     * Claims {@code videoId} for {@code batchGen}, allowing a newer generation (after
     * {@link #cancelPending()}) to supersede a stale cancelled entry.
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
     * Promotes cached lyrics (and embedded/derived sidecars + AI sections) if present;
     * otherwise fetches base lyrics. When auto-translate is enabled and the target language
     * is still missing, promotes cached translation or fetches from the configured source.
     *
     * @return {@code true} if a network fetch was attempted.
     */
    private static boolean fetchAndSave(String videoId, int batchGen) {
        TrackInfo track = resolveTrackInfo(videoId);
        if (track == null || isStale(videoId, batchGen)) {
            return false;
        }

        Lyrics saved = DownloadedLyricsStore.load(videoId);
        boolean didNetwork = false;
        if (saved == null) {
            List<LyricsProvider> allProviders =
                    LyricsProviders.providersInOrder(Settings.LYRICS_SOURCE.get());
            boolean wantWordSync = Settings.LYRICS_WORD_SYNC.get();
            saved = tryPromoteFromCache(videoId, track, allProviders, wantWordSync, batchGen);
            if (saved == null && !isStale(videoId, batchGen)) {
                if (!Utils.isNetworkConnected()) {
                    Logger.printDebug(() -> "DownloadLyricsSync: skipped " + videoId
                            + " (offline and not cached)");
                    return false;
                }
                saved = fetchBaseLyrics(videoId, track, allProviders, wantWordSync, batchGen);
                didNetwork = true;
            }
        }

        if (saved == null || isStale(videoId, batchGen)) {
            return didNetwork;
        }

        if (isAutoTranslateEnabled() && ensureTranslationSaved(videoId, track, saved, batchGen)) {
            didNetwork = true;
        }
        return didNetwork;
    }

    @Nullable
    private static Lyrics tryPromoteFromCache(String videoId, TrackInfo track,
                                              List<LyricsProvider> allProviders,
                                              boolean wantWordSync, int batchGen) {
        LyricsPreference preference = LyricsCache.getPreference(videoId, track);
        if (preference != null && preference.preferred() != null
                && preference.preferred() != Lyrics.NOT_FOUND
                && !preference.preferred().isEmpty()) {
            Lyrics preferred = preference.preferred();
            if (!saveIfCurrent(videoId, batchGen,
                    () -> DownloadedLyricsStore.save(videoId, preferred))) {
                return null;
            }
            promoteDerivedExtras(videoId, track, preferred, batchGen);
            Logger.printDebug(() -> "DownloadLyricsSync: promoted preference for " + videoId
                    + " (" + preferred.providerName() + ")");
            return preferred;
        }

        List<String> providerNames = new ArrayList<>(allProviders.size());
        for (LyricsProvider provider : allProviders) {
            providerNames.add(provider.name());
        }
        LyricsCache.CachedEntry cached =
                LyricsCache.findBestCached(track, videoId, providerNames, wantWordSync);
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
        Logger.printDebug(() -> "DownloadLyricsSync: promoted cached lyrics for "
                + videoId + " (" + cached.providerName() + ")");
        return lyrics;
    }

    @Nullable
    private static Lyrics fetchBaseLyrics(String videoId, TrackInfo track,
                                          List<LyricsProvider> allProviders,
                                          boolean wantWordSync, int batchGen) {
        // Only searchable providers are safe here: videoId-keyed providers read the currently
        // playing track's global state and must not be invoked for background downloads.
        List<LyricsProvider> providers = LyricsProviders.searchableProviders(allProviders);
        if (providers.isEmpty()) {
            return null;
        }

        Lyrics fallback = null;
        Lyrics blindFallback = null;
        for (LyricsProvider provider : providers) {
            if (isStale(videoId, batchGen) || Thread.currentThread().isInterrupted()) {
                return null;
            }
            try {
                LyricsProvider.FetchResult result = provider.fetchBySearch(track);
                if (result == null || result.lyrics() == null
                        || result.lyrics() == Lyrics.NOT_FOUND) {
                    continue;
                }
                Lyrics lyrics = result.lyrics();
                if (!LyricsMatch.isValidLyrics(lyrics, track)) {
                    continue;
                }
                if (result.isBlind()) {
                    if (blindFallback == null) {
                        blindFallback = lyrics;
                    }
                    continue;
                }
                if (!result.isHighMatch(track)) {
                    Logger.printDebug(() -> "DownloadLyricsSync: rejected low-match lyrics for "
                            + videoId + " from " + provider.name()
                            + " (title=" + result.sourceTitle()
                            + ", artist=" + result.sourceArtist()
                            + ", dur=" + result.sourceDurationSec() + ")");
                    continue;
                }
                if (!wantWordSync || LyricsRequests.syncRank(lyrics) == 2) {
                    if (!saveIfCurrent(videoId, batchGen,
                            () -> DownloadedLyricsStore.save(videoId, lyrics))) {
                        return null;
                    }
                    Logger.printDebug(() -> "DownloadLyricsSync: fetched " + videoId
                            + " via " + provider.name());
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
        Lyrics chosen = fallback != null ? fallback : blindFallback;
        if (chosen != null && saveIfCurrent(videoId, batchGen,
                () -> DownloadedLyricsStore.save(videoId, chosen))) {
            return chosen;
        }
        return null;
    }

    /** Promotes any already-cached derived translation and AI section labels without API calls. */
    private static void promoteDerivedExtras(String videoId, TrackInfo track,
                                             Lyrics lyrics, int batchGen) {
        List<String> sourceLines = textLines(lyrics);
        String source = lyrics.providerName();

        String language = LyricsAvailability.translationLanguage();
        if (!hasLanguageTranslation(lyrics, language, sourceLines.size())) {
            List<String> cachedTranslation =
                    LyricsCache.findCachedTranslation(track, source, language, sourceLines);
            if (cachedTranslation != null) {
                saveIfCurrent(videoId, batchGen, () ->
                        DownloadedLyricsStore.saveTranslation(videoId, language, cachedTranslation));
            }
        }

        List<String> cachedSections = LyricsCache.getSectionAI(track, source, sourceLines);
        if (cachedSections != null) {
            saveIfCurrent(videoId, batchGen, () ->
                    DownloadedLyricsStore.saveSections(videoId, cachedSections));
        }
    }

    /**
     * Ensures the target translation is stored for {@code videoId}. Checks embedded and cached
     * translations first, then fetches from the configured download translation source.
     *
     * @return {@code true} if a provider fetch was attempted.
     */
    private static boolean ensureTranslationSaved(String videoId, TrackInfo track,
                                                  Lyrics lyrics, int batchGen) {
        String language = LyricsAvailability.translationLanguage();
        List<String> sourceLines = textLines(lyrics);
        if (sourceLines.isEmpty()
                || hasLanguageTranslation(lyrics, language, sourceLines.size())
                || !LyricsLanguageDetector.needsTranslation(lyrics.lines(), language)) {
            return false;
        }

        String source = lyrics.providerName();
        List<String> cached =
                LyricsCache.findCachedTranslation(track, source, language, sourceLines);
        if (cached != null) {
            saveIfCurrent(videoId, batchGen, () ->
                    DownloadedLyricsStore.saveTranslation(videoId, language, cached));
            return false;
        }

        List<String> providers = resolveDownloadTranslationProviders();
        if (providers.isEmpty()) {
            return false;
        }

        boolean attempted = false;
        for (String provider : providers) {
            if (isStale(videoId, batchGen) || Thread.currentThread().isInterrupted()) {
                return attempted;
            }
            boolean needsNetwork = !ProcessingProviders.isOnDevice(provider);
            if (needsNetwork && !Utils.isNetworkConnected()) {
                continue;
            }
            attempted = true;
            try {
                List<String> translated = LyricsTranslator.translateWithProviderForDownload(
                        provider, track, source, language, sourceLines);
                if (translated != null && translated.size() == sourceLines.size()) {
                    if (saveIfCurrent(videoId, batchGen, () ->
                            DownloadedLyricsStore.saveTranslation(videoId, language, translated))) {
                        Logger.printDebug(() -> "Saved offline translation for " + videoId
                                + " (" + language + ") via " + provider);
                    }
                    return true;
                }
            } catch (Exception ex) {
                Logger.printDebug(() -> "Offline translation failed via "
                        + provider + " for " + videoId, ex);
            }
        }
        return attempted;
    }

    private static List<String> resolveDownloadTranslationProviders() {
        String mode = Settings.LYRICS_DOWNLOAD_TRANSLATION_SOURCE.get();
        if (mode == null || mode.isEmpty() || TRANSLATION_SOURCE_FOLLOW.equals(mode)) {
            List<String> enabled = ProcessingProviders.enabledProviders(
                    Settings.LYRICS_TRANSLATION_PROVIDERS.get(),
                    ProcessingProviders.TRANSLATION_ORDER);
            List<String> allowed = new ArrayList<>();
            for (String provider : enabled) {
                if (ALLOWED_DOWNLOAD_TRANSLATORS.contains(provider)) {
                    allowed.add(provider);
                }
            }
            return allowed;
        }
        return ALLOWED_DOWNLOAD_TRANSLATORS.contains(mode) ? List.of(mode) : List.of();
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
            String title = textOf(song.getTitle(), null);
            String artist = textOf(song.getShortBylineText(), BYLINE_SEPARATOR);
            if (title.isEmpty() || artist.isEmpty()) {
                return null;
            }
            int durationSeconds = parseDurationSeconds(textOf(song.getLengthText(), null));
            return buildTrackInfo(title, artist, durationSeconds);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not resolve track metadata for " + videoId, ex);
            return null;
        }
    }

    /**
     * Builds a normalized {@link TrackInfo} matching {@link LyricsManager}'s key format.
     * {@link MetadataCleaner#parseCleanTitleAndArtist} returns {@code [artist, title]}.
     */
    static TrackInfo buildTrackInfo(String rawTitle, String rawArtist, int durationSeconds) {
        String[] parsed = MetadataCleaner.parseCleanTitleAndArtist(rawTitle, rawArtist);
        String cleanArtist = (parsed != null && parsed.length > 0 && !parsed[0].isEmpty())
                ? parsed[0] : rawArtist;
        String cleanTitle = (parsed != null && parsed.length > 1 && !parsed[1].isEmpty())
                ? parsed[1] : rawTitle;
        return new TrackInfo(cleanTitle, cleanArtist, "", durationSeconds);
    }

    /** Parses {@code MM:SS} or {@code HH:MM:SS} length text into seconds, or 0 if invalid. */
    static int parseDurationSeconds(@Nullable String lengthText) {
        if (lengthText == null || lengthText.isEmpty()) {
            return 0;
        }
        String[] parts = lengthText.trim().split(":");
        if (parts.length < 2 || parts.length > 3) {
            return 0;
        }
        int total = 0;
        try {
            for (String part : parts) {
                int value = Integer.parseInt(part.trim());
                if (value < 0) {
                    return 0;
                }
                total = total * 60 + value;
            }
            return total;
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    private static String textOf(PlaylistQueueRenderer.Text text, @Nullable String stopAt) {
        if (text.getRunsCount() == 0) {
            return text.getSimpleText();
        }
        StringBuilder builder = new StringBuilder();
        for (PlaylistQueueRenderer.TextRun run : text.getRunsList()) {
            if (run.getText().equals(stopAt)) {
                break;
            }
            builder.append(run.getText());
        }
        return builder.toString();
    }
}
