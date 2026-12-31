/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.sponsorblock;

import androidx.annotation.Nullable;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.sponsorblock.objects.SegmentCategory;
import app.morphe.extension.shared.sponsorblock.objects.SponsorSegment;
import app.morphe.extension.shared.sponsorblock.requests.SBRequester;

/** segments of a video that plays soon, asked for before it does */
public final class SegmentsAhead {
    private static final int MAX_VIDEOS = 4;
    private static final long RETRY_NANOS = 3_000_000_000L;
    private static final int MAX_ATTEMPTS = 2;

    static final class Lookup {
        // with other categories the answer is useless
        final String categories;
        final int attempt;
        final FutureTask<SponsorSegment[]> task;
        volatile long endedNanos;

        Lookup(String categories, int attempt, Callable<SponsorSegment[]> fetch) {
            this.categories = categories;
            this.attempt = attempt;
            task = new FutureTask<>(() -> {
                try {
                    return fetch.call();
                } finally {
                    endedNanos = System.nanoTime();
                }
            });
        }

        @Nullable
        SponsorSegment[] await() {
            try {
                return task.get();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return null;
            } catch (Exception ex) {
                Logger.printDebug(() -> "Segments ahead of time failed", ex);
                return null;
            }
        }
    }

    private static final Map<String, Lookup> lookups = new LinkedHashMap<>();

    private SegmentsAhead() {
    }

    @Nullable
    public static SponsorSegment[] of(String videoId) {
        if (!SponsorBlockApi.config().settings().sbEnabled().get()) return null;
        if (Objects.equals(videoId, SegmentPlaybackController.getCurrentVideoId())) {
            return SegmentPlaybackController.getSegments();
        }
        String categories = SegmentCategory.sponsorBlockAPIFetchCategories;
        // none on or settings not read yet
        if (categories.equals("[]")) return null;
        return of(videoId, categories, () -> Utils.isNetworkConnected()
                ? SBRequester.fetchSegments(videoId, null, true)
                : SponsorBlockOfflineStorage.hasSavedSegments(videoId)
                ? SponsorBlockOfflineStorage.loadSegments(videoId) : null, Utils::runOnBackgroundThread);
    }

    interface Runner {
        void run(Runnable task);
    }

    @Nullable
    static SponsorSegment[] of(String videoId, String categories, Callable<SponsorSegment[]> fetch, Runner runner) {
        Lookup lookup;
        synchronized (lookups) {
            int attempt = 1;
            lookup = lookups.get(videoId);
            if (lookup != null && lookup.categories.equals(categories)) {
                if (!lookup.task.isDone()) return null;
                SponsorSegment[] known = lookup.await();
                if (known != null || lookup.attempt >= MAX_ATTEMPTS
                        || System.nanoTime() - lookup.endedNanos < RETRY_NANOS) return known;
                attempt = lookup.attempt + 1;
            }
            lookup = new Lookup(categories, attempt, fetch);
            lookups.remove(videoId);
            lookups.put(videoId, lookup);
            for (Iterator<String> it = lookups.keySet().iterator(); lookups.size() > MAX_VIDEOS; ) {
                it.next();
                it.remove();
            }
        }
        runner.run(lookup.task);
        return null;
    }

    public static boolean pending(String videoId) {
        if (!SponsorBlockApi.config().settings().sbEnabled().get()) return false;
        if (Objects.equals(videoId, SegmentPlaybackController.getCurrentVideoId())) {
            return SegmentPlaybackController.getSegments() == null;
        }
        String categories = SegmentCategory.sponsorBlockAPIFetchCategories;
        return !categories.equals("[]") && pending(videoId, categories);
    }

    static boolean pending(String videoId, String categories) {
        Lookup lookup;
        synchronized (lookups) {
            lookup = lookups.get(videoId);
        }
        if (lookup == null || !lookup.categories.equals(categories) || !lookup.task.isDone()) return true;
        return lookup.attempt < MAX_ATTEMPTS && lookup.await() == null;
    }

    @Nullable
    static SponsorSegment[] take(String videoId, String categories) {
        Lookup lookup;
        synchronized (lookups) {
            lookup = lookups.remove(videoId);
        }
        return lookup == null || !lookup.categories.equals(categories) ? null : lookup.await();
    }
}
