/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5484
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.cast;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;

import androidx.annotation.Nullable;

import java.net.UnknownHostException;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.cast.CastDeviceFinder;
import app.morphe.extension.shared.patches.MicroGSupportPatch;

/**
 * Keeps a {@link CastPlayback} running while the app is in the background.
 * <p>
 * Android only knows the services of the original manifest if the app is root mounted, and cannot start
 * this one. The cast then runs in the remote controls service of the app, which is also declared for media
 * playback. The app only binds to that service, so its start commands are free to use.
 * <p>
 * Everything here is used on the main thread, except {@link #current()}.
 */
public final class CastAdFreeService extends Service {

    /**
     * Added to the remote controls service of the app.
     */
    public interface RemoteControlsServiceInterface {
        /**
         * Sets the service that the notification controller of the app shows its notification with, moves out of
         * the foreground, and stops. Null while a cast runs in the service, so the app does none of that.
         */
        void patch_setNotificationService(@Nullable Service service);
    }

    /**
     * The patch adds the hooks to the class with the same name.
     */
    private static final String REMOTE_CONTROLS_SERVICE =
            "com.google.android.libraries.youtube.mdx.mediaroute.service.RemotePlaybackControlsService";

    /**
     * Not a result of {@link Service#onStartCommand}, which are never negative.
     */
    static final int NOT_HANDLED = -1;

    static final String ACTION_START = "app.morphe.youtube.cast.START";
    static final String ACTION_PLAY = "app.morphe.youtube.cast.PLAY";
    static final String ACTION_PAUSE = "app.morphe.youtube.cast.PAUSE";
    static final String ACTION_STOP = "app.morphe.youtube.cast.STOP";

    static final String EXTRA_VIDEO_ID = "video_id";
    static final String EXTRA_DEVICE_NAME = "device_name";
    static final String EXTRA_DEVICE_ADDRESS = "device_address";
    static final String EXTRA_DEVICE_PORT = "device_port";
    static final String EXTRA_DEVICE_HAS_VIDEO = "device_has_video";
    static final String EXTRA_START_SECONDS = "start_seconds";
    private static final String EXTRA_START_NUMBER = "start_number";

    @Nullable
    private static volatile CastPlayback playback;

    /**
     * Number of the last start command.
     */
    private static int lastStart;
    /**
     * Number of the last start command when the cast was stopped. Android delivers the commands later,
     * so one with this number or a lower one is for a cast that is already stopped.
     */
    private static int lastStoppedStart;

    /**
     * @return The running cast, if any.
     */
    @Nullable
    static CastPlayback current() {
        return playback;
    }

    static void start(Context context, CastDeviceFinder.CastDevice device, String videoId, double startSeconds) {
        Intent intent = new Intent(context, CastAdFreeService.class)
                .setAction(ACTION_START)
                .putExtra(EXTRA_VIDEO_ID, videoId)
                .putExtra(EXTRA_DEVICE_NAME, device.name())
                .putExtra(EXTRA_DEVICE_ADDRESS, device.host().getAddress())
                .putExtra(EXTRA_DEVICE_PORT, device.port())
                .putExtra(EXTRA_DEVICE_HAS_VIDEO, device.hasVideo())
                .putExtra(EXTRA_START_SECONDS, startSeconds)
                .putExtra(EXTRA_START_NUMBER, ++lastStart);
        // An app with the original package name can also be a regular install, which has this service.
        if (MicroGSupportPatch.isPackageNameOriginal()
                && context.getPackageManager().resolveService(intent, 0) == null) {
            Logger.printDebug(() -> "App is root mounted. Casting with the remote controls service");
            intent.setClassName(context, REMOTE_CONTROLS_SERVICE);
        }
        @Nullable ComponentName started = null;
        try {
            started = context.startForegroundService(intent);
            if (started == null) {
                Logger.printException(() -> "Cast service not found: " + intent.getComponent());
            }
        } catch (IllegalStateException ex) {
            // Android 12 and later can refuse it while the app is in the background.
            Logger.printException(() -> "Could not start the cast service", ex);
        }
        if (started == null) {
            Utils.showToastLong(str("morphe_cast_ad_free_failed", device.name()));
            CastPlayback current = playback;
            if (current == null) {
                CastMenuLounge.onCastEnded();
            } else {
                // The cast of the previous video.
                current.stopCast(true);
            }
        }
    }

    /**
     * Does not send a command to the service, as Android can refuse that while the app is in the background.
     */
    static void stop() {
        lastStoppedStart = lastStart;
        CastPlayback current = playback;
        if (current != null) {
            current.stopCast(true);
        }
    }

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        handleCommand(this, intent, startId);
        return START_NOT_STICKY;
    }

    /**
     * Injection point: start command of the remote controls service of the app.
     *
     * @return The result of the command, or {@link #NOT_HANDLED} for the original.
     */
    public static int onRemoteStartCommand(Service service, @Nullable Intent intent, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (!ACTION_START.equals(action) && !ACTION_PLAY.equals(action)
                && !ACTION_PAUSE.equals(action) && !ACTION_STOP.equals(action)) {
            return NOT_HANDLED;
        }
        handleCommand(service, intent, startId);
        return START_NOT_STICKY;
    }

    private static void handleCommand(Service service, @Nullable Intent intent, int startId) {
        try {
            String action = intent == null ? null : intent.getAction();
            if (ACTION_START.equals(action)) {
                startCast(service, intent, startId);
                return;
            }
            CastPlayback current = playback;
            if (current == null) {
                // The cast already ended.
                service.stopSelfResult(startId);
                return;
            }
            current.startId = startId;
            if (ACTION_PLAY.equals(action) || ACTION_PAUSE.equals(action)) {
                current.setPaused(ACTION_PAUSE.equals(action));
            } else {
                current.stopCast(true);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onStartCommand failure", ex);
            CastPlayback current = playback;
            if (current != null) {
                current.stopCast(false);
            }
        }
    }

    private static void startCast(Service service, Intent intent, int startId) throws UnknownHostException {
        CastPlayback current = playback;
        if (current == null) {
            current = new CastPlayback(service);
            playback = current;
            if (service instanceof RemoteControlsServiceInterface remoteControls) {
                remoteControls.patch_setNotificationService(null);
            }
        }
        current.startId = startId;
        // Always started, as the service must move to the foreground before it can stop.
        current.startCast(intent);
        if (intent.getIntExtra(EXTRA_START_NUMBER, 0) <= lastStoppedStart) {
            current.stopCast(true);
        }
    }

    /**
     * Ends the cast and its service. Does nothing if the cast already ended.
     *
     * @param stopReceiverApp If the receiver app is closed, which returns the device to its idle screen.
     */
    static void endCast(CastPlayback cast, boolean stopReceiverApp) {
        if (cast != playback) {
            return;
        }
        playback = null;
        cast.closeCast(stopReceiverApp);
        CastMenuLounge.onCastEnded();
        Service service = cast.service;
        service.stopForeground(STOP_FOREGROUND_REMOVE);
        // Keeps the service if a start command of another cast is waiting.
        service.stopSelfResult(cast.startId);
        if (service instanceof RemoteControlsServiceInterface remoteControls) {
            // The app can still be bound to the service.
            remoteControls.patch_setNotificationService(service);
        }
    }

    /**
     * Injection point: start of destroying the remote controls service of the app.
     */
    public static void onServiceDestroyed(Service service) {
        try {
            CastPlayback current = playback;
            if (current != null && current.service == service) {
                playback = null;
                current.closeCast(true);
                CastMenuLounge.onCastEnded();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onServiceDestroyed failure", ex);
        }
    }

    @Override
    public void onDestroy() {
        onServiceDestroyed(this);
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
