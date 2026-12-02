/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5699
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.IBinder;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;

/**
 * Foreground service that keeps a full-screen video playing in the background when PiP does not open.
 */
@SuppressWarnings("unused")
public final class VideoBackgroundService extends Service {

    private static final String ACTION_PAUSE = "app.morphe.VIDEO_BACKGROUND_PAUSE";
    private static final String CHANNEL_ID = "morphe_video_background";
    private static final int NOTIFICATION_ID = 0x4D564247;

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        try {
            if (intent != null && ACTION_PAUSE.equals(intent.getAction())) {
                VideoPipPatch.stopBackground();
                stopSelf();
                return START_NOT_STICKY;
            }

            Notification notification = buildNotification();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onStartCommand failure", ex);
            VideoPipPatch.stopBackground();
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Nullable
    @Override
    public IBinder onBind(@Nullable Intent intent) {
        return null;
    }

    @SuppressWarnings("deprecation")
    private Notification buildNotification() {
        ensureNotificationChannel();

        final int smallIcon = getDrawableId("exo_notification_small_icon", android.R.drawable.ic_media_play);
        final int pauseIcon = getDrawableId("exo_notification_pause", android.R.drawable.ic_media_pause);
        String title = str("morphe_video_background_title");
        String text = str("morphe_video_background_text");
        String pauseLabel = str("morphe_video_background_pause");

        Intent launchIntent = getPackageManager().getLaunchIntentForPackage(getPackageName());
        PendingIntent contentIntent = launchIntent != null
                ? PendingIntent.getActivity(
                        this,
                        0,
                        launchIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)
                : null;

        Intent pauseIntent = new Intent(this, VideoBackgroundService.class).setAction(ACTION_PAUSE);
        PendingIntent pausePendingIntent = PendingIntent.getService(
                this,
                0,
                pauseIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Action pauseAction = new Notification.Action.Builder(
                Icon.createWithResource(this, pauseIcon),
                pauseLabel,
                pausePendingIntent)
                .build();

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);

        builder.setSmallIcon(smallIcon)
                .setContentTitle(title)
                .setContentText(text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(pauseAction);

        if (contentIntent != null) {
            builder.setContentIntent(contentIntent);
        }

        return builder.build();
    }

    private void ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null && manager.getNotificationChannel(CHANNEL_ID) == null) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID,
                    str("morphe_video_background_channel"),
                    NotificationManager.IMPORTANCE_LOW);
            manager.createNotificationChannel(channel);
        }
    }

    private static int getDrawableId(String name, int fallback) {
        final int resId = ResourceUtils.getDrawableIdentifier(name);
        return resId != 0 ? resId : fallback;
    }
}
