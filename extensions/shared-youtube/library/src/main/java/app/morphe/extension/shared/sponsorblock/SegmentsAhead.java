/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.sponsorblock;

import androidx.annotation.Nullable;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.sponsorblock.objects.SegmentCategory;
import app.morphe.extension.shared.sponsorblock.objects.SponsorSegment;
import app.morphe.extension.shared.sponsorblock.requests.SBRequester;

/**
 * Fetches the segments of a video that is known to play next, before it plays.
 * Only used by YouTube Music. In other apps nothing is ever fetched ahead.
 */
public final class SegmentsAhead {
    private static final int MAX_VIDEOS = 4;
    private static final long RETRY_NANOS = 3_000_000_000L;
    private static final int MAX_ATTEMPTS = 2;

    private static final class Lookup {
        /** The result is not used if the enabled categories changed since. */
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

    private static final Map<String, Lookup> lookups = Utils.createSizeRestrictedMap(MAX_VIDEOS);

    private SegmentsAhead() {
    }

    /**
     * @return Segments of the video, or null if they are not known yet. The first call starts to fetch
     *         them, and a later call tries once more if that failed.
     */
    @Nullable
    public static SponsorSegment[] of(String videoId) {
        if (!isEnabled()) return null;
        if (Objects.equals(videoId, SegmentPlaybackController.getCurrentVideoId())) {
            return SegmentPlaybackController.getSegments();
        }
        String categories = SegmentCategory.sponsorBlockAPIFetchCategories;
        if (hasNoCategories(categories)) return null;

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
            lookup = new Lookup(categories, attempt, () -> fetch(videoId));
            lookups.put(videoId, lookup);
        }
        Utils.runOnBackgroundThread(lookup.task);
        return null;
    }

    @Nullable
    private static SponsorSegment[] fetch(String videoId) {
        if (Utils.isNetworkConnected()) {
            return SBRequester.fetchSegments(videoId, null, true);
        }
        return SponsorBlockOfflineStorage.hasSavedSegments(videoId)
                ? SponsorBlockOfflineStorage.loadSegments(videoId)
                : null;
    }

    /**
     * @return If {@link #of(String)} returns null now, but can still return the segments later.
     */
    public static boolean pending(String videoId) {
        if (!isEnabled()) return false;
        if (Objects.equals(videoId, SegmentPlaybackController.getCurrentVideoId())) {
            return SegmentPlaybackController.getSegments() == null;
        }
        String categories = SegmentCategory.sponsorBlockAPIFetchCategories;
        if (hasNoCategories(categories)) return false;

        Lookup lookup;
        synchronized (lookups) {
            lookup = lookups.get(videoId);
        }
        if (lookup == null || !lookup.categories.equals(categories) || !lookup.task.isDone()) return true;
        return lookup.attempt < MAX_ATTEMPTS && lookup.await() == null;
    }

    /**
     * Removes the segments once the video plays. Waits for them if they are still fetched.
     *
     * @return Null if they were not fetched ahead, or could not be fetched.
     */
    @Nullable
    static SponsorSegment[] take(String videoId, String categories) {
        Lookup lookup;
        synchronized (lookups) {
            lookup = lookups.remove(videoId);
        }
        return lookup == null || !lookup.categories.equals(categories) ? null : lookup.await();
    }

    private static boolean isEnabled() {
        return SponsorBlockApi.config().settings().sbEnabled().get();
    }

    /**
     * @return If no category is enabled, or the settings are not loaded yet.
     */
    private static boolean hasNoCategories(String categories) {
        return categories.equals("[]");
    }
}
