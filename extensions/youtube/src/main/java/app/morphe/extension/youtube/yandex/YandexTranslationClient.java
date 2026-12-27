/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.yandex;

import androidx.annotation.GuardedBy;
import androidx.annotation.Nullable;

import com.google.protobuf.MessageLite;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.youtube.yandex.YandexProtocol.Availability;
import app.morphe.extension.youtube.yandex.YandexProtocol.Translation;
import app.morphe.extension.youtube.yandex.YandexProtocol.Video;
import app.morphe.extension.youtube.yandex.YandexTranslation.SessionResponse;
import app.morphe.extension.youtube.yandex.YandexTranslation.StateResponse;
import app.morphe.extension.youtube.yandex.YandexTranslation.TranslateResponse;

/**
 * Sends the requests of {@link YandexProtocol} to Yandex or a proxy server. All methods block the calling thread.
 */
final class YandexTranslationClient {

    /**
     * Has the reason if a proxy server fails.
     */
    private static final String PROXY_STATUS_HEADER = "X-Yandex-Status";

    private static final int CONNECT_TIMEOUT_MILLISECONDS = 15_000;
    private static final int READ_TIMEOUT_MILLISECONDS = 30_000;
    private static final int SESSION_MARGIN_SECONDS = 60;

    static final class ServerException extends IOException {
        final int statusCode;

        ServerException(String path, int statusCode, @Nullable String proxyStatus) {
            super("HTTP " + statusCode + " of " + path + (proxyStatus == null ? "" : " " + proxyStatus));
            this.statusCode = statusCode;
        }
    }

    private record Session(String apiUrl, String deviceId, String secretKey, long expiresAtNanos) {
        boolean isExpired() {
            return System.nanoTime() - expiresAtNanos >= 0;
        }
    }

    private static final Object sessionLock = new Object();
    @GuardedBy("sessionLock")
    @Nullable
    private static Session session;

    private YandexTranslationClient() {
    }

    /**
     * Does not start a translation.
     */
    static Availability getAvailability(Video video, String sourceLanguage, String targetLanguage,
                                        boolean liveVoice) throws IOException {
        return Availability.of(StateResponse.parseFrom(sendSigned("POST", YandexProtocol.STATE_PATH,
                YandexProtocol.stateRequest(video, sourceLanguage, targetLanguage), null)), liveVoice);
    }

    /**
     * Starts a translation, or gets the progress of one that was started.
     * <p>
     * If the server asks for the audio of the video and does not receive it, the translation fails for everybody
     * after some minutes. So the audio must be at hand before the first call.
     *
     * @param accountToken Required for the live voice, otherwise null.
     */
    static Translation translate(Video video, String sourceLanguage, String targetLanguage,
                                 @Nullable String accountToken) throws IOException {
        Translation translation = Translation.of(TranslateResponse.parseFrom(
                sendSigned("POST", YandexProtocol.TRANSLATE_PATH, YandexProtocol.translateRequest(
                        video, sourceLanguage, targetLanguage, accountToken != null), accountToken)));
        Logger.printDebug(() -> "Yandex translation of " + video.id() + ": " + translation.progress()
                + " remaining: " + translation.remainingSeconds() + "s live: " + (accountToken != null)
                + " " + translation.message());
        return translation;
    }

    static void uploadAudio(Video video, String translationId, String fileId,
                            int index, int partCount, byte[] part) throws IOException {
        sendSigned("PUT", YandexProtocol.AUDIO_PATH, YandexProtocol.audioRequest(
                video, translationId, fileId, index, partCount, part), null);
    }

    private static byte[] sendSigned(String method, String path, MessageLite message,
                                     @Nullable String accountToken) throws IOException {
        YandexServer server = YandexServer.selected();
        if (accountToken != null && server.isPublicProxy()) {
            throw new IOException("The server was changed to: " + server);
        }
        byte[] body = message.toByteArray();
        try {
            return send(server, method, path, body, signedHeaders(getSession(server), path, body, accountToken));
        } catch (ServerException ex) {
            if (ex.statusCode != HttpURLConnection.HTTP_FORBIDDEN
                    && ex.statusCode != HttpURLConnection.HTTP_UNAUTHORIZED) {
                throw ex;
            }
            // The server can forget a session before it expires.
            Logger.printDebug(() -> "Replacing the Yandex session", ex);
            forgetSession();
            return send(server, method, path, body, signedHeaders(getSession(server), path, body, accountToken));
        }
    }

    private static Map<String, String> signedHeaders(Session session, String path, byte[] body,
                                                     @Nullable String accountToken) {
        Map<String, String> headers = new LinkedHashMap<>(
                YandexBrowser.signedHeaders(body, path, session.deviceId, session.secretKey));
        if (accountToken != null) {
            headers.put("Authorization", YandexOAuth.authorizationHeader(accountToken));
        }
        return headers;
    }

    private static Session getSession(YandexServer server) throws IOException {
        String apiUrl = server.apiUrl();
        synchronized (sessionLock) {
            // A session is not shared with another server, so its owner cannot connect the requests.
            if (session == null || session.isExpired() || !session.apiUrl.equals(apiUrl)) {
                String deviceId = YandexBrowser.createDeviceId();
                byte[] body = YandexProtocol.sessionRequest(deviceId).toByteArray();
                SessionResponse response = SessionResponse.parseFrom(send(server, "POST",
                        YandexProtocol.SESSION_PATH, body, YandexBrowser.signedHeaders(body)));
                final int lifetime = Math.max(0, response.getLifetimeSeconds() - SESSION_MARGIN_SECONDS);
                session = new Session(apiUrl, deviceId, response.getSecretKey(),
                        System.nanoTime() + TimeUnit.SECONDS.toNanos(lifetime));
            }
            return session;
        }
    }

    static void forgetSession() {
        synchronized (sessionLock) {
            session = null;
        }
    }

    private static byte[] send(YandexServer server, String method, String path, byte[] body,
                               Map<String, String> headers) throws IOException {
        Utils.verifyOffMainThread();
        Map<String, String> yandexHeaders = new LinkedHashMap<>();
        yandexHeaders.put("User-Agent", YandexBrowser.USER_AGENT);
        yandexHeaders.put("Accept", YandexProtocol.PROTOBUF_TYPE);
        yandexHeaders.put("Content-Type", YandexProtocol.PROTOBUF_TYPE);
        yandexHeaders.putAll(headers);

        HttpURLConnection connection = Requester.openConnection(server.apiUrl() + path);
        try {
            connection.setRequestMethod(method);
            connection.setConnectTimeout(CONNECT_TIMEOUT_MILLISECONDS);
            connection.setReadTimeout(READ_TIMEOUT_MILLISECONDS);
            connection.setInstanceFollowRedirects(false);
            if (server == YandexServer.DIRECT) {
                Requester.setHeaders(connection, yandexHeaders);
            } else {
                // The default user agent of Android has the model of the phone.
                connection.setRequestProperty("User-Agent", YandexBrowser.USER_AGENT);
                connection.setRequestProperty("Content-Type", YandexProtocol.PROTOBUF_TYPE);
                connection.setRequestProperty(YandexProtocol.PROXY_HEADERS,
                        YandexProtocol.encodeProxyHeaders(yandexHeaders));
            }
            connection.setDoOutput(true);
            Requester.writeBody(connection, body);

            final int statusCode = connection.getResponseCode();
            if (statusCode != Requester.HTTP_STATUS_CODE_SUCCESS) {
                throw new ServerException(path, statusCode, connection.getHeaderField(PROXY_STATUS_HEADER));
            }
            return Requester.parseBytes(connection);
        } finally {
            connection.disconnect();
        }
    }
}
