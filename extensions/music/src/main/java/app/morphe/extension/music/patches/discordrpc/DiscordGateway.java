/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.discordrpc;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.shared.Logger;

/**
 * Connection to the Discord gateway (API v10, JSON encoding), authorized with the OAuth access token.
 * <p>
 * All methods must be called on the executor, and all socket events are handled there too.
 */
final class DiscordGateway {

    interface Listener {
        /**
         * The session is ready for presence updates, after a new session or a resumed one.
         */
        void onReady();

        /**
         * Discord refused the token, such as after it expired.
         * The gateway does not connect again until it gets another token.
         */
        void onAuthenticationFailed();

        /**
         * The user changed their status in Discord.
         */
        void onStatusChanged();
    }

    private static final String DEFAULT_STATUS = "online";

    private static final String GATEWAY_URL = "wss://gateway.discord.gg";
    private static final String GATEWAY_QUERY = "/?v=10&encoding=json";

    private static final int OPCODE_DISPATCH = 0;
    private static final int OPCODE_HEARTBEAT = 1;
    private static final int OPCODE_IDENTIFY = 2;
    private static final int OPCODE_RESUME = 6;
    private static final int OPCODE_RECONNECT = 7;
    private static final int OPCODE_INVALID_SESSION = 9;
    private static final int OPCODE_HELLO = 10;
    private static final int OPCODE_HEARTBEAT_ACK = 11;

    /**
     * Any close code other than 1000 and 1001 keeps the session, so it can be resumed.
     */
    private static final int CLOSE_KEEP_SESSION = 4000;
    private static final int CLOSE_AUTHENTICATION_FAILED = 4004;
    private static final int CLOSE_INVALID_SEQUENCE = 4007;
    private static final int CLOSE_SESSION_TIMED_OUT = 4009;
    private static final int CLOSE_FATAL_FIRST = 4010;
    private static final int CLOSE_FATAL_LAST = 4014;

    private static final long RECONNECT_MIN_DELAY_MS = 1_000;
    private static final long RECONNECT_MAX_DELAY_MS = 60_000;
    private static final int RECONNECT_MAX_DOUBLINGS = 6;
    private static final long INVALID_SESSION_DELAY_MS = 2_000;

    private final ScheduledExecutorService executor;
    private final Listener listener;

    /**
     * Current connection, open or still connecting.
     */
    @Nullable
    private DiscordWebSocket socket;
    private boolean ready;
    /**
     * Authorization of the access token, such as "Bearer abc".
     */
    @Nullable
    private String token;

    @Nullable
    private String sessionId;
    @Nullable
    private String resumeUrl;
    private int sequence;
    /**
     * Status the user chose in Discord, which the presence updates keep.
     */
    private String status = DEFAULT_STATUS;

    @Nullable
    private ScheduledFuture<?> heartbeat;
    private boolean heartbeatAcknowledged;
    @Nullable
    private ScheduledFuture<?> reconnect;
    private int failedConnects;
    /**
     * Discord refused the token, so connecting again can not succeed until the token changes.
     */
    private boolean refused;

    DiscordGateway(ScheduledExecutorService executor, Listener listener) {
        this.executor = executor;
        this.listener = listener;
    }

    boolean isReady() {
        return ready;
    }

    /**
     * @return Status the user chose in Discord, such as "dnd". "online" if not known.
     */
    String getStatus() {
        return status;
    }

    /**
     * @return If connected, connecting or waiting to reconnect.
     */
    boolean isConnected() {
        return socket != null || reconnect != null;
    }

    /**
     * Connects if not already connected, connecting or waiting to reconnect.
     */
    void connect(String token) {
        if (!token.equals(this.token)) {
            disconnect();
            this.token = token;
        }
        if (refused || socket != null || reconnect != null) return;

        boolean resume = sessionId != null && resumeUrl != null;
        String url = (resume ? resumeUrl : GATEWAY_URL) + GATEWAY_QUERY;
        DiscordWebSocket newSocket = new DiscordWebSocket(url, DiscordApi.USER_AGENT, new DiscordWebSocket.Listener() {
            @Override
            public void onOpen(DiscordWebSocket source) {
                Logger.printDebug(() -> "Discord gateway connected");
            }

            @Override
            public void onMessage(DiscordWebSocket source, String text) {
                executor.execute(() -> {
                    if (source == socket) handleMessage(text);
                });
            }

            @Override
            public void onClose(DiscordWebSocket source, int code) {
                executor.execute(() -> {
                    if (source == socket) handleConnectionLost(code);
                });
            }
        });
        socket = newSocket;
        newSocket.start();
    }

    /**
     * Ends the connection and the session, which removes the presence of the session.
     */
    void disconnect() {
        cancelReconnect();
        token = null;
        sessionId = null;
        resumeUrl = null;
        sequence = 0;
        status = DEFAULT_STATUS;
        failedConnects = 0;
        refused = false;
        closeSocket(DiscordWebSocket.CLOSE_NORMAL);
    }

    /**
     * @return If the payload was sent. False if the session is not ready.
     */
    boolean send(String payload) {
        DiscordWebSocket current = socket;
        return ready && current != null && current.send(payload);
    }

    private void handleMessage(String text) {
        try {
            JSONObject message = new JSONObject(text);
            if (!message.isNull("s")) {
                sequence = message.getInt("s");
            }

            switch (message.getInt("op")) {
                case OPCODE_HELLO:
                    startHeartbeat(message.getJSONObject("d").getLong("heartbeat_interval"));
                    if (sessionId != null) {
                        sendResume();
                    } else {
                        sendIdentify();
                    }
                    break;
                case OPCODE_HEARTBEAT_ACK:
                    heartbeatAcknowledged = true;
                    break;
                case OPCODE_HEARTBEAT:
                    sendHeartbeat();
                    break;
                case OPCODE_DISPATCH:
                    onDispatch(message.optString("t"), message.optJSONObject("d"));
                    break;
                case OPCODE_RECONNECT:
                    Logger.printDebug(() -> "Discord gateway asked to reconnect");
                    reconnectNow();
                    break;
                case OPCODE_INVALID_SESSION:
                    Logger.printDebug(() -> "Discord gateway session is invalid");
                    if (!message.optBoolean("d")) {
                        sessionId = null;
                        resumeUrl = null;
                    }
                    closeSocket(CLOSE_KEEP_SESSION);
                    scheduleReconnect(INVALID_SESSION_DELAY_MS);
                    break;
                default:
                    break;
            }
        } catch (JSONException ex) {
            Logger.printException(() -> "Could not handle Discord gateway message", ex);
        }
    }

    private void onDispatch(String type, @Nullable JSONObject data) {
        if ("USER_SETTINGS_UPDATE".equals(type)) {
            if (data != null && updateStatus(data)) {
                Logger.printDebug(() -> "Discord status changed to " + status);
                listener.onStatusChanged();
            }
            return;
        }
        if ("READY".equals(type) && data != null) {
            sessionId = optStringOrNull(data, "session_id");
            resumeUrl = optStringOrNull(data, "resume_gateway_url");
            JSONObject userSettings = data.optJSONObject("user_settings");
            if (userSettings != null) {
                updateStatus(userSettings);
            }
        } else if (!"RESUMED".equals(type)) {
            return;
        }

        Logger.printDebug(() -> "Discord gateway session " + type + " with status " + status);
        ready = true;
        failedConnects = 0;
        listener.onReady();
    }

    private void handleConnectionLost(int code) {
        Logger.printDebug(() -> "Discord gateway closed with code " + code);
        socket = null;
        ready = false;
        cancelHeartbeat();

        if (code == CLOSE_AUTHENTICATION_FAILED
                || (code >= CLOSE_FATAL_FIRST && code <= CLOSE_FATAL_LAST)) {
            Logger.printInfo(() -> "Discord gateway refused the connection with code " + code);
            sessionId = null;
            resumeUrl = null;
            refused = true;
            if (code == CLOSE_AUTHENTICATION_FAILED) {
                listener.onAuthenticationFailed();
            }
            return;
        }
        if (code == CLOSE_INVALID_SEQUENCE || code == CLOSE_SESSION_TIMED_OUT) {
            sessionId = null;
            resumeUrl = null;
        }

        int doublings = Math.min(failedConnects++, RECONNECT_MAX_DOUBLINGS);
        scheduleReconnect(Math.min(RECONNECT_MIN_DELAY_MS << doublings, RECONNECT_MAX_DELAY_MS));
    }

    private void reconnectNow() {
        closeSocket(CLOSE_KEEP_SESSION);
        scheduleReconnect(0);
    }

    private void scheduleReconnect(long delayMs) {
        cancelReconnect();
        reconnect = executor.schedule(() -> {
            reconnect = null;
            String currentToken = token;
            if (currentToken != null) connect(currentToken);
        }, delayMs, TimeUnit.MILLISECONDS);
    }

    private void startHeartbeat(long intervalMs) {
        cancelHeartbeat();
        heartbeatAcknowledged = true;
        // The first heartbeat is sent at a random point of the first interval, as the gateway asks.
        long firstDelayMs = (long) (intervalMs * ThreadLocalRandom.current().nextDouble());
        heartbeat = executor.scheduleWithFixedDelay(() -> {
            if (!heartbeatAcknowledged) {
                // No answer to the last heartbeat, so the connection is dead.
                Logger.printDebug(() -> "Discord gateway heartbeat was not acknowledged");
                reconnectNow();
                return;
            }
            heartbeatAcknowledged = false;
            sendHeartbeat();
        }, firstDelayMs, intervalMs, TimeUnit.MILLISECONDS);
    }

    private void sendHeartbeat() {
        sendOpcode(OPCODE_HEARTBEAT, sequence > 0 ? sequence : JSONObject.NULL);
    }

    private void sendIdentify() throws JSONException {
        sendOpcode(OPCODE_IDENTIFY, new JSONObject()
                .put("token", token)
                .put("intents", 0)
                .put("properties", DiscordApi.identifyProperties())
                .put("compress", false));
    }

    private void sendResume() throws JSONException {
        sendOpcode(OPCODE_RESUME, new JSONObject()
                .put("token", token)
                .put("session_id", sessionId)
                .put("seq", sequence));
    }

    private void sendOpcode(int opcode, Object data) {
        DiscordWebSocket current = socket;
        if (current == null) return;
        try {
            current.send(new JSONObject().put("op", opcode).put("d", data).toString());
        } catch (JSONException ex) {
            Logger.printException(() -> "Could not create Discord gateway payload", ex);
        }
    }

    private void closeSocket(int code) {
        ready = false;
        cancelHeartbeat();
        DiscordWebSocket current = socket;
        socket = null;
        if (current != null) {
            current.close(code);
        }
    }

    private void cancelHeartbeat() {
        if (heartbeat != null) {
            heartbeat.cancel(false);
            heartbeat = null;
        }
    }

    private void cancelReconnect() {
        if (reconnect != null) {
            reconnect.cancel(false);
            reconnect = null;
        }
    }

    /**
     * @param userSettings User settings, or the changed user settings of an update.
     * @return If the status changed.
     */
    private boolean updateStatus(JSONObject userSettings) {
        String newStatus = optStringOrNull(userSettings, "status");
        if (newStatus == null || newStatus.equals(status)) return false;
        if (!isPresenceStatus(newStatus)) {
            Logger.printDebug(() -> "Ignoring unknown Discord status: " + newStatus);
            return false;
        }
        status = newStatus;
        return true;
    }

    /**
     * @return If a presence update can set the status. Offline is shown only without sessions.
     */
    private static boolean isPresenceStatus(String status) {
        return switch (status) {
            case "online", "idle", "dnd", "invisible" -> true;
            default -> false;
        };
    }

    @Nullable
    private static String optStringOrNull(JSONObject data, String key) {
        if (data.isNull(key)) {
            return null;
        }
        String value = data.optString(key);
        return value.isEmpty() ? null : value;
    }
}
