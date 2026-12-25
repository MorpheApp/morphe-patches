/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7079
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.smartdownloads;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.BatteryManager;
import android.util.LruCache;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.ui.CustomDialog;

public final class SmartDownloadsDashboardController {

    public static final int LIBRARY_SORT_TITLE = 0;
    public static final int LIBRARY_SORT_ARTIST = 1;
    public static final int LIBRARY_SORT_RECENT = 2;
    public static final int LIBRARY_SORT_SIZE = 3;

    private static final long BYTES_PER_MB = 1024L * 1024L;
    private static final long MIN_DEVICE_FREE_BYTES = 500L * 1024L * 1024L;
    private static final int MIN_BATTERY_PERCENT = 15;

    public static final class DashboardState {
        public final boolean smartDownloadsEnabled;
        public final int totalSongs, pinnedCount, queuedCount;
        public final long cacheUsedMb;
        public final List<SmartDownloadTrack> recentTracks, allTracks;
        public final List<SmartDownloadStore.ActivityEvent> activityEvents;
        public final List<SmartRecommendation> recommendations;

        DashboardState(boolean enabled, int total, long mb, int pinned, int queued,
                       List<SmartDownloadTrack> recent, List<SmartDownloadTrack> all,
                       List<SmartDownloadStore.ActivityEvent> events, List<SmartRecommendation> recs) {
            this.smartDownloadsEnabled = enabled;
            this.totalSongs = total;
            this.cacheUsedMb = mb;
            this.pinnedCount = pinned;
            this.queuedCount = queued;
            this.recentTracks = recent;
            this.allTracks = all;
            this.activityEvents = events;
            this.recommendations = recs;
        }
    }

    public static final class StorageOverviewData {
        public final long totalDeviceBytes, usedDeviceBytes, freeDeviceBytes, smartCacheBytes, maxBudgetBytes;
        public final List<SmartDownloadTrack> cachedBySizeDesc;

        StorageOverviewData(long total, long used, long free, long cache, long budget, List<SmartDownloadTrack> list) {
            this.totalDeviceBytes = total;
            this.usedDeviceBytes = used;
            this.freeDeviceBytes = free;
            this.smartCacheBytes = cache;
            this.maxBudgetBytes = budget;
            this.cachedBySizeDesc = list;
        }
    }

    public static final class WaitingItem {
        public final int position;
        public final SmartDownloadWorker.QueueItem queueItem;
        @Nullable public final SmartDownloadTrack track;

        WaitingItem(int position, SmartDownloadWorker.QueueItem queueItem, @Nullable SmartDownloadTrack track) {
            this.position = position;
            this.queueItem = queueItem;
            this.track = track;
        }
    }

    public static final class QueueOverviewData {
        public final List<SmartDownloadTrack> downloading, listeningActivity;
        public final List<WaitingItem> waiting;
        public final String waitingConditionLabel;

        QueueOverviewData(List<SmartDownloadTrack> downloading, List<WaitingItem> waiting,
                          List<SmartDownloadTrack> listening, String condition) {
            this.downloading = downloading;
            this.waiting = waiting;
            this.listeningActivity = listening;
            this.waitingConditionLabel = condition;
        }
    }

    private final SmartDownloadsManager manager = SmartDownloadsManager.getInstance();
    private final SmartRecommendationEngine recEngine = SmartRecommendationEngine.getInstance();
    private final ExecutorService ioExecutor = Executors.newFixedThreadPool(3);
    private final LruCache<String, Bitmap> bitmapCache = new LruCache<>(48);

    private void runAsync(Runnable task) {
        ioExecutor.execute(() -> {
            try { task.run(); } catch (Exception ex) { Logger.printException(() -> "DashboardController error", ex); }
        });
    }

    public void setSmartDownloadsEnabled(boolean enabled) {
        Settings.SMART_DOWNLOADS.save(enabled);
        if (enabled) manager.resumePendingQueue();
    }

    public void loadState(String query, boolean syncStorage, Consumer<DashboardState> callback) {
        runAsync(() -> {
            if (syncStorage) {
                manager.syncWithOfflineStorage();
                manager.pruneUnplayedDaily();
            }
            String q = norm(query);
            List<SmartDownloadTrack> all = manager.getAllTracksSorted();
            List<SmartDownloadTrack> filteredAll = filterTracks(all, q);

            List<SmartDownloadTrack> recent = new ArrayList<>(filteredAll);
            recent.sort((a, b) -> {
                if (a.isDownloading != b.isDownloading) return a.isDownloading ? -1 : 1;
                return Long.compare(Math.max(b.cachedAtMs, b.lastPlayedMs), Math.max(a.cachedAtMs, a.lastPlayedMs));
            });

            Set<String> pendingIds = new HashSet<>();
            for (SmartDownloadWorker.QueueItem qi : manager.getPendingQueue()) pendingIds.add(qi.videoId);

            int downloadingCount = 0;
            int listeningCount = 0;
            for (SmartDownloadTrack t : all) {
                if (t.isDownloading) downloadingCount++;
                else if (!t.isCached && !t.isExcluded && !pendingIds.contains(t.videoId)) listeningCount++;
            }

            DashboardState state = new DashboardState(
                    Settings.SMART_DOWNLOADS.get(),
                    manager.getCachedCount(),
                    manager.getUsedStorageBytes() / BYTES_PER_MB,
                    manager.getPinnedCount(),
                    pendingIds.size() + downloadingCount + listeningCount,
                    recent,
                    filteredAll,
                    manager.getActivityLog(),
                    filterRecommendations(recEngine.getCachedRecommendations(), q)
            );
            Utils.runOnMainThreadNowOrLater(() -> callback.accept(state));
        });
    }

    public void loadCachedLibrary(String query, int sortMode, Consumer<List<SmartDownloadTrack>> callback) {
        runAsync(() -> {
            String q = norm(query);
            List<SmartDownloadTrack> cached = new ArrayList<>();
            for (SmartDownloadTrack t : manager.getAllTracksSorted()) {
                if (t.isCached && (q.isEmpty() || t.displayName().toLowerCase(Locale.ROOT).contains(q))) cached.add(t);
            }
            cached.sort((a, b) -> switch (sortMode) {
                case LIBRARY_SORT_ARTIST -> {
                    int c = (a.artist.isEmpty() ? a.title : a.artist).compareToIgnoreCase(b.artist.isEmpty() ? b.title : b.artist);
                    yield c != 0 ? c : a.title.compareToIgnoreCase(b.title);
                }
                case LIBRARY_SORT_RECENT -> Long.compare(Math.max(b.cachedAtMs, b.lastPlayedMs), Math.max(a.cachedAtMs, a.lastPlayedMs));
                case LIBRARY_SORT_SIZE -> Long.compare(b.effectiveSizeBytes(), a.effectiveSizeBytes());
                default -> (a.title.isEmpty() ? a.videoId : a.title).compareToIgnoreCase(b.title.isEmpty() ? b.videoId : b.title);
            });
            Utils.runOnMainThreadNowOrLater(() -> callback.accept(cached));
        });
    }

    public void loadStorageOverview(Consumer<StorageOverviewData> callback) {
        runAsync(() -> {
            long total = manager.getTotalDeviceBytes();
            long free = manager.getAvailableDeviceBytes();
            long budget = SmartCleanupEngine.effectiveStorageBudgetBytes(
                    SmartDownloadsManager.getMaxStorageBytes(), Settings.SMART_DOWNLOADS_STORAGE_MODE.get());
            List<SmartDownloadTrack> cached = new ArrayList<>();
            for (SmartDownloadTrack t : manager.getAllTracksSorted()) if (t.isCached) cached.add(t);
            cached.sort((a, b) -> {
                int c = Long.compare(b.effectiveSizeBytes(), a.effectiveSizeBytes());
                return c != 0 ? c : a.displayName().compareToIgnoreCase(b.displayName());
            });
            StorageOverviewData data = new StorageOverviewData(
                    total, Math.max(0L, total - free), free, manager.getUsedStorageBytes(), budget, cached);
            Utils.runOnMainThreadNowOrLater(() -> callback.accept(data));
        });
    }

    public void loadPinnedTracks(boolean pinnedOnly, Consumer<List<SmartDownloadTrack>> callback) {
        runAsync(() -> {
            List<SmartDownloadTrack> out = new ArrayList<>();
            for (SmartDownloadTrack t : manager.getAllTracksSorted()) {
                if (pinnedOnly ? t.isPinned : (!t.isPinned && !t.isExcluded)) out.add(t);
            }
            Utils.runOnMainThreadNowOrLater(() -> callback.accept(out));
        });
    }

    public void loadQueueOverview(Consumer<QueueOverviewData> callback) {
        runAsync(() -> {
            List<SmartDownloadWorker.QueueItem> pending = manager.getPendingQueue();
            Set<String> pendingIds = new HashSet<>();
            List<WaitingItem> waiting = new ArrayList<>(pending.size());
            for (int i = 0; i < pending.size(); i++) {
                SmartDownloadWorker.QueueItem qi = pending.get(i);
                pendingIds.add(qi.videoId);
                waiting.add(new WaitingItem(i + 1, qi, manager.getTrack(qi.videoId)));
            }

            List<SmartDownloadTrack> downloading = new ArrayList<>();
            List<SmartDownloadTrack> listening = new ArrayList<>();
            for (SmartDownloadTrack t : manager.getAllTracksSorted()) {
                if (t.isDownloading) downloading.add(t);
                else if (!t.isCached && !pendingIds.contains(t.videoId)) listening.add(t);
            }
            listening.sort((a, b) -> {
                int p = Integer.compare(b.playCount, a.playCount);
                return p != 0 ? p : Long.compare(b.lastPlayedMs, a.lastPlayedMs);
            });

            QueueOverviewData data = new QueueOverviewData(downloading, waiting, listening, resolveWaitingCondition());
            Utils.runOnMainThreadNowOrLater(() -> callback.accept(data));
        });
    }

    public void loadRecommendations(String query, boolean forceRefresh, Consumer<List<SmartRecommendation>> callback) {
        ioExecutor.execute(() -> {
            try {
                List<SmartRecommendation> filtered = filterRecommendations(
                        recEngine.loadRecommendations(manager, forceRefresh), norm(query));
                Utils.runOnMainThreadNowOrLater(() -> callback.accept(filtered));
            } catch (Exception ex) {
                Utils.runOnMainThreadNowOrLater(() -> callback.accept(Collections.emptyList()));
            }
        });
    }

    public void loadTrackThumbnail(String videoId, Consumer<Bitmap> callback) {
        String key = "track_" + videoId;
        Bitmap cached = bitmapCache.get(key);
        if (cached != null && !cached.isRecycled()) { callback.accept(cached); return; }
        runAsync(() -> decodeFileThumb(key, manager.getThumbnailFile(videoId), callback));
    }

    public void loadRecommendationThumbnail(SmartRecommendation rec, Consumer<Bitmap> callback) {
        String key = "rec_" + rec.videoId;
        Bitmap cached = bitmapCache.get(key);
        if (cached != null && !cached.isRecycled()) { callback.accept(cached); return; }
        runAsync(() -> {
            if (decodeFileThumb(key, manager.getThumbnailFile(rec.videoId), callback)) return;
            if (rec.thumbnailUrl == null || rec.thumbnailUrl.isEmpty()) return;
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(rec.thumbnailUrl).openConnection();
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(6000);
                if (conn.getResponseCode() == HttpURLConnection.HTTP_OK) {
                    try (InputStream in = conn.getInputStream()) {
                        Bitmap bmp = BitmapFactory.decodeStream(in);
                        if (bmp != null) {
                            bitmapCache.put(key, bmp);
                            Utils.runOnMainThreadNowOrLater(() -> callback.accept(bmp));
                        }
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    private boolean decodeFileThumb(String key, @Nullable File file, Consumer<Bitmap> callback) {
        if (file == null || !file.exists()) return false;
        Bitmap bmp = BitmapFactory.decodeFile(file.getAbsolutePath());
        if (bmp == null) return false;
        bitmapCache.put(key, bmp);
        Utils.runOnMainThreadNowOrLater(() -> callback.accept(bmp));
        return true;
    }

    public void playTrack(Activity activity, String videoId, @Nullable Runnable onAfterLaunch) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://music.youtube.com/watch?v=" + videoId));
            intent.setPackage(activity.getPackageName());
            intent.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            activity.startActivity(intent);
            if (onAfterLaunch != null) onAfterLaunch.run();
        } catch (Exception ex) {
            Utils.showToastShort(str("morphe_music_smart_downloads_v4_play_failed"));
        }
    }

    public void togglePin(SmartDownloadTrack track, Runnable onDone) {
        runAsync(() -> finishWithToast(str(manager.togglePin(track.videoId, track.title, track.artist)
                ? "morphe_music_smart_downloads_toast_pinned" : "morphe_music_smart_downloads_toast_unpinned"), onDone));
    }

    public void pinSelectedTracks(List<SmartDownloadTrack> tracks, Runnable onDone) {
        runAsync(() -> {
            for (SmartDownloadTrack t : tracks) if (!t.isPinned) manager.togglePin(t.videoId, t.title, t.artist);
            finishWithToast(str("morphe_music_smart_downloads_toast_pinned"), onDone);
        });
    }

    public void removeTrack(String videoId, Runnable onDone) {
        runAsync(() -> finishWithToast(str(manager.deleteTrack(videoId)
                ? "morphe_music_smart_downloads_toast_deleted" : "morphe_music_smart_downloads_remove_unavailable"), onDone));
    }

    public void removeFromQueue(String videoId, Runnable onDone) {
        runAsync(() -> { manager.removeFromQueue(videoId); finishWithToast(str("morphe_music_smart_downloads_v4_toast_dequeued"), onDone); });
    }

    public void cancelActiveDownload(String videoId, Runnable onDone) {
        runAsync(() -> {
            boolean cancelled = manager.cancelActiveDownload(videoId);
            finishWithToast(str(cancelled
                    ? "morphe_music_smart_downloads_v4_toast_cancelled"
                    : "morphe_music_smart_downloads_v4_cancel_unavailable"), onDone);
        });
    }

    public void clearUnplayedOpened(Runnable onDone) {
        runAsync(() -> {
            int removed = manager.clearUnplayedOpened();
            finishWithToast(str("morphe_music_smart_downloads_v4_toast_cleared_unplayed", removed), onDone);
        });
    }

    public void requestDownload(String videoId, Runnable onDone) {
        runAsync(() -> { manager.requestDownload(videoId); finishWithToast(str("morphe_music_smart_downloads_toast_queued_critical"), onDone); });
    }

    public void acceptRecommendation(Context context, SmartRecommendation rec, Runnable onDone) {
        if (!Settings.SMART_DOWNLOADS.get()) {
            new CustomDialog.Builder(context)
                    .setTitle(str("morphe_music_smart_downloads_v4_enable_prompt_title"))
                    .setMessage(str("morphe_music_smart_downloads_v4_enable_prompt_msg"))
                    .setOkButton(str("morphe_music_smart_downloads_v4_enable_prompt_yes"), () -> {
                        setSmartDownloadsEnabled(true);
                        performAccept(rec, onDone);
                    })
                    .setCancelButton()
                    .show();
            return;
        }
        performAccept(rec, onDone);
    }

    private void performAccept(SmartRecommendation rec, Runnable onDone) {
        Bitmap thumb = bitmapCache.get("rec_" + rec.videoId);
        runAsync(() -> {
            recEngine.acceptRecommendation(manager, rec, thumb);
            finishWithToast(str("morphe_music_smart_downloads_v4_rec_toast_queued"), onDone);
        });
    }

    public void rejectRecommendation(SmartRecommendation rec, boolean notThisType, Runnable onDone) {
        runAsync(() -> {
            recEngine.rejectRecommendation(rec, notThisType);
            finishWithToast(str(notThisType ? "morphe_music_smart_downloads_v4_rec_toast_not_this_type"
                    : "morphe_music_smart_downloads_v4_rec_toast_rejected"), onDone);
        });
    }

    public void showRecommendationMenu(Context context, SmartRecommendation rec, Runnable onDone) {
        String[] actions = {
                str("morphe_music_smart_downloads_v4_rec_download"),
                str("morphe_music_smart_downloads_v4_rec_action_reject"),
                str("morphe_music_smart_downloads_v4_rec_action_not_this_type")
        };
        CustomDialogListPreference.createActionListDialog(context, rec.title, actions, w -> {
            if (w == 0) acceptRecommendation(context, rec, onDone);
            else rejectRecommendation(rec, w == 2, onDone);
        }).show();
    }

    public void showTrackActions(Context context, SmartDownloadTrack track, Runnable onChanged) {
        String[] actions = {
                str(track.isPinned ? "morphe_music_smart_downloads_action_unpin" : "morphe_music_smart_downloads_action_pin"),
                str(track.isProtected ? "morphe_music_smart_downloads_action_unprotect" : "morphe_music_smart_downloads_action_protect"),
                str("morphe_music_smart_downloads_action_cache_now"),
                str("morphe_music_smart_downloads_action_exclude"),
                str("morphe_music_smart_downloads_action_delete")
        };
        CustomDialogListPreference.createActionListDialog(context, track.displayName(), actions, w -> {
            switch (w) {
                case 0 -> Utils.showToastShort(str(manager.togglePin(track.videoId, track.title, track.artist)
                        ? "morphe_music_smart_downloads_toast_pinned" : "morphe_music_smart_downloads_toast_unpinned"));
                case 1 -> Utils.showToastShort(str(manager.toggleProtected(track.videoId)
                        ? "morphe_music_smart_downloads_toast_protected" : "morphe_music_smart_downloads_toast_unprotected"));
                case 2 -> { manager.requestDownload(track.videoId); Utils.showToastShort(str("morphe_music_smart_downloads_toast_queued_critical")); }
                case 3 -> Utils.showToastShort(str(manager.excludeTrack(track.videoId)
                        ? "morphe_music_smart_downloads_toast_excluded" : "morphe_music_smart_downloads_remove_unavailable"));
                case 4 -> Utils.showToastShort(str(manager.deleteTrack(track.videoId)
                        ? "morphe_music_smart_downloads_toast_deleted" : "morphe_music_smart_downloads_remove_unavailable"));
            }
            onChanged.run();
        }).show();
    }

    public void exportBackup() {
        runAsync(() -> {
            String path = manager.exportBackup();
            Utils.runOnMainThreadNowOrLater(() -> Utils.showToastLong(path != null
                    ? str("morphe_music_smart_downloads_backup_saved", path) : str("morphe_music_smart_downloads_backup_failed")));
        });
    }

    public void importBackup(Runnable onDone) {
        runAsync(() -> {
            SmartDownloadStore.RestoreResult res = manager.importBackup();
            Utils.runOnMainThreadNowOrLater(() -> {
                Utils.showToastLong(res != null ? str("morphe_music_smart_downloads_restore_ok", res.restoredCount, res.requeueVideoIds.size())
                        : str("morphe_music_smart_downloads_restore_none"));
                onDone.run();
            });
        });
    }

    public void syncNow(Runnable onDone) {
        runAsync(() -> { manager.syncWithOfflineStorage(); finishWithToast(str("morphe_music_smart_downloads_v4_toast_synced"), onDone); });
    }

    public void resetTasteProfile(Runnable onDone) {
        runAsync(() -> { recEngine.resetTasteProfile(); finishWithToast(str("morphe_music_smart_downloads_v4_toast_taste_reset"), onDone); });
    }

    public void showCleanupPreview(Context context, Runnable onDone) {
        List<SmartDownloadTrack> candidates = manager.getCleanupCandidates();
        if (candidates.isEmpty()) {
            new CustomDialog.Builder(context).setTitle(str("morphe_music_smart_downloads_preview_title"))
                    .setMessage(str("morphe_music_smart_downloads_preview_empty")).setOkButton().show();
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (SmartDownloadTrack t : candidates) sb.append("- ").append(t.displayName()).append(" (").append(t.recommendationScore).append(")\n");
        new CustomDialog.Builder(context)
                .setTitle(str("morphe_music_smart_downloads_preview_candidates_title", candidates.size()))
                .setMessage(sb.toString())
                .setOkButton(str("morphe_music_smart_downloads_preview_run"), () -> {
                    int removed = manager.runManualCleanup();
                    Utils.showToastShort(removed < 0 ? str("morphe_music_smart_downloads_remove_unavailable")
                            : str("morphe_music_smart_downloads_preview_cleaned", removed));
                    onDone.run();
                }).setCancelButton().show();
    }

    private void finishWithToast(String msg, Runnable onDone) {
        Utils.runOnMainThreadNowOrLater(() -> { Utils.showToastShort(msg); onDone.run(); });
    }

    private String resolveWaitingCondition() {
        if (!Settings.SMART_DOWNLOADS.get()) return str("morphe_music_smart_downloads_v4_queue_waiting_paused");
        if (Settings.SMART_DOWNLOADS_WIFI_ONLY.get() && !isOnUnmeteredWifi()) return str("morphe_music_smart_downloads_v4_queue_waiting_wifi");
        if (Settings.SMART_DOWNLOADS_BATTERY_GUARD.get() && isBatteryLow()) return str("morphe_music_smart_downloads_v4_queue_waiting_battery");
        if (manager.getAvailableDeviceBytes() < MIN_DEVICE_FREE_BYTES) return str("morphe_music_smart_downloads_v4_queue_waiting_space");
        return str("morphe_music_smart_downloads_v4_queue_waiting_ready");
    }

    @SuppressLint("MissingPermission")
    private static boolean isOnUnmeteredWifi() {
        try {
            Context ctx = Utils.getContext();
            ConnectivityManager cm = ctx != null ? ctx.getSystemService(ConnectivityManager.class) : null;
            Network net = cm != null ? cm.getActiveNetwork() : null;
            NetworkCapabilities caps = net != null ? cm.getNetworkCapabilities(net) : null;
            return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        } catch (Exception ignored) { return false; }
    }

    private static boolean isBatteryLow() {
        try {
            Context ctx = Utils.getContext();
            BatteryManager bm = ctx != null ? ctx.getSystemService(BatteryManager.class) : null;
            if (bm == null) return false;
            int pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
            return !bm.isCharging() && pct > 0 && pct < MIN_BATTERY_PERCENT;
        } catch (Exception ignored) { return false; }
    }

    private static String norm(@Nullable String q) { return q == null ? "" : q.trim().toLowerCase(Locale.ROOT); }

    private static List<SmartDownloadTrack> filterTracks(List<SmartDownloadTrack> tracks, String q) {
        if (q.isEmpty()) return tracks;
        List<SmartDownloadTrack> out = new ArrayList<>();
        for (SmartDownloadTrack t : tracks) if (t.displayName().toLowerCase(Locale.ROOT).contains(q)) out.add(t);
        return out;
    }

    private static List<SmartRecommendation> filterRecommendations(List<SmartRecommendation> recs, String q) {
        if (q.isEmpty()) return recs;
        List<SmartRecommendation> out = new ArrayList<>();
        for (SmartRecommendation r : recs) {
            if (r.title.toLowerCase(Locale.ROOT).contains(q) || r.artist.toLowerCase(Locale.ROOT).contains(q)) out.add(r);
        }
        return out;
    }
}
