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

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.cast.CastDeviceFinder;

/**
 * Hosts playback in the dedicated service, or in the app's remote controls service when a
 * root mount leaves Android with the original manifest. Service callbacks run on the main thread.
 */
public final class CastAdFreeService extends Service {
    /**
     * Added to the app's remote playback controls service. While we own its notification,
     * the app's notification controller must not demote or stop the service.
     */
    public interface RemoteHost {
        void patch_setRemoteService(@Nullable Service service);
    }

    static final int NOT_HANDLED = -1;

    static final String ACTION_START = "app.morphe.youtube.cast.START";
    static final String ACTION_PLAY = "app.morphe.youtube.cast.PLAY";
    static final String ACTION_PAUSE = "app.morphe.youtube.cast.PAUSE";
    static final String ACTION_STOP = "app.morphe.youtube.cast.STOP";

    static final String EXTRA_VIDEO_ID = "video_id";
    static final String EXTRA_DEVICE_NAME = "device_name";
    static final String EXTRA_DEVICE_ADDRESS = "device_address";
    static final String EXTRA_DEVICE_PORT = "device_port";
    static final String EXTRA_START_SECONDS = "start_seconds";

    @Nullable
    private static volatile CastPlayback playback;

    // A disconnect can arrive before Android dispatches the start to either service.
    @Nullable
    private static ComponentName pendingStart;

    @Nullable
    static CastPlayback current() {
        return playback;
    }

    /**
     * Replaced by the patch only when the service hooks have been installed.
     */
    @Nullable
    private static Class<? extends Service> remoteServiceClass() {
        return null;
    }

    static void start(Context context, CastDeviceFinder.CastDevice device, String videoId, double startSeconds) {
        try {
            Intent intent = new Intent(context, CastAdFreeService.class);
            @Nullable Class<? extends Service> remote = remoteServiceClass();
            if (remote != null && context.getPackageManager().resolveService(intent, 0) == null) {
                intent.setClass(context, remote);
                Logger.printDebug(() -> "Casting with the app's remote playback service");
            }
            intent.setAction(ACTION_START)
                    .putExtra(EXTRA_VIDEO_ID, videoId)
                    .putExtra(EXTRA_DEVICE_NAME, device.name())
                    .putExtra(EXTRA_DEVICE_ADDRESS, device.host().getAddress())
                    .putExtra(EXTRA_DEVICE_PORT, device.port())
                    .putExtra(EXTRA_START_SECONDS, startSeconds);
            pendingStart = context.startForegroundService(intent);
            if (pendingStart != null) {
                return;
            }
            Logger.printException(() -> "Cast service not registered: " + intent.getComponent());
        } catch (RuntimeException ex) {
            Logger.printException(() -> "Could not start cast service", ex);
        }
        // The lounge has already told the player that it is buffering.
        CastMenuLounge.onCastEnded();
        Utils.showToastLong(str("morphe_cast_ad_free_failed", device.name()));
    }

    static void stop() {
        if (pendingStart != null) {
            // Deliver STOP after START, to the same component, even if the service is still starting.
            try {
                Intent stop = new Intent(ACTION_STOP).setComponent(pendingStart);
                if (Utils.getContext().startService(stop) != null) {
                    return;
                }
            } catch (RuntimeException ex) {
                Logger.printException(() -> "Could not queue cast stop", ex);
            }
        }
        CastPlayback current = playback;
        if (current != null) {
            current.stopCast(true);
        }
    }

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        return handleCommand(this, intent, startId);
    }

    /** Injection point. Leave all of the app's own commands to the original service. */
    @SuppressWarnings("unused")
    public static int onRemoteStartCommand(Service service, @Nullable Intent intent, int flags, int startId) {
        if (!isCastAction(intent == null ? null : intent.getAction())) {
            return NOT_HANDLED;
        }
        return handleCommand(service, intent, startId);
    }

    static boolean isCastAction(@Nullable String action) {
        return ACTION_START.equals(action) || ACTION_PLAY.equals(action)
                || ACTION_PAUSE.equals(action) || ACTION_STOP.equals(action);
    }

    private static int handleCommand(Service host, @Nullable Intent intent, int startId) {
        String action = intent == null ? null : intent.getAction();
        CastPlayback current = playback;
        if (ACTION_START.equals(action)) {
            pendingStart = null;
        }
        if (current == null && !ACTION_START.equals(action)) {
            // A stale notification action must not take over a stock service.
            host.stopSelfResult(startId);
            return START_NOT_STICKY;
        }
        final boolean starting = current == null;
        if (starting) {
            current = new CastPlayback(host);
            playback = current;
        }
        current.startId = startId;
        try {
            if (starting && host instanceof RemoteHost remote) {
                remote.patch_setRemoteService(null);
            }
            if (ACTION_START.equals(action)) {
                current.startCast(intent);
            } else if (ACTION_PLAY.equals(action) || ACTION_PAUSE.equals(action)) {
                current.setPaused(ACTION_PAUSE.equals(action));
            } else {
                current.stopCast(true);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onStartCommand failure", ex);
            current.stopCast(false);
        }
        return START_NOT_STICKY;
    }

    static void finish(CastPlayback current, boolean stopReceiverApp, boolean destroying) {
        if (current != playback) {
            return;
        }
        playback = null;
        try {
            current.closeCast(stopReceiverApp);
        } finally {
            CastMenuLounge.onCastEnded();
            if (!destroying) {
                Service host = current.host;
                host.stopForeground(STOP_FOREGROUND_REMOVE);
                host.stopSelfResult(current.startId);
                // YouTube can still be bound to the service after our started lifetime ends.
                if (host instanceof RemoteHost remote) {
                    remote.patch_setRemoteService(host);
                }
            }
        }
    }

    /** Injection point. A regular remote session can also destroy this service. */
    public static void onRemoteDestroy(Service service) {
        CastPlayback current = playback;
        if (current != null && current.host == service) {
            finish(current, true, true);
        }
    }

    @Override
    public void onDestroy() {
        onRemoteDestroy(this);
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
