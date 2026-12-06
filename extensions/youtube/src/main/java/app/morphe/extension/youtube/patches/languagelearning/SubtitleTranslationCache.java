/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.languagelearning;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.voiceovertranslation.TranscriptSegment;
import app.morphe.extension.youtube.patches.voiceovertranslation.TranscriptTranslator;

/**
 * Translations of subtitle lines, keyed by the line text itself.
 *
 * <p>Cues are built on the rendering path, from several threads, so the lookup here is a plain map
 * read and every translation is prepared before the cue that needs it exists. Filling the cache is
 * {@link SubtitlePrefetcher}'s job; what is left here is the lookup, the per video lifetime, and a
 * fallback for lines the prefetch did not cover.
 *
 * <p>Keys are normalized rather than taken verbatim. The prefetched text comes from the caption
 * track and the looked up text comes from the cue built out of it, and the two differ in
 * whitespace often enough that exact keys miss.
 */
final class SubtitleTranslationCache {

    /**
     * Lines per translation request. Cues are short, so this keeps requests few without
     * making any single one slow enough to be noticed.
     */
    private static final int BATCH_SIZE = 25;

    /**
     * Collect lines briefly before translating, so a burst of new cues becomes one request.
     */
    private static final long BATCH_DELAY_MS = 50;

    /**
     * Requests allowed at once, for the fallback path only.
     */
    private static final int MAX_CONCURRENT_REQUESTS = 3;

    /**
     * How far outside a translated line's own window a cue may sit and still be matched to it.
     * Two tracks of the same video drift by a little, and a cue is built slightly before it shows.
     */
    private static final long TIME_TOLERANCE_MS = 1_500;

    private static final Map<String, String> translations = new ConcurrentHashMap<>();
    private static final Map<String, Boolean> requested = new ConcurrentHashMap<>();

    /**
     * Translated lines ordered by start time, searched when the text is not recognised.
     * Replaced wholesale rather than mutated, so readers never see a half updated list.
     */
    private static volatile List<TranscriptSegment> timedTranslations = List.of();

    /**
     * The video's own lines ordered by start time, for when the rendered track is the translation.
     */
    private static volatile List<TranscriptSegment> timedOriginals = List.of();
    private static final LinkedBlockingQueue<String> pending = new LinkedBlockingQueue<>();
    private static final AtomicInteger requestsInFlight = new AtomicInteger();

    private static final ExecutorService executor = Executors.newFixedThreadPool(
            MAX_CONCURRENT_REQUESTS + 1, runnable -> {
        Thread thread = new Thread(runnable, "morphe-subtitle-translation");
        thread.setDaemon(true);
        return thread;
    });

    @Nullable
    private static volatile String cachedVideoId;

    /**
     * Whether the prefetch for the current video has stopped producing translations.
     *
     * <p>Nothing is translated on demand before this, because the prefetch is about to supply the
     * same lines in whole track batches and a cue seen once needs no request of its own.
     */
    private static volatile boolean prefetchFinished;

    /**
     * Whether this video should be translated at all.
     *
     * <p>The prefetch decides this, because only it knows what language the video is spoken in.
     * Translating line by line asks for a translation of whatever text is on screen and never
     * consults that language, so without this the study language list would be ignored the moment
     * the prefetch declined to run.
     */
    private static volatile boolean translationsWanted = true;

    private SubtitleTranslationCache() {
    }

    /**
     * Starts loading this video's translations without needing one yet.
     *
     * <p>Turning dual subtitles on part way through a video would otherwise show nothing until the
     * whole track had been fetched, which reads as the switch not working.
     */
    static void warm(String targetLanguage) {
        discardIfVideoChanged(targetLanguage);
    }

    /**
     * @return The translation of {@code line}, or null if it is not translated yet.
     */
    @Nullable
    static String get(String line, String targetLanguage) {
        discardIfVideoChanged(targetLanguage);

        String key = normalize(line);
        String translation = translations.get(key);
        if (translation != null) {
            return translation;
        }

        // Only worth asking for once the prefetch has had its turn. A cue that has already been
        // and gone cannot show a translation that arrives now, but a line seen again after a seek
        // can, so the request is still made.
        if (prefetchFinished && translationsWanted
                && requested.putIfAbsent(key, Boolean.TRUE) == null) {
            pending.offer(key);
            scheduleFlush(targetLanguage);
        }

        return null;
    }

    /**
     * @return The translation covering {@code timeMs}, or null if no line is in range.
     */
    @Nullable
    static String getTranslationAt(long timeMs) {
        return lineAt(timedTranslations, timeMs);
    }

    /**
     * @return The video's own line covering {@code timeMs}, or null if no line is in range.
     */
    @Nullable
    static String getOriginalAt(long timeMs) {
        return lineAt(timedOriginals, timeMs);
    }

    @Nullable
    private static String lineAt(List<TranscriptSegment> lines, long timeMs) {
        if (lines.isEmpty()) {
            return null;
        }

        // The last line starting at or before this time is the only candidate, the list being
        // ordered by start time.
        int low = 0;
        int high = lines.size() - 1;
        int candidate = -1;
        while (low <= high) {
            final int middle = (low + high) >>> 1;
            if (lines.get(middle).startMs <= timeMs + TIME_TOLERANCE_MS) {
                candidate = middle;
                low = middle + 1;
            } else {
                high = middle - 1;
            }
        }

        if (candidate < 0) {
            return null;
        }

        TranscriptSegment line = lines.get(candidate);
        return timeMs > line.endMs + TIME_TOLERANCE_MS ? null : line.text;
    }

    /**
     * @return Whether two lines say the same thing, ignoring how they happen to be wrapped.
     */
    static boolean sameText(@Nullable String first, @Nullable String second) {
        return first != null && second != null && normalize(first).equals(normalize(second));
    }

    /**
     * Collapses whitespace runs so a key does not depend on how the caption happened to be wrapped.
     */
    private static String normalize(String line) {
        StringBuilder normalized = new StringBuilder(line.length());
        boolean pendingSpace = false;

        for (int i = 0, length = line.length(); i < length; i++) {
            final char c = line.charAt(i);
            // A non breaking space is not whitespace to Character, but is one in a caption.
            if (Character.isWhitespace(c) || c == 0x00A0) {
                pendingSpace = normalized.length() != 0;
                continue;
            }
            if (pendingSpace) {
                normalized.append(' ');
                pendingSpace = false;
            }
            normalized.append(c);
        }

        return normalized.toString();
    }

    private static void discardIfVideoChanged(String targetLanguage) {
        String videoId = VideoInformation.getVideoId();
        if (Objects.equals(videoId, cachedVideoId)) {
            return;
        }

        Logger.printDebug(() -> "Discarding subtitle translations, the video changed");
        cachedVideoId = videoId;
        prefetchFinished = false;
        translationsWanted = true;
        translations.clear();
        requested.clear();
        pending.clear();
        timedTranslations = List.of();
        timedOriginals = List.of();

        if (videoId != null) {
            prefetch(videoId, targetLanguage);
        }
    }

    /**
     * Loads the whole video's translations up front, so lines are already translated by the time
     * their cue is built.
     */
    private static void prefetch(String videoId, String targetLanguage) {
        executor.execute(() -> {
            boolean wanted = true;
            try {
                wanted = SubtitlePrefetcher.fetch(videoId, targetLanguage,
                        pairs -> store(videoId, pairs),
                        () -> !Objects.equals(videoId, cachedVideoId));
            } finally {
                if (Objects.equals(videoId, cachedVideoId)) {
                    translationsWanted = wanted;
                    prefetchFinished = true;
                }
            }
        });
    }

    private static void store(String videoId, SubtitleTranslations batch) {
        // A video change while this was in flight makes the result belong to the wrong video.
        if (!Objects.equals(videoId, cachedVideoId)) {
            Logger.printDebug(() -> "Discarding a prefetch for a video no longer playing");
            return;
        }

        for (Map.Entry<String, String> pair : batch.byText.entrySet()) {
            String key = normalize(pair.getKey());
            translations.put(key, pair.getValue());
            requested.put(key, Boolean.TRUE);
        }

        // Batches arrive in playback order, so appending keeps the lists sorted by start time.
        timedTranslations = append(timedTranslations, batch.byTime);
        timedOriginals = append(timedOriginals, batch.sourceByTime);

        Logger.printDebug(() -> "Holding " + translations.size() + " subtitle translations keyed "
                + "by text and " + timedTranslations.size() + " by time");
    }

    private static List<TranscriptSegment> append(List<TranscriptSegment> existing,
                                                  List<TranscriptSegment> added) {
        if (added.isEmpty()) {
            return existing;
        }

        List<TranscriptSegment> merged = new ArrayList<>(existing.size() + added.size());
        merged.addAll(existing);
        merged.addAll(added);
        return merged;
    }

    private static void scheduleFlush(String targetLanguage) {
        if (requestsInFlight.incrementAndGet() > MAX_CONCURRENT_REQUESTS) {
            requestsInFlight.decrementAndGet();
            return;
        }

        executor.execute(() -> {
            try {
                Thread.sleep(BATCH_DELAY_MS);
                translatePending(targetLanguage);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } finally {
                requestsInFlight.decrementAndGet();
            }
        });
    }

    private static void translatePending(String targetLanguage) {
        List<String> batch = new ArrayList<>(BATCH_SIZE);
        pending.drainTo(batch, BATCH_SIZE);
        if (batch.isEmpty()) {
            return;
        }

        try {
            String videoId = cachedVideoId;
            Logger.printDebug(() -> "Translating " + batch.size() + " subtitle lines the prefetch "
                    + "did not cover into " + targetLanguage);
            // The lines are whatever is on screen, so the track being shown is the language
            // they are in, which a translator that runs on the phone has to be told.
            List<String> results = TranscriptTranslator.translateLines(
                    videoId, batch, targetLanguage,
                    CaptionLanguagePatch.showingCaptionLanguage());

            if (results == null || results.size() != batch.size()) {
                Logger.printDebug(() -> "Discarding " + batch.size()
                        + " lines the translator miscounted");
                // Allow a later retry rather than caching nothing forever.
                for (String line : batch) requested.remove(line);
                return;
            }

            for (int i = 0, size = batch.size(); i < size; i++) {
                String translation = results.get(i);
                if (translation != null) {
                    translations.put(batch.get(i), translation);
                }
            }
        } catch (Exception ex) {
            Logger.printInfo(() -> "Subtitle translation failed", ex);
            for (String line : batch) requested.remove(line);
        }

        // More may have arrived while this batch was in flight.
        if (!pending.isEmpty()) {
            scheduleFlush(targetLanguage);
        }
    }
}
