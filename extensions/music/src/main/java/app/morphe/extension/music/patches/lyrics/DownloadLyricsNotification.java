/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6700
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Silent progress notification for background offline lyrics downloads.
 * Uses Android system download icons so no new drawable assets are required, and degrades
 * silently if notification permission is unavailable.
 */
final class DownloadLyricsNotification {

    private static final String CHANNEL_ID = "morphe_download_lyrics";
    private static final int NOTIFICATION_ID = 0x6D6C_7972; // "mlyr"

    private static volatile boolean channelCreated;

    private DownloadLyricsNotification() {
    }

    static void showResolving() {
        notifySafely(buildBase(true, android.R.drawable.stat_sys_download)
                .setContentText(str("morphe_music_lyrics_download_notif_finding"))
                .setProgress(0, 0, true));
    }

    static void showProgress(int processed, int total) {
        if (total <= 0) {
            showResolving();
            return;
        }
        notifySafely(buildBase(true, android.R.drawable.stat_sys_download)
                .setContentText(str("morphe_music_lyrics_download_notif_progress", processed, total))
                .setProgress(total, Math.min(processed, total), false));
    }

    static void showComplete(int saved, int total) {
        if (total <= 0) {
            cancel();
            return;
        }
        notifySafely(buildBase(false, android.R.drawable.stat_sys_download_done)
                .setContentText(str("morphe_music_lyrics_download_notif_done", saved, total))
                .setProgress(0, 0, false)
                .setAutoCancel(true));
    }

    static void cancel() {
        try {
            NotificationManager manager = manager();
            if (manager != null) {
                manager.cancel(NOTIFICATION_ID);
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not cancel download lyrics notification", ex);
        }
    }

    private static Notification.Builder buildBase(boolean ongoing, int smallIcon) {
        Context context = Utils.getContext();
        return new Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(smallIcon)
                .setContentTitle(str("morphe_music_lyrics_download_notif_title"))
                .setOngoing(ongoing)
                .setOnlyAlertOnce(true);
    }

    // The app declares the notification permission. Without it the notification is not shown.
    @SuppressLint("NotificationPermission")
    private static void notifySafely(Notification.Builder builder) {
        try {
            Context context = Utils.getContext();
            NotificationManager manager = manager();
            if (context == null || manager == null) {
                return;
            }
            ensureChannel(manager);
            manager.notify(NOTIFICATION_ID, builder.build());
        } catch (SecurityException ex) {
            Logger.printDebug(() -> "Notification permission denied for offline lyrics sync", ex);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not post download lyrics notification", ex);
        }
    }

    private static NotificationManager manager() {
        Context context = Utils.getContext();
        if (context == null) {
            return null;
        }
        return (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
    }

    private static void ensureChannel(NotificationManager manager) {
        if (channelCreated) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                str("morphe_music_lyrics_download_notif_title"),
                NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);
        channel.setSound(null, null);
        channel.enableVibration(false);
        manager.createNotificationChannel(channel);
        channelCreated = true;
    }
}
