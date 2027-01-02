/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5782
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.smartdownloads;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.BatteryManager;
import android.os.StatFs;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.OfflineVideoExporter;

/**
 * Downloads the queued songs one at a time, highest priority first, with a pause between downloads.
 * Runs on the background thread of {@link SmartDownloadsManager}.
 */
public final class SmartDownloadWorker {

    private static final long INITIAL_DISPATCH_DELAY_MS = 500;
    private static final long DELAY_BETWEEN_DOWNLOADS_MS = 7_000;
    private static final long RETRY_GUARD_DELAY_MS = 30_000;
    private static final int MIN_BATTERY_PERCENT = 15;
    private static final long MIN_DEVICE_FREE_BYTES = 500L * 1024 * 1024;
    private static final int MAX_ATTEMPTS = 3;
    /**
     * Delays of the checks if the app finished a download. If it's not finished after the last check,
     * the song stays downloading and the next maintenance finds it once the app finished it.
     */
    private static final long[] VERIFY_DELAYS_SECONDS = {5, 10, 15, 25, 35, 45};

    private static final Comparator<QueueItem> QUEUE_ORDER = Comparator
            .comparingInt((QueueItem item) -> item.priority).reversed()
            .thenComparing(Comparator.comparingDouble((QueueItem item) -> item.score).reversed())
            .thenComparingLong(item -> item.enqueuedAtMs);

    /**
     * If the queued songs can be downloaded now, or what they wait for.
     */
    enum QueueStatus {
        READY,
        TURNED_OFF,
        WAITING_FOR_WIFI,
        BATTERY_LOW,
        STORAGE_LOW
    }

    public static final class QueueItem {
        public final String videoId;
        public final long enqueuedAtMs;
        public int priority;
        public double score;
        private int attempts;

        QueueItem(String videoId, int priority, double score, long enqueuedAtMs) {
            this.videoId = videoId;
            this.priority = priority;
            this.score = score;
            this.enqueuedAtMs = enqueuedAtMs;
        }
    }

    private final List<QueueItem> queue = new ArrayList<>();
    private final SmartDownloadsManager manager;
    private final ScheduledExecutorService executor;
    /**
     * If the next download is scheduled. Only used on the thread of the executor.
     */
    private boolean scheduled;

    SmartDownloadWorker(SmartDownloadsManager manager, ScheduledExecutorService executor) {
        this.manager = manager;
        this.executor = executor;
    }

    void enqueue(String videoId, int priority, double score) {
        synchronized (queue) {
            QueueItem existing = findLocked(videoId);
            if (existing != null) {
                existing.priority = Math.max(existing.priority, priority);
                existing.score = Math.max(existing.score, score);
            } else {
                queue.add(new QueueItem(videoId, priority, score, System.currentTimeMillis()));
                Logger.printDebug(() -> "Queued " + videoId + " priority: " + priority);
            }
            queue.sort(QUEUE_ORDER);
        }
        SmartDownloadsToolbarButton.update();
        executor.execute(() -> scheduleNext(INITIAL_DISPATCH_DELAY_MS));
    }

    void reprioritize(SmartDownloadStore store, int playThreshold) {
        synchronized (queue) {
            for (QueueItem item : queue) {
                SmartDownloadTrack track = store.getTrack(item.videoId);
                if (track == null) continue;
                item.score = track.recommendationScore;
                if (item.priority < SmartDownloadTrack.PRIORITY_CRITICAL) {
                    item.priority = SmartScoringEngine.computePriority(track, playThreshold);
                }
            }
            queue.sort(QUEUE_ORDER);
        }
    }

    void removeFromQueue(String videoId) {
        synchronized (queue) {
            queue.removeIf(item -> item.videoId.equals(videoId));
        }
        SmartDownloadsToolbarButton.update();
    }

    void clearQueue() {
        synchronized (queue) {
            queue.clear();
        }
        SmartDownloadsToolbarButton.update();
    }

    int getPendingCount() {
        synchronized (queue) {
            return queue.size();
        }
    }

    List<QueueItem> getPendingSnapshot() {
        synchronized (queue) {
            return new ArrayList<>(queue);
        }
    }

    @Nullable
    private QueueItem findLocked(String videoId) {
        for (QueueItem item : queue) {
            if (item.videoId.equals(videoId)) return item;
        }
        return null;
    }

    /**
     * Continues with the queue after Smart downloads was turned off and on again.
     */
    void resume() {
        if (getPendingCount() > 0) {
            executor.execute(() -> scheduleNext(INITIAL_DISPATCH_DELAY_MS));
        }
    }

    private void scheduleNext(long delayMs) {
        if (scheduled || getPendingCount() == 0) return;
        scheduled = true;
        executor.schedule(this::processNext, delayMs, TimeUnit.MILLISECONDS);
    }

    private void processNext() {
        scheduled = false;
        QueueStatus status = getQueueStatus();
        if (status == QueueStatus.TURNED_OFF) return;
        if (status != QueueStatus.READY) {
            scheduleNext(RETRY_GUARD_DELAY_MS);
            return;
        }

        QueueItem item;
        synchronized (queue) {
            if (queue.isEmpty()) return;
            item = queue.remove(0);
        }

        try {
            if (OfflineVideoExporter.isExportable(item.videoId)) {
                manager.onTrackAlreadySaved(item.videoId);
            } else if (!manager.makeRoomForNewTrack()) {
                Logger.printDebug(() -> "No room to download: " + item.videoId);
            } else if (SmartDownloadsPatch.saveTrack(item.videoId)) {
                manager.onTrackDownloadStarted(item.videoId);
                scheduleVerify(item.videoId, 0);
            } else {
                retryLater(item, str("morphe_music_smart_downloads_error_not_ready"));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "processNext failure: " + item.videoId, ex);
            retryLater(item, ex.getClass().getSimpleName());
        }

        SmartDownloadsToolbarButton.update();
        scheduleNext(DELAY_BETWEEN_DOWNLOADS_MS);
    }

    private void scheduleVerify(String videoId, int step) {
        if (step >= VERIFY_DELAYS_SECONDS.length) {
            Logger.printDebug(() -> "Download not finished yet: " + videoId);
            return;
        }
        executor.schedule(() -> {
            try {
                if (OfflineVideoExporter.isExportable(videoId)) {
                    manager.onTrackDownloadVerified(videoId);
                } else {
                    scheduleVerify(videoId, step + 1);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "scheduleVerify failure: " + videoId, ex);
            }
        }, VERIFY_DELAYS_SECONDS[step], TimeUnit.SECONDS);
    }

    private void retryLater(QueueItem item, String reason) {
        if (++item.attempts >= MAX_ATTEMPTS) {
            manager.onTrackDownloadFailed(item.videoId, reason);
            return;
        }
        synchronized (queue) {
            queue.add(item);
            queue.sort(QUEUE_ORDER);
        }
    }

    static QueueStatus getQueueStatus() {
        if (!Settings.SMART_DOWNLOADS.get()) return QueueStatus.TURNED_OFF;
        if (Settings.SMART_DOWNLOADS_WIFI_ONLY.get() && !isOnUnmeteredWifi()) return QueueStatus.WAITING_FOR_WIFI;
        if (Settings.SMART_DOWNLOADS_BATTERY_GUARD.get() && isBatteryLow()) return QueueStatus.BATTERY_LOW;
        if (getAvailableDeviceBytes() < MIN_DEVICE_FREE_BYTES) return QueueStatus.STORAGE_LOW;
        return QueueStatus.READY;
    }

    @SuppressLint("MissingPermission")
    private static boolean isOnUnmeteredWifi() {
        Context context = Utils.getContext();
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        Network network = manager.getActiveNetwork();
        if (network == null) return false;
        NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
        return capabilities != null
                && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
    }

    private static boolean isBatteryLow() {
        BatteryManager battery = Utils.getContext().getSystemService(BatteryManager.class);
        // The capacity is not a positive number if the device does not report it.
        final int percent = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        return !battery.isCharging() && percent > 0 && percent < MIN_BATTERY_PERCENT;
    }

    static long getAvailableDeviceBytes() {
        return getStorage().getAvailableBytes();
    }

    static long getTotalDeviceBytes() {
        return getStorage().getTotalBytes();
    }

    private static StatFs getStorage() {
        return new StatFs(Utils.getContext().getFilesDir().getAbsolutePath());
    }
}
