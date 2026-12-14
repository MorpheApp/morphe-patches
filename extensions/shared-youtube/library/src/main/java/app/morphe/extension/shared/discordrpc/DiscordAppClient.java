/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5671
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.discordrpc;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.os.IBinder;
import android.os.Process;
import android.os.RemoteException;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.UUID;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Shows the presence through the Discord app on this device. This needs no login,
 * the Discord app shows the presence on the account it is logged in to.
 * <p>
 * The frames are the SET_ACTIVITY command of the Discord RPC:
 * https://docs.discord.com/developers/topics/rpc
 * <p>
 * All methods must be called on the executor, and all events of the Discord app are handled there too.
 */
final class DiscordAppClient {

    interface Listener {
        /**
         * The connection is ready for activity updates.
         */
        void onReady();

        /**
         * The Discord app refused to show the presence, such as when it is logged out,
         * or it is no longer installed.
         */
        void onRefused();
    }

    private static final String DISCORD_PACKAGE = "com.discord";

    private static final long RECONNECT_MIN_DELAY_MS = 1_000;
    private static final long RECONNECT_MAX_DELAY_MS = 60_000;
    private static final int RECONNECT_MAX_DOUBLINGS = 6;
    /**
     * The Discord app may need to start first, which can take a while on slow devices.
     */
    private static final long READY_TIMEOUT_MS = 20_000;

    @Nullable
    private static volatile ServiceInfo rpcService;
    private static volatile boolean rpcServiceLookedUp;

    private final ScheduledExecutorService executor;
    private final Listener listener;

    /**
     * Current binding, connected or still connecting.
     */
    @Nullable
    private Binding binding;
    private boolean ready;
    /**
     * The Discord app refused the connection, so connecting again can not succeed until {@link #disconnect()}.
     */
    private boolean refused;
    private int failedConnects;
    @Nullable
    private ScheduledFuture<?> reconnect;
    @Nullable
    private ScheduledFuture<?> readyTimeout;

    DiscordAppClient(ScheduledExecutorService executor, Listener listener) {
        this.executor = executor;
        this.listener = listener;
    }

    /**
     * The RPC service of the Discord app, looked up once since the Discord app
     * is rarely installed or removed while this app runs. Looked up again if binding fails.
     *
     * @return The service, or null if the Discord app is not installed or too old.
     */
    @Nullable
    private static ServiceInfo getRpcService() {
        if (!rpcServiceLookedUp) {
            ServiceInfo service = null;
            try {
                ResolveInfo info = Utils.getContext().getPackageManager().resolveService(
                        new Intent(DiscordAppIpc.SERVICE_DESCRIPTOR).setPackage(DISCORD_PACKAGE), 0);
                if (info != null && info.serviceInfo != null && info.serviceInfo.exported) {
                    service = info.serviceInfo;
                }
            } catch (Exception ex) {
                Logger.printException(() -> "Could not look up the Discord app", ex);
            }
            rpcService = service;
            rpcServiceLookedUp = true;
            final boolean found = service != null;
            Logger.printDebug(() -> "Discord app RPC service found: " + found);
        }
        return rpcService;
    }

    static boolean isDiscordAppInstalled() {
        return getRpcService() != null;
    }

    /**
     * @return If the Discord app can show the presence, as far as known.
     */
    boolean isUsable() {
        return !refused && isDiscordAppInstalled();
    }

    boolean isReady() {
        return ready;
    }

    /**
     * @return If connected, connecting or waiting to reconnect.
     */
    boolean isConnected() {
        return binding != null || reconnect != null;
    }

    /**
     * Connects if not already connected, connecting or waiting to reconnect.
     */
    void connect() {
        if (!isUsable() || binding != null || reconnect != null) return;

        ServiceInfo service = getRpcService();
        if (service == null) return;
        Binding newBinding = new Binding(service.applicationInfo.uid);
        binding = newBinding;
        if (!newBinding.bind(new ComponentName(service.packageName, service.name))) {
            // The Discord app may have been uninstalled, so it is looked up again.
            rpcServiceLookedUp = false;
            if (!isDiscordAppInstalled()) {
                Logger.printDebug(() -> "Discord app RPC service is gone");
                unbind();
                listener.onRefused();
                return;
            }
            onConnectionLost(newBinding, "binding failed");
            return;
        }
        readyTimeout = executor.schedule(() -> onConnectionLost(newBinding, "not ready in time"),
                READY_TIMEOUT_MS, TimeUnit.MILLISECONDS);
    }

    /**
     * Removes the presence and ends the connection.
     */
    void disconnect() {
        cancelReconnect();
        failedConnects = 0;
        refused = false;
        Binding current = binding;
        if (current != null && ready && current.connection != null) {
            try {
                DiscordAppIpc.send(current.connection, setActivityFrame(null));
            } catch (RemoteException | JSONException ex) {
                Logger.printInfo(() -> "Could not remove the activity from the Discord app", ex);
            }
        }
        unbind();
    }

    /**
     * @param activity The activity, or null to remove the track from the profile.
     * @return If the activity was sent. False if the connection is not ready.
     */
    boolean send(@Nullable JSONObject activity) {
        Binding current = binding;
        if (!ready || current == null || current.connection == null) return false;
        try {
            DiscordAppIpc.send(current.connection, setActivityFrame(activity));
            return true;
        } catch (RemoteException | JSONException ex) {
            Logger.printInfo(() -> "Could not send the activity to the Discord app", ex);
            onConnectionLost(current, "send failed");
            return false;
        }
    }

    private static String setActivityFrame(@Nullable JSONObject activity) throws JSONException {
        JSONObject arguments = new JSONObject()
                .put("pid", Process.myPid())
                .put("activity", activity == null ? JSONObject.NULL : activity);
        return new JSONObject()
                .put("cmd", "SET_ACTIVITY")
                .put("args", arguments)
                .put("nonce", UUID.randomUUID().toString())
                .toString();
    }

    private void onMessage(Binding source, String text) {
        if (binding != source) return;
        try {
            JSONObject message = new JSONObject(text);
            switch (message.optString("evt")) {
                case "READY":
                    if (ready) return;
                    Logger.printDebug(() -> "Discord app RPC ready");
                    ready = true;
                    failedConnects = 0;
                    cancelReadyTimeout();
                    listener.onReady();
                    break;
                case "ERROR":
                    Logger.printInfo(() -> "Discord app refused the RPC connection: " + message.opt("data"));
                    cancelReconnect();
                    unbind();
                    refused = true;
                    listener.onRefused();
                    break;
                default:
                    // Answers to the activity updates.
                    break;
            }
        } catch (JSONException ex) {
            Logger.printException(() -> "Could not read the Discord app RPC message", ex);
        }
    }

    private void onConnectionLost(Binding source, String reason) {
        if (binding != source) return;
        Logger.printDebug(() -> "Discord app RPC connection lost: " + reason);
        unbind();
        final int doublings = Math.min(failedConnects++, RECONNECT_MAX_DOUBLINGS);
        scheduleReconnect(Math.min(RECONNECT_MIN_DELAY_MS << doublings, RECONNECT_MAX_DELAY_MS));
    }

    private void scheduleReconnect(long delayMs) {
        cancelReconnect();
        reconnect = executor.schedule(() -> {
            reconnect = null;
            connect();
        }, delayMs, TimeUnit.MILLISECONDS);
    }

    /**
     * Closes the connection and unbinds, without removing the activity.
     */
    private void unbind() {
        ready = false;
        cancelReadyTimeout();
        Binding previous = binding;
        binding = null;
        if (previous != null) {
            previous.unbind();
        }
    }

    private void cancelReadyTimeout() {
        if (readyTimeout != null) {
            readyTimeout.cancel(false);
            readyTimeout = null;
        }
    }

    private void cancelReconnect() {
        if (reconnect != null) {
            reconnect.cancel(false);
            reconnect = null;
        }
    }

    /**
     * One binding of the RPC service with its connection. Events of a previous binding are ignored.
     * The service events arrive on the main thread and the callback events on a Binder thread,
     * and both are handled on the executor.
     */
    private final class Binding implements ServiceConnection {
        private final Context context = Utils.getContext();
        private final DiscordAppIpc.Callback callback;
        private boolean bound;
        @Nullable
        IBinder connection;

        Binding(int discordUid) {
            callback = new DiscordAppIpc.Callback(discordUid) {
                @Override
                void onMessage(@Nullable String frame) {
                    if (frame != null) {
                        executor.execute(() -> DiscordAppClient.this.onMessage(Binding.this, frame));
                    }
                }

                @Override
                void onClosed(int code, @Nullable String reason) {
                    executor.execute(() -> onConnectionLost(Binding.this,
                            "closed with code " + code + ": " + reason));
                }
            };
        }

        boolean bind(ComponentName component) {
            try {
                // The service only returns its binder for the intent with its action.
                Intent intent = new Intent(DiscordAppIpc.SERVICE_DESCRIPTOR).setComponent(component);
                bound = context.bindService(intent, this, Context.BIND_AUTO_CREATE);
            } catch (SecurityException ex) {
                Logger.printInfo(() -> "Not allowed to bind the Discord app RPC service", ex);
            }
            return bound;
        }

        void unbind() {
            IBinder current = connection;
            connection = null;
            if (current != null) {
                try {
                    DiscordAppIpc.close(current);
                } catch (RemoteException ex) {
                    // The Discord app may already be gone.
                    Logger.printInfo(() -> "Could not close the Discord app RPC connection", ex);
                }
            }
            if (bound) {
                bound = false;
                context.unbindService(this);
            }
        }

        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            executor.execute(() -> {
                if (binding != this) return;
                try {
                    connection = DiscordAppIpc.openConnection(service,
                            Long.parseLong(DiscordApi.APPLICATION_ID), callback);
                } catch (RemoteException ex) {
                    Logger.printInfo(() -> "Could not open the Discord app RPC connection", ex);
                }
                if (connection == null) {
                    onConnectionLost(this, "no connection");
                }
                // Otherwise the Discord app answers with READY or ERROR.
            });
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            executor.execute(() -> onConnectionLost(this, "service disconnected"));
        }

        @Override
        public void onBindingDied(ComponentName name) {
            executor.execute(() -> onConnectionLost(this, "binding died"));
        }

        @Override
        public void onNullBinding(ComponentName name) {
            executor.execute(() -> onConnectionLost(this, "no service binder"));
        }
    }
}
