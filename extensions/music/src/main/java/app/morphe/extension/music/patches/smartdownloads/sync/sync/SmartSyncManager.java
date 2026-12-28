/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7246
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.smartdownloads.sync;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.annotation.Nullable;
import java.text.DateFormat;
import java.util.Date;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import app.morphe.extension.music.patches.smartdownloads.SmartDownloadStore;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

public final class SmartSyncManager {
    private static final String PREFS = "morphe_smart_downloads_sync";
    private static final String KEY_PID = "sync_playlist_id";
    private static final String KEY_LAST_MS = "last_sync_ms";
    private static final String KEY_HASH = "last_payload_hash";
    private static final String KEY_CHECKED = "initial_restore_checked";
    private static final String KEY_WELCOME_PENDING = "welcome_banner_pending";

    public interface Bridge {
        SmartSyncPayload exportFullState();
        SmartDownloadStore.RestoreResult applyRestoredState(SmartSyncPayload merged);
    }

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private static volatile boolean syncing;
    @Nullable private static volatile String cachedPid;
    private static volatile boolean pidLoaded;

    private SmartSyncManager() {}

    public static boolean isSyncPlaylistBrowseId(@Nullable String browseId) {
        if (browseId == null) return false;
        if (!pidLoaded && Utils.getContext() != null) {
            cachedPid = prefs(Utils.getContext()).getString(KEY_PID, null);
            pidLoaded = true;
        }
        String pid = cachedPid;
        return pid != null && !pid.isEmpty() && (browseId.equals("VL" + pid) || browseId.equals(pid));
    }

    private static void savePidCache(String pid) {
        cachedPid = pid;
        pidLoaded = true;
    }

    public static boolean hasPendingWelcome(@Nullable Context ctx) {
        return ctx != null && prefs(ctx).getBoolean(KEY_WELCOME_PENDING, false);
    }

    public static void clearPendingWelcome(@Nullable Context ctx) {
        if (ctx != null) prefs(ctx).edit().putBoolean(KEY_WELCOME_PENDING, false).apply();
    }

    public static long getScheduleIntervalMs() {
        return switch (Settings.SMART_DOWNLOADS_SYNC_SCHEDULE.get()) {
            case "daily" -> TimeUnit.DAYS.toMillis(1);
            case "weekly" -> TimeUnit.DAYS.toMillis(7);
            case "monthly" -> TimeUnit.DAYS.toMillis(30);
            default -> Long.MAX_VALUE;
        };
    }

    public static String getLastSyncSummary(@Nullable Context ctx) {
        if (ctx == null) return str("morphe_music_smart_downloads_sync_never");
        long ms = prefs(ctx).getLong(KEY_LAST_MS, 0L);
        if (ms <= 0L) return str("morphe_music_smart_downloads_sync_never");
        String formatted = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(ms));
        return str("morphe_music_smart_downloads_sync_last_format", formatted);
    }

    public static void onSessionReady(Context ctx, Bridge bridge) {
        if (!Settings.SMART_DOWNLOADS.get() || !Settings.SMART_DOWNLOADS_CLOUD_SYNC.get()) return;
        SharedPreferences p = prefs(ctx);
        if (!p.getBoolean(KEY_CHECKED, false)) {
            restoreNow(ctx, bridge, false, null);
            return;
        }
        long interval = getScheduleIntervalMs();
        if (interval != Long.MAX_VALUE && System.currentTimeMillis() - p.getLong(KEY_LAST_MS, 0L) >= interval) {
            backupNow(ctx, bridge, false, null);
        }
    }

    public static void backupNow(Context ctx, Bridge bridge, boolean manual, @Nullable Consumer<String> uiCallback) {
        if (!InnerTubeAuthCache.isAuthenticated()) {
            if (manual) notify(uiCallback, str("morphe_music_smart_downloads_sync_session_not_ready"));
            return;
        }
        if (syncing) return;
        syncing = true;
        EXEC.execute(() -> {
            try {
                SmartSyncPayload local = bridge.exportFullState();
                SharedPreferences p = prefs(ctx);
                if (!manual && local.computeContentHash().equals(p.getString(KEY_HASH, ""))) {
                    p.edit().putLong(KEY_LAST_MS, System.currentTimeMillis()).apply();
                    return;
                }
                InnerTubeSyncClient client = new InnerTubeSyncClient();
                String pid = p.getString(KEY_PID, null);
                if (pid == null) pid = client.findSyncPlaylistId();

                if (pid != null) {
                    SmartSyncPayload remote = client.fetchRemotePayload(pid);
                    if (remote != null) local = SmartSyncPayload.merge(local, remote);
                    String encoded = local.encodeForDescription();
                    if (!client.updatePlaylistDescription(pid, encoded)) pid = client.createSyncPlaylist(encoded);
                } else {
                    pid = client.createSyncPlaylist(local.encodeForDescription());
                }

                if (pid != null) {
                    savePidCache(pid);
                    p.edit().putString(KEY_PID, pid).putLong(KEY_LAST_MS, System.currentTimeMillis())
                            .putString(KEY_HASH, local.computeContentHash()).putBoolean(KEY_CHECKED, true).apply();
                    notify(uiCallback, str("morphe_music_smart_downloads_sync_backup_success", local.tracks.size()));
                } else if (manual) {
                    notify(uiCallback, str("morphe_music_smart_downloads_sync_backup_failed"));
                }
            } catch (Exception ex) {
                Logger.printException(() -> "SmartSync backup failed", ex);
                if (manual) notify(uiCallback, str("morphe_music_smart_downloads_sync_backup_failed"));
            } finally {
                syncing = false;
            }
        });
    }

    public static void restoreNow(Context ctx, Bridge bridge, boolean manual, @Nullable Consumer<String> uiCallback) {
        if (!InnerTubeAuthCache.isAuthenticated()) {
            if (manual) notify(uiCallback, str("morphe_music_smart_downloads_sync_session_not_ready"));
            return;
        }
        if (syncing) return;
        syncing = true;
        EXEC.execute(() -> {
            try {
                SharedPreferences p = prefs(ctx);
                InnerTubeSyncClient client = new InnerTubeSyncClient();
                String pid = p.getString(KEY_PID, null);
                if (pid == null) pid = client.findSyncPlaylistId();

                if (pid == null) {
                    p.edit().putBoolean(KEY_CHECKED, true).apply();
                    if (manual) notify(uiCallback, str("morphe_music_smart_downloads_sync_no_backup_found"));
                    return;
                }
                savePidCache(pid);
                SmartSyncPayload remote = client.fetchRemotePayload(pid);
                if (remote == null || remote.tracks.isEmpty()) {
                    p.edit().putString(KEY_PID, pid).putBoolean(KEY_CHECKED, true).apply();
                    if (manual) notify(uiCallback, str("morphe_music_smart_downloads_sync_no_backup_found"));
                    return;
                }
                SmartSyncPayload merged = SmartSyncPayload.merge(bridge.exportFullState(), remote);
                SmartDownloadStore.RestoreResult res = bridge.applyRestoredState(merged);
                p.edit().putString(KEY_PID, pid).putBoolean(KEY_CHECKED, true)
                        .putBoolean(KEY_WELCOME_PENDING, true)
                        .putString(KEY_HASH, merged.computeContentHash())
                        .putLong(KEY_LAST_MS, Math.max(p.getLong(KEY_LAST_MS, 0L), remote.lastModifiedSec * 1000L))
                        .apply();
                notify(uiCallback, str("morphe_music_smart_downloads_sync_welcome_message",
                        res.restoredCount, res.requeueVideoIds.size()));
            } catch (Exception ex) {
                Logger.printException(() -> "SmartSync restore failed", ex);
                if (manual) notify(uiCallback, str("morphe_music_smart_downloads_sync_restore_failed"));
            } finally {
                syncing = false;
            }
        });
    }

    private static void notify(@Nullable Consumer<String> cb, String msg) {
        if (cb != null) Utils.runOnMainThreadNowOrLater(() -> cb.accept(msg));
        else Utils.showToastLong(msg);
    }

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
