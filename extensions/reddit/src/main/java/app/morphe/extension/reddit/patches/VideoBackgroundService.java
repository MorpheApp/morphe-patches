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
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.IBinder;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;

/**
 * Foreground service that keeps the app running while a video plays in the background.
 * Declared in the manifest during patching.
 */
@SuppressWarnings("unused")
public final class VideoBackgroundService extends Service {

    private static final String ACTION_PAUSE = "app.morphe.VIDEO_BACKGROUND_PAUSE";
    private static final String CHANNEL_ID = "morphe_video_background";
    private static final int NOTIFICATION_ID = 0x4D564247;

    private static final int SMALL_ICON_ID = getDrawableId(
            "exo_notification_small_icon", android.R.drawable.ic_media_play);
    private static final int PAUSE_ICON_ID = getDrawableId(
            "exo_notification_pause", android.R.drawable.ic_media_pause);

    /**
     * Service that is in the foreground, or null if there is none.
     */
    @Nullable
    private static VideoBackgroundService foregroundService;

    static void start(Context context) {
        context.startForegroundService(new Intent(context, VideoBackgroundService.class));
    }

    /**
     * Stopping a service that was started but is not yet in the foreground crashes the app.
     * Such a service instead stops itself once it is in the foreground.
     */
    static void stop() {
        if (foregroundService != null) {
            foregroundService.stopSelf();
            foregroundService = null;
        }
    }

    private static int getDrawableId(String name, int fallback) {
        final int id = ResourceUtils.getDrawableIdentifier(name);
        return id != 0 ? id : fallback;
    }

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
                startForeground(NOTIFICATION_ID, notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }

            if (VideoPipPatch.isInBackground()) {
                foregroundService = this;
            } else {
                // The user returned to the app before the service started.
                stopSelf();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onStartCommand failure", ex);
            VideoPipPatch.stopBackground();
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onTaskRemoved(@Nullable Intent rootIntent) {
        try {
            VideoPipPatch.stopBackground();
            stopSelf();
        } catch (Exception ex) {
            Logger.printException(() -> "onTaskRemoved failure", ex);
        }
    }

    @Override
    public void onDestroy() {
        if (foregroundService == this) {
            foregroundService = null;
        }
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(@Nullable Intent intent) {
        return null;
    }

    private Notification buildNotification() {
        // Creating a channel that already exists does nothing.
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel(
                CHANNEL_ID,
                str("morphe_video_background_channel"),
                NotificationManager.IMPORTANCE_LOW));

        PendingIntent pauseIntent = PendingIntent.getService(
                this,
                0,
                new Intent(this, VideoBackgroundService.class).setAction(ACTION_PAUSE),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder builder = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(SMALL_ICON_ID)
                .setContentTitle(str("morphe_video_background_title"))
                .setContentText(str("morphe_video_background_text"))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, PAUSE_ICON_ID),
                        str("morphe_video_background_pause"),
                        pauseIntent
                ).build());

        // Launching the app brings its task, with the video, back to the front.
        Intent launchIntent = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (launchIntent != null) {
            builder.setContentIntent(PendingIntent.getActivity(
                    this,
                    0,
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        }

        return builder.build();
    }
}
