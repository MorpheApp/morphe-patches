package app.morphe.extension.music.patches.smartdownloads;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.BatteryManager;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.OfflineVideoExporter;

public final class SmartDownloadWorker {

    private static final long DELAY_BETWEEN_DOWNLOADS_MS = 7_000L;
    private static final long RETRY_GUARD_DELAY_MS = 30_000L;
    private static final int MIN_BATTERY_PCT = 15;
    private static final int MAX_RETRIES = 3;
    private static final long[] VERIFY_DELAYS_SEC = {5L, 10L, 15L, 25L, 35L, 45L};

    public static final class QueueItem {
        public final String videoId;
        public int priority;
        public double score;
        public final long enqueuedAtMs;
        public int attempts;

        QueueItem(String videoId, int priority, double score, long enqueuedAtMs) {
            this.videoId = videoId;
            this.priority = priority;
            this.score = score;
            this.enqueuedAtMs = enqueuedAtMs;
        }
    }

    private final List<QueueItem> queue = new ArrayList<>();
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();
    private final ScheduledExecutorService verifier = Executors.newSingleThreadScheduledExecutor();
    private final AtomicBoolean scheduled = new AtomicBoolean(false);
    private final SmartDownloadsManager manager;

    public SmartDownloadWorker(@NonNull SmartDownloadsManager manager) {
        this.manager = manager;
    }

    public void enqueue(@NonNull String videoId, int priority, double score) {
        synchronized (queue) {
            for (QueueItem item : queue) {
                if (item.videoId.equals(videoId)) {
                    if (priority > item.priority) item.priority = priority;
                    if (score > item.score) item.score = score;
                    sortQueueLocked();
                    scheduleNext(500L);
                    return;
                }
            }
            queue.add(new QueueItem(videoId, priority, score, System.currentTimeMillis()));
            sortQueueLocked();
        }
        Logger.printDebug(() -> "SmartDownloadWorker: queued " + videoId + " prio=" + priority);
        scheduleNext(500L);
    }

    public void reprioritize(@NonNull SmartDownloadStore store, int playThreshold) {
        synchronized (queue) {
            for (QueueItem item : queue) {
                SmartDownloadTrack t = store.getTrack(item.videoId);
                if (t != null) {
                    item.score = t.recommendationScore;
                    if (item.priority < SmartDownloadTrack.PRIORITY_CRITICAL) {
                        item.priority = SmartScoringEngine.computePriority(t, false, playThreshold);
                    }
                }
            }
            sortQueueLocked();
        }
    }

    public void removeFromQueue(@NonNull String videoId) {
        synchronized (queue) {
            Iterator<QueueItem> it = queue.iterator();
            while (it.hasNext()) {
                if (it.next().videoId.equals(videoId)) {
                    it.remove();
                    break;
                }
            }
        }
    }

    public void clearQueue() {
        synchronized (queue) {
            queue.clear();
        }
    }

    public int getPendingCount() {
        synchronized (queue) {
            return queue.size();
        }
    }

    public List<QueueItem> getPendingSnapshot() {
        synchronized (queue) {
            return new ArrayList<>(queue);
        }
    }

    private void sortQueueLocked() {
        queue.sort((a, b) -> {
            int p = Integer.compare(b.priority, a.priority);
            if (p != 0) return p;
            int s = Double.compare(b.score, a.score);
            if (s != 0) return s;
            return Long.compare(a.enqueuedAtMs, b.enqueuedAtMs);
        });
    }

    private void scheduleNext(long delayMs) {
        synchronized (queue) {
            if (queue.isEmpty()) {
                scheduled.set(false);
                return;
            }
        }
        if (scheduled.compareAndSet(false, true)) {
            executor.schedule(this::processOne, delayMs, TimeUnit.MILLISECONDS);
        }
    }

    private void processOne() {
        scheduled.set(false);
        if (!SmartDownloadsManager.isEnabled()) return;

        synchronized (queue) {
            if (queue.isEmpty()) return;
        }

        if (SmartDownloadsManager.isWifiOnly() && !isOnUnmeteredWifi()) {
            scheduleNext(RETRY_GUARD_DELAY_MS);
            return;
        }

        if (SmartDownloadsManager.isBatteryGuardEnabled() && isLowBatteryAndNotCharging()) {
            scheduleNext(RETRY_GUARD_DELAY_MS);
            return;
        }

        if (SmartCleanupEngine.getAvailableDeviceBytes() < SmartCleanupEngine.MIN_DEVICE_FREE_BYTES) {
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
                manager.onTrackDownloadVerified(item.videoId);
            } else {
                manager.ensureCapacityForNewTrack();
                boolean dispatched = SmartDownloadsPatch.dispatchOfflineAdd(item.videoId);
                if (dispatched) {
                    manager.onTrackDownloadStarted(item.videoId);
                    scheduleVerify(item, 0);
                } else {
                    handleRetry(item, "Offline dispatcher not ready");
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "SmartDownloadWorker: failed " + item.videoId, ex);
            handleRetry(item, ex.getClass().getSimpleName());
        }

        synchronized (queue) {
            if (!queue.isEmpty()) {
                scheduleNext(DELAY_BETWEEN_DOWNLOADS_MS);
            }
        }
    }

    private void scheduleVerify(QueueItem item, int step) {
        if (step >= VERIFY_DELAYS_SEC.length) {
            handleRetry(item, "Download timed out in YT Music");
            return;
        }
        verifier.schedule(() -> {
            try {
                if (OfflineVideoExporter.isExportable(item.videoId)) {
                    manager.onTrackDownloadVerified(item.videoId);
                } else {
                    scheduleVerify(item, step + 1);
                }
            } catch (Exception ex) {
                scheduleVerify(item, step + 1);
            }
        }, VERIFY_DELAYS_SEC[step], TimeUnit.SECONDS);
    }

    private void handleRetry(QueueItem item, String reason) {
        item.attempts++;
        if (item.attempts < MAX_RETRIES) {
            synchronized (queue) {
                queue.add(item);
                sortQueueLocked();
            }
            scheduleNext(DELAY_BETWEEN_DOWNLOADS_MS);
        } else {
            manager.onTrackDownloadFailed(item.videoId, reason);
        }
    }

    private static boolean isOnUnmeteredWifi() {
        Context context = Utils.getContext();
        if (context == null) return false;
        ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return false;
        Network active = cm.getActiveNetwork();
        if (active == null) return false;
        NetworkCapabilities caps = cm.getNetworkCapabilities(active);
        return caps != null
                && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
    }

    private static boolean isLowBatteryAndNotCharging() {
        Context context = Utils.getContext();
        if (context == null) return false;
        Intent battery = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (battery == null) return false;
        int status = battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                || status == BatteryManager.BATTERY_STATUS_FULL;
        if (charging) return false;
        int level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        if (level < 0 || scale <= 0) return false;
        return ((int) ((level * 100f) / scale)) < MIN_BATTERY_PCT;
    }
}
