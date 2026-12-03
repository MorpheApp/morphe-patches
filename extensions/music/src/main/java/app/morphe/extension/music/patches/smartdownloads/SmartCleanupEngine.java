package app.morphe.extension.music.patches.smartdownloads;

import android.content.Context;
import android.os.StatFs;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import app.morphe.extension.shared.Utils;

public final class SmartCleanupEngine {

    public static final long MIN_DEVICE_FREE_BYTES = 500L * 1024L * 1024L;
    public static final int MIN_STORAGE_MB = 250;

    public static final String OPT_CONSERVATIVE = "conservative";
    public static final String OPT_BALANCED = "balanced";
    public static final String OPT_MAXIMUM = "maximum";

    public static final String CLEANUP_AUTO = "auto";
    public static final String CLEANUP_MANUAL = "manual";
    public static final String CLEANUP_NEVER = "never";

    private SmartCleanupEngine() {
    }

    public static long getAvailableDeviceBytes() {
        Context context = Utils.getContext();
        if (context == null) return Long.MAX_VALUE;
        try {
            StatFs stat = new StatFs(context.getFilesDir().getAbsolutePath());
            return stat.getAvailableBytes();
        } catch (Exception ex) {
            return Long.MAX_VALUE;
        }
    }

    public static long effectiveStorageBudgetBytes(long configuredBudgetBytes, @NonNull String optMode) {
        if (OPT_CONSERVATIVE.equals(optMode)) {
            return (long) (configuredBudgetBytes * 0.80);
        }
        return configuredBudgetBytes;
    }

    public static List<SmartDownloadTrack> findInactivityCandidates(@NonNull SmartDownloadStore store,
                                                                    int inactivityDays,
                                                                    @NonNull String optMode,
                                                                    long nowMs) {
        if (inactivityDays <= 0) return List.of();
        long effectiveDays = OPT_CONSERVATIVE.equals(optMode)
                ? Math.max(3, (inactivityDays * 3L) / 4L)
                : inactivityDays;
        long cutoffMs = nowMs - (effectiveDays * 86_400_000L);

        List<SmartDownloadTrack> candidates = new ArrayList<>();
        for (SmartDownloadTrack t : store.getAllTracksSorted()) {
            if (!t.isCached || t.isEvictionProtected() || t.isLiked) continue;
            if (t.lastPlayedMs > 0 && t.lastPlayedMs < cutoffMs) {
                candidates.add(t);
            }
        }
        candidates.sort(Comparator.comparingDouble(t -> SmartScoringEngine.computeRetentionScore(t, nowMs)));
        return candidates;
    }

    public static List<SmartDownloadTrack> findCapacityEvictionCandidates(@NonNull SmartDownloadStore store,
                                                                          int maxSongs,
                                                                          long storageBudgetBytes,
                                                                          @NonNull String optMode,
                                                                          boolean reserveSlotForNewTrack,
                                                                          long nowMs) {
        long effectiveBudget = effectiveStorageBudgetBytes(storageBudgetBytes, optMode);
        long currentBytes = store.getTotalCachedStorageBytes();
        int currentCount = store.getCachedCount();

        int targetMaxCount = reserveSlotForNewTrack ? Math.max(0, maxSongs - 1) : maxSongs;
        long targetMaxBytes = reserveSlotForNewTrack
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
            double ra = SmartScoringEngine.computeRetentionScore(a, nowMs);
            double rb = SmartScoringEngine.computeRetentionScore(b, nowMs);
            int cmp = Double.compare(ra, rb);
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

    public static List<SmartDownloadTrack> previewCleanupCandidates(@NonNull SmartDownloadStore store,
                                                                    int inactivityDays,
                                                                    int maxSongs,
                                                                    long storageBudgetBytes,
                                                                    @NonNull String optMode,
                                                                    long nowMs) {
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
