/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5782
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.smartdownloads;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Finds the downloaded songs that are removed to stay within the limits, or because they are no longer played.
 */
public final class SmartCleanupEngine {

    public enum StorageMode {
        /**
         * Uses less of the storage limit and removes inactive songs sooner.
         */
        SAVE_STORAGE,
        BALANCED,
        /**
         * Keeps inactive songs twice as long.
         */
        KEEP_MORE_SONGS
    }

    public enum CleanupMode {
        /**
         * Removes inactive songs and songs over the limits automatically.
         */
        AUTOMATIC,
        /**
         * Removes songs over the limits automatically, and inactive songs only when asked to.
         */
        MANUAL,
        /**
         * Never removes songs automatically. No more songs are downloaded once a limit is reached.
         */
        NEVER
    }

    private static final double SAVE_STORAGE_BUDGET_RATIO = 0.8;
    private static final double SAVE_STORAGE_INACTIVITY_RATIO = 0.75;
    private static final long SAVE_STORAGE_MIN_INACTIVITY_DAYS = 3;
    private static final long KEEP_MORE_SONGS_INACTIVITY_FACTOR = 2;

    private static final Comparator<SmartDownloadTrack> LEAST_VALUABLE_FIRST =
            Comparator.<SmartDownloadTrack>comparingDouble(SmartScoringEngine::computeRetentionScore)
                    .thenComparingLong(track -> track.lastPlayedMs);

    private SmartCleanupEngine() {
    }

    public static long effectiveStorageBudgetBytes(long budgetBytes, StorageMode mode) {
        return mode == StorageMode.SAVE_STORAGE
                ? (long) (budgetBytes * SAVE_STORAGE_BUDGET_RATIO)
                : budgetBytes;
    }

    private static long effectiveInactivityDays(int inactivityDays, StorageMode mode) {
        return switch (mode) {
            case SAVE_STORAGE -> Math.max(SAVE_STORAGE_MIN_INACTIVITY_DAYS,
                    (long) (inactivityDays * SAVE_STORAGE_INACTIVITY_RATIO));
            case BALANCED -> inactivityDays;
            case KEEP_MORE_SONGS -> inactivityDays * KEEP_MORE_SONGS_INACTIVITY_FACTOR;
        };
    }

    /**
     * @param tracks         All tracks, with their scores computed.
     * @param inactivityDays Days without a play after which a song is removed, or 0 to never remove inactive songs.
     * @return The downloaded songs that were not played for too long, least valuable first.
     */
    static List<SmartDownloadTrack> findInactiveTracks(List<SmartDownloadTrack> tracks, int inactivityDays,
                                                       StorageMode mode, long nowMs) {
        if (inactivityDays <= 0) return List.of();
        final long cutoffMs = nowMs - TimeUnit.DAYS.toMillis(effectiveInactivityDays(inactivityDays, mode));

        List<SmartDownloadTrack> candidates = new ArrayList<>();
        for (SmartDownloadTrack track : tracks) {
            if (track.isCached && !track.isEvictionProtected() && !track.isLiked
                    && track.lastPlayedMs > 0 && track.lastPlayedMs < cutoffMs) {
                candidates.add(track);
            }
        }
        candidates.sort(LEAST_VALUABLE_FIRST);
        return candidates;
    }

    /**
     * @param tracks                 All tracks, with their scores computed.
     * @param reserveSlotForNewTrack If room is needed for one more song.
     * @return The least valuable downloaded songs that are over the limits.
     */
    static List<SmartDownloadTrack> findTracksOverLimits(List<SmartDownloadTrack> tracks, int maxSongs,
                                                         long budgetBytes, StorageMode mode,
                                                         boolean reserveSlotForNewTrack) {
        long maxBytes = effectiveStorageBudgetBytes(budgetBytes, mode);
        int maxCount = maxSongs;
        if (reserveSlotForNewTrack) {
            maxBytes -= SmartDownloadTrack.DEFAULT_ESTIMATED_BYTES;
            maxCount--;
        }

        long bytes = 0;
        int count = 0;
        List<SmartDownloadTrack> eligible = new ArrayList<>();
        for (SmartDownloadTrack track : tracks) {
            if (!track.isCached) continue;
            bytes += track.effectiveSizeBytes();
            count++;
            if (!track.isEvictionProtected()) {
                eligible.add(track);
            }
        }
        eligible.sort(LEAST_VALUABLE_FIRST);

        List<SmartDownloadTrack> overLimits = new ArrayList<>();
        for (SmartDownloadTrack track : eligible) {
            if (count <= maxCount && bytes <= maxBytes) {
                break;
            }
            overLimits.add(track);
            count--;
            bytes -= track.effectiveSizeBytes();
        }
        return overLimits;
    }

    /**
     * @return The inactive songs and the songs over the limits, without duplicates.
     */
    static List<SmartDownloadTrack> findCleanupCandidates(List<SmartDownloadTrack> tracks, int inactivityDays,
                                                          int maxSongs, long budgetBytes,
                                                          StorageMode mode, long nowMs) {
        Map<String, SmartDownloadTrack> candidates = new LinkedHashMap<>();
        for (SmartDownloadTrack track : findInactiveTracks(tracks, inactivityDays, mode, nowMs)) {
            candidates.putIfAbsent(track.videoId, track);
        }
        for (SmartDownloadTrack track : findTracksOverLimits(tracks, maxSongs, budgetBytes, mode, false)) {
            candidates.putIfAbsent(track.videoId, track);
        }
        return new ArrayList<>(candidates.values());
    }
}
