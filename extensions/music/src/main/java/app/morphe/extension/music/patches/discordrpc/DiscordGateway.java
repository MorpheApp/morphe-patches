/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.discordrpc;

import org.json.JSONObject;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import app.morphe.extension.shared.Logger;

/**
 * Discord Gateway v10 WebSocket client, modeled after Metrolist's DiscordGateway
 * and DiscordReconnectStrategy.
 */
public final class DiscordGateway {
    private static final String DEFAULT_GATEWAY_URL = "wss://gateway.discord.gg/?v=10&encoding=json";
    private static final long DEFAULT_HEARTBEAT_MS = 41250L;

    private static final int OP_DISPATCH = 0;
    private static final int OP_HEARTBEAT = 1;
    private static final int OP_IDENTIFY = 2;
    private static final int OP_RESUME = 6;
    private static final int OP_RECONNECT = 7;
    private static final int OP_INVALID_SESSION = 9;
    private static final int OP_HELLO = 10;
    private static final int OP_HEARTBEAT_ACK = 11;

    public interface Callback {
        void onReady();
        void onFatalAuthError(int code);
        void onDisconnected();
    }

    public interface TokenProvider {
        String getToken();
        boolean isConnectionAllowed();
    }

    private final String appId;
    private final TokenProvider tokenProvider;
    private final Callback callback;

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    private final AtomicLong generation = new AtomicLong(0L);

    private volatile DiscordWebSocket socket;
    private volatile Thread connectionThread;
    private volatile ScheduledFuture<?> heartbeatFuture;
    private volatile ScheduledFuture<?> reconnectFuture;

    private volatile String gatewayUrl = DEFAULT_GATEWAY_URL;
    private volatile String sessionId;
    private volatile int currentSeq;
    private volatile long lastAckAtMs;
    private volatile boolean ready;
    private volatile int reconnectAttempt;

    public DiscordGateway(String appId, TokenProvider tokenProvider, Callback callback) {
        this.appId = appId;
        this.tokenProvider = tokenProvider;
        this.callback = callback;
    }

    public boolean isReady() {
        DiscordWebSocket ws = this.socket;
        return ready && ws != null && ws.isOpen();
    }

    public synchronized void connect() {
        if (!tokenProvider.isConnectionAllowed()) return;
        if (socket != null && socket.isOpen()) return;

        long gen = generation.incrementAndGet();
        cancelFutures();
        ready = false;

        final String url = gatewayUrl;
        final boolean shouldResume = sessionId != null && currentSeq > 0;

        connectionThread = new Thread(() -> runConnection(gen, url, shouldResume), "Morphe-DiscordGW");
        connectionThread.setDaemon(true);
        connectionThread.start();
    }

    public synchronized void disconnect(String finalPresenceFrame) {
        generation.incrementAndGet();
        cancelFutures();
        ready = false;
        DiscordWebSocket ws = this.socket;
        this.socket = null;
        if (ws != null) {
            if (finalPresenceFrame != null && ws.isOpen()) {
                ws.sendText(finalPresenceFrame);
            }
            ws.close(1000, "disconnect");
        }
    }

    public synchronized void resetSession() {
        sessionId = null;
        currentSeq = 0;
        reconnectAttempt = 0;
        gatewayUrl = DEFAULT_GATEWAY_URL;
    }

    public boolean sendFrame(String json) {
        DiscordWebSocket ws = this.socket;
        if (ws == null || !ws.isOpen() || !tokenProvider.isConnectionAllowed()) {
            return false;
        }
        return ws.sendText(json);
    }

    private void runConnection(long gen, String url, boolean resumeSession) {
        DiscordWebSocket ws = new DiscordWebSocket(url, DiscordSuperProperties.USER_AGENT, new DiscordWebSocket.Listener() {
            @Override
            public void onOpen() {
                if (generation.get() != gen) return;
                lastAckAtMs = System.currentTimeMillis();
                Logger.printDebug(() -> "DiscordGateway connected to " + url);
            }

            @Override
            public void onTextMessage(String text) {
                if (generation.get() != gen) return;
                handleFrame(text, gen, resumeSession);
            }

            @Override
            public void onClose(int code, String reason) {
                handleClose(code, gen);
            }

            @Override
            public void onError(Throwable error) {
                Logger.printDebug(() -> "DiscordGateway error: " + error.getMessage());
            }
        });

        this.socket = ws;
        ws.connectAndListen();
    }

    private void handleFrame(String text, long gen, boolean resumeSession) {
        try {
            JSONObject root = new JSONObject(text);
            int op = root.optInt("op", -1);
            String t = root.isNull("t") ? null : root.optString("t", null);
            int s = root.optInt("s", 0);
            if (s > 0) currentSeq = s;

            switch (op) {
                case OP_HELLO: {
                    JSONObject d = root.optJSONObject("d");
                    long interval = d != null ? d.optLong("heartbeat_interval", DEFAULT_HEARTBEAT_MS) : DEFAULT_HEARTBEAT_MS;
                    startHeartbeat(interval, gen);
                    String token = tokenProvider.getToken();
                    if (token == null || token.isBlank()) {
                        disconnect(null);
                        return;
                    }
                    if (resumeSession && sessionId != null && currentSeq > 0) {
                        sendResume(token, sessionId, currentSeq);
                    } else {
                        sendIdentify(token);
                    }
                    break;
                }
                case OP_HEARTBEAT_ACK:
                    lastAckAtMs = System.currentTimeMillis();
                    break;
                case OP_HEARTBEAT:
                    sendHeartbeat();
                    break;
                case OP_DISPATCH:
                    if ("READY".equals(t)) {
                        JSONObject d = root.optJSONObject("d");
                        if (d != null) {
                            sessionId = d.optString("session_id", sessionId);
                            String resumeUrl = d.optString("resume_gateway_url", "");
                            if (!resumeUrl.isBlank()) {
                                gatewayUrl = resumeUrl + (resumeUrl.contains("?") ? "&" : "?") + "v=10&encoding=json";
                            }
                        }
                        reconnectAttempt = 0;
                        ready = true;
                        callback.onReady();
                    } else if ("RESUMED".equals(t)) {
                        reconnectAttempt = 0;
                        ready = true;
                        callback.onReady();
                    }
                    break;
                case OP_INVALID_SESSION: {
                    boolean resumable = root.optBoolean("d", false);
                    Logger.printDebug(() -> "DiscordGateway INVALID_SESSION resumable=" + resumable);
                    if (!resumable) {
                        resetSession();
                    }
                    closeCurrentForReconnect(4000, "invalid session");
                    break;
                }
                case OP_RECONNECT:
                    Logger.printDebug(() -> "DiscordGateway RECONNECT requested");
                    closeCurrentForReconnect(4000, "reconnect");
                    break;
                default:
                    break;
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "DiscordGateway handleFrame error: " + ex.getMessage());
        }
    }

    private void sendIdentify(String token) {
        try {
            JSONObject d = new JSONObject();
            d.put("token", token);
            d.put("intents", 0);
            d.put("properties", DiscordSuperProperties.buildIdentifyProperties(appId));
            d.put("compress", false);

            JSONObject root = new JSONObject();
            root.put("op", OP_IDENTIFY);
            root.put("d", d);
            sendFrame(root.toString());
        } catch (Exception ex) {
            Logger.printException(() -> "DiscordGateway sendIdentify failed", ex);
        }
    }

    private void sendResume(String token, String sid, int seq) {
        try {
            JSONObject d = new JSONObject();
            d.put("token", token);
            d.put("session_id", sid);
            d.put("seq", seq);

            JSONObject root = new JSONObject();
            root.put("op", OP_RESUME);
            root.put("d", d);
            sendFrame(root.toString());
        } catch (Exception ex) {
            Logger.printException(() -> "DiscordGateway sendResume failed", ex);
        }
    }

    private void sendHeartbeat() {
        try {
            JSONObject root = new JSONObject();
            root.put("op", OP_HEARTBEAT);
            root.put("d", currentSeq > 0 ? currentSeq : JSONObject.NULL);
            sendFrame(root.toString());
        } catch (Exception ex) {
            Logger.printDebug(() -> "DiscordGateway sendHeartbeat failed: " + ex.getMessage());
        }
    }

    private void startHeartbeat(long intervalMs, long gen) {
        cancelHeartbeat();
        long jitteredMs = Math.max(5000L, (long) (intervalMs * 0.9));
        lastAckAtMs = System.currentTimeMillis();
        heartbeatFuture = scheduler.scheduleAtFixedRate(() -> {
            if (generation.get() != gen) return;
            DiscordWebSocket ws = this.socket;
            if (ws == null || !ws.isOpen()) return;
            if (System.currentTimeMillis() - lastAckAtMs > intervalMs + 15000L) {
                Logger.printDebug(() -> "DiscordGateway heartbeat timeout");
                closeCurrentForReconnect(4000, "heartbeat timeout");
                return;
            }
            sendHeartbeat();
        }, jitteredMs, jitteredMs, TimeUnit.MILLISECONDS);
    }

    private void closeCurrentForReconnect(int code, String reason) {
        DiscordWebSocket ws = this.socket;
        if (ws != null) {
            ws.close(code, reason);
        }
    }

    private synchronized void handleClose(int code, long gen) {
        if (generation.get() != gen) return;
        cancelHeartbeat();
        ready = false;
        this.socket = null;
        callback.onDisconnected();

        if (!tokenProvider.isConnectionAllowed()) return;

        // Fatal close codes per Discord API & Metrolist's DiscordReconnectStrategy.
        if (code == 4004 || (code >= 4010 && code <= 4014)) {
            resetSession();
            callback.onFatalAuthError(code);
            return;
        }

        if (code != 4000) {
            // Re-identify on non-resumable close codes.
            sessionId = null;
            currentSeq = 0;
        }

        reconnectAttempt = Math.min(7, reconnectAttempt + 1);
        long delayMs = (code == 4008)
                ? 60_000L
                : Math.min(64_000L, 1_000L * (1L << (reconnectAttempt - 1)));

        reconnectFuture = scheduler.schedule(() -> {
            if (generation.get() == gen && tokenProvider.isConnectionAllowed()) {
                connect();
            }
        }, delayMs, TimeUnit.MILLISECONDS);
    }

    private void cancelHeartbeat() {
        ScheduledFuture<?> hf = this.heartbeatFuture;
        this.heartbeatFuture = null;
        if (hf != null) hf.cancel(false);
    }

    private void cancelFutures() {
        cancelHeartbeat();
        ScheduledFuture<?> rf = this.reconnectFuture;
        this.reconnectFuture = null;
        if (rf != null) rf.cancel(false);
    }
}
