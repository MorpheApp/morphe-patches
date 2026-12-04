/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5782
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.smartdownloads;

import android.content.Context;
import android.os.StatFs;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Storage optimization and multi-signal usage-based cleanup engine.
 */
public final class SmartCleanupEngine {

    private static final long BYTES_PER_MB = 1024L * 1024L;
    public static final long MIN_DEVICE_FREE_BYTES = 500L * BYTES_PER_MB;
    public static final int MIN_STORAGE_MB = 250;

    public static final String OPT_CONSERVATIVE = "conservative";
    public static final String OPT_BALANCED = "balanced";
    public static final String OPT_MAXIMUM = "maximum";

    public static final String CLEANUP_AUTO = "auto";
    public static final String CLEANUP_MANUAL = "manual";
    public static final String CLEANUP_NEVER = "never";

    private static final double CONSERVATIVE_BUDGET_RATIO = 0.80;
    private static final long MIN_CONSERVATIVE_DAYS = 3L;
    private static final long CONSERVATIVE_DAY_NUM = 3L;
    private static final long CONSERVATIVE_DAY_DEN = 4L;

    private SmartCleanupEngine() {
    }

    public static long getAvailableDeviceBytes() {
        Context context = Utils.getContext();
        if (context == null) return Long.MAX_VALUE;
        try {
            StatFs stat = new StatFs(context.getFilesDir().getAbsolutePath());
            return stat.getAvailableBytes();
        } catch (Exception ex) {
            Logger.printDebug(() -> "SmartCleanupEngine: failed to read available storage", ex);
            return Long.MAX_VALUE;
        }
    }

    public static long effectiveStorageBudgetBytes(final long configuredBudgetBytes, String optMode) {
        if (OPT_CONSERVATIVE.equals(optMode)) {
            return (long) (configuredBudgetBytes * CONSERVATIVE_BUDGET_RATIO);
        }
        return configuredBudgetBytes;
    }

    public static List<SmartDownloadTrack> findInactivityCandidates(SmartDownloadStore store,
                                                                    final int inactivityDays,
                                                                    String optMode,
                                                                    final long nowMs) {
        if (inactivityDays <= 0) return List.of();
        final long effectiveDays = OPT_CONSERVATIVE.equals(optMode)
                ? Math.max(MIN_CONSERVATIVE_DAYS, (inactivityDays * CONSERVATIVE_DAY_NUM) / CONSERVATIVE_DAY_DEN)
                : inactivityDays;
        final long cutoffMs = nowMs - TimeUnit.DAYS.toMillis(effectiveDays);

        List<SmartDownloadTrack> candidates = new ArrayList<>();
        for (SmartDownloadTrack t : store.getAllTracksSorted()) {
            if (!t.isCached || t.isEvictionProtected() || t.isLiked) continue;
            if (t.lastPlayedMs > 0L && t.lastPlayedMs < cutoffMs) {
                candidates.add(t);
            }
        }
        candidates.sort(Comparator.comparingDouble(t -> SmartScoringEngine.computeRetentionScore(t, nowMs)));
        return candidates;
    }

    public static List<SmartDownloadTrack> findCapacityEvictionCandidates(SmartDownloadStore store,
                                                                          final int maxSongs,
                                                                          final long storageBudgetBytes,
                                                                          String optMode,
                                                                          final boolean reserveSlotForNewTrack,
                                                                          final long nowMs) {
        final long effectiveBudget = effectiveStorageBudgetBytes(storageBudgetBytes, optMode);
        long currentBytes = store.getTotalCachedStorageBytes();
        int currentCount = store.getCachedCount();

        final int targetMaxCount = reserveSlotForNewTrack ? Math.max(0, maxSongs - 1) : maxSongs;
        final long targetMaxBytes = reserveSlotForNewTrack
                ? Math.max(0L, effectiveBudget - SmartDownloadTrack.DEFAULT_ESTIMATED_BYTES)
                : effectiveBudget;

        if (currentCount <= targetMaxCount && currentBytes <= targetMaxBytes) {
            return List.of();
        }

        List<SmartDownloadTrack> eligible = new ArrayList<>();
        for (SmartDownloadTrack t : store.getAllTracksSorted()) {
            if (t.isCached && !t.isEvictionProtected()) {
                eligible.add(t);
            }
        }

        eligible.sort((a, b) -> {
            final double ra = SmartScoringEngine.computeRetentionScore(a, nowMs);
            final double rb = SmartScoringEngine.computeRetentionScore(b, nowMs);
            final int cmp = Double.compare(ra, rb);
            if (cmp != 0) return cmp;
            return Long.compare(a.lastPlayedMs, b.lastPlayedMs);
        });

        List<SmartDownloadTrack> toEvict = new ArrayList<>();
        for (SmartDownloadTrack t : eligible) {
            if (currentCount <= targetMaxCount && currentBytes <= targetMaxBytes) {
                break;
            }
            toEvict.add(t);
            currentCount--;
            currentBytes -= t.effectiveSizeBytes();
        }
        return toEvict;
    }

    public static List<SmartDownloadTrack> previewCleanupCandidates(SmartDownloadStore store,
                                                                    final int inactivityDays,
                                                                    final int maxSongs,
                                                                    final long storageBudgetBytes,
                                                                    String optMode,
                                                                    final long nowMs) {
        List<SmartDownloadTrack> combined = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        for (SmartDownloadTrack t : findInactivityCandidates(store, inactivityDays, optMode, nowMs)) {
            if (seen.add(t.videoId)) combined.add(t);
        }
        for (SmartDownloadTrack t : findCapacityEvictionCandidates(
                store, maxSongs, storageBudgetBytes, optMode, false, nowMs)) {
            if (seen.add(t.videoId)) combined.add(t);
        }
        return combined;
    }
}
