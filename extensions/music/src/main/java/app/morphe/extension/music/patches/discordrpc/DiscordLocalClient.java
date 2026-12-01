/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Based on the local Binder RPC client from Dyskal/morphe-yt-music-discord-rpc.
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.discordrpc;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ResolveInfo;
import android.os.IBinder;
import android.os.Process;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Local IPC client that binds to the official Discord Android app's RPC service.
 * All methods must be called on the executor, and all service events are handled there too.
 */
final class DiscordLocalClient {

    interface Listener {
        void onReady();
    }

    private static final String DISCORD_PACKAGE = "com.discord";
    private static final long APPLICATION_ID = 1520675027337609226L;
    private static final long RECONNECT_MIN_DELAY_MS = 1_000;
    private static final long RECONNECT_MAX_DELAY_MS = 60_000;
    private static final int RECONNECT_MAX_DOUBLINGS = 6;
    private static final long HANDSHAKE_TIMEOUT_MS = 20_000;

    private final ScheduledExecutorService executor;
    private final Listener listener;

    @Nullable
    private Session session;
    private boolean ready;
    private boolean unavailable;
    private int failedConnects;
    @Nullable
    private ScheduledFuture<?> reconnect;
    @Nullable
    private ScheduledFuture<?> handshakeWatchdog;

    DiscordLocalClient(ScheduledExecutorService executor, Listener listener) {
        this.executor = executor;
        this.listener = listener;
    }

    boolean isReady() {
        return ready;
    }

    void connect() {
        if (unavailable || session != null || reconnect != null) return;

        Context context = Utils.getContext();
        if (context == null) return;

        try {
            Intent intent = new Intent(DiscordLocalBinder.SERVICE).setPackage(DISCORD_PACKAGE);
            ResolveInfo resolved = context.getPackageManager().resolveService(intent, 0);
            if (resolved == null || resolved.serviceInfo == null || !resolved.serviceInfo.exported
                    || !DISCORD_PACKAGE.equals(resolved.serviceInfo.packageName)) {
                Logger.printDebug(() -> "Official Discord app local RPC service not found");
                unavailable = true;
                return;
            }

            intent.setComponent(new ComponentName(resolved.serviceInfo.packageName, resolved.serviceInfo.name));
            Session next = new Session(context, resolved.serviceInfo.applicationInfo.uid);
            session = next;
            next.bound = context.bindService(intent, next, Context.BIND_AUTO_CREATE);
            if (!next.bound) {
                handleFailure(next, "Discord local service binding failed");
                return;
            }
            handshakeWatchdog = executor.schedule(
                    () -> handleFailure(next, "Discord local handshake timed out"),
                    HANDSHAKE_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Discord local RPC unavailable", ex);
            unavailable = true;
        }
    }

    void disconnect() {
        cancelReconnect();
        failedConnects = 0;
        unavailable = false;
        stopSession(true);
    }

    boolean send(@Nullable JSONObject activity) {
        Session current = session;
        if (!ready || current == null || current.connection == null) return false;
        try {
            String frame = DiscordPresence.frame(activity, Process.myPid(), UUID.randomUUID().toString());
            DiscordLocalBinder.sendFrame(current.connection, frame);
            return true;
        } catch (Exception ex) {
            Logger.printDebug(() -> "Discord local send failed", ex);
            handleFailure(current, "Discord local send failed");
            return false;
        }
    }

    private void handleFrame(Session source, @Nullable String text) {
        if (session != source || text == null) return;
        try {
            if (text.length() > 1_048_576) {
                throw new IllegalArgumentException("Oversized RPC frame");
            }
            JSONObject frame = new JSONObject(text);
            String evt = frame.optString("evt");
            if ("ERROR".equals(evt)) {
                int code = frame.optJSONObject("data") == null
                        ? 0
                        : frame.getJSONObject("data").optInt("code");
                Logger.printDebug(() -> "Discord local RPC error: " + code);
                stopSession(false);
                cancelReconnect();
                unavailable = true;
            } else if ("READY".equals(evt)) {
                if (ready) return;
                ready = true;
                failedConnects = 0;
                cancelWatchdog();
                Logger.printDebug(() -> "Discord local RPC ready");
                listener.onReady();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "Invalid Discord local RPC frame", ex);
            handleFailure(source, "Invalid Discord local RPC frame");
        }
    }

    private void handleFailure(Session source, String reason) {
        if (session != source) return;
        Logger.printDebug(() -> reason);
        stopSession(false);
        int doublings = Math.min(failedConnects++, RECONNECT_MAX_DOUBLINGS);
        long delayMs = Math.min(RECONNECT_MIN_DELAY_MS << doublings, RECONNECT_MAX_DELAY_MS);
        cancelReconnect();
        reconnect = executor.schedule(() -> {
            reconnect = null;
            connect();
        }, delayMs, TimeUnit.MILLISECONDS);
    }

    private void stopSession(boolean clearPresence) {
        Session previous = session;
        session = null;
        ready = false;
        cancelWatchdog();
        if (previous == null) return;

        if (previous.connection != null) {
            if (clearPresence) {
                try {
                    String clearFrame = DiscordPresence.frame(null, Process.myPid(), UUID.randomUUID().toString());
                    DiscordLocalBinder.sendFrame(previous.connection, clearFrame);
                } catch (Exception ignored) {
                }
            }
            try {
                DiscordLocalBinder.disconnect(previous.connection);
            } catch (Exception ignored) {
            }
            try {
                previous.connection.unlinkToDeath(previous.deathRecipient, 0);
            } catch (NoSuchElementException ignored) {
            }
        }

        if (previous.bound) {
            try {
                previous.context.unbindService(previous);
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private void cancelWatchdog() {
        if (handshakeWatchdog != null) {
            handshakeWatchdog.cancel(false);
            handshakeWatchdog = null;
        }
    }

    private void cancelReconnect() {
        if (reconnect != null) {
            reconnect.cancel(false);
            reconnect = null;
        }
    }

    private final class Session implements ServiceConnection {
        final Context context;
        final DiscordLocalBinder.Callback callback;
        final IBinder.DeathRecipient deathRecipient =
                () -> executor.execute(() -> handleFailure(this, "Discord local connection died"));
        @Nullable
        IBinder connection;
        boolean bound;

        Session(Context context, int uid) {
            this.context = context;
            this.callback = new DiscordLocalBinder.Callback(uid) {
                @Override
                void onFrame(@Nullable String frame) {
                    executor.execute(() -> handleFrame(Session.this, frame));
                }

                @Override
                void onClosed(int code) {
                    executor.execute(() -> handleFailure(Session.this, "Discord local connection closed (" + code + ")"));
                }
            };
        }

        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            executor.execute(() -> {
                if (session != this) return;
                try {
                    connection = DiscordLocalBinder.connect(service, APPLICATION_ID, callback);
                    if (connection == null) {
                        handleFailure(this, "Discord local handshake rejected");
                        return;
                    }
                    connection.linkToDeath(deathRecipient, 0);
                } catch (Exception ex) {
                    Logger.printDebug(() -> "Discord local handshake failed", ex);
                    handleFailure(this, "Discord local handshake failed");
                }
            });
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            executor.execute(() -> handleFailure(this, "Discord app disconnected"));
        }

        @Override
        public void onBindingDied(ComponentName name) {
            executor.execute(() -> handleFailure(this, "Discord local service binding died"));
        }

        @Override
        public void onNullBinding(ComponentName name) {
            executor.execute(() -> handleFailure(this, "Discord local service returned no connection"));
        }
    }
}
