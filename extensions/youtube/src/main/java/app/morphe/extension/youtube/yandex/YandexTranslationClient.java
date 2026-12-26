/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.yandex;

import androidx.annotation.GuardedBy;
import androidx.annotation.Nullable;

import com.google.protobuf.ByteString;
import com.google.protobuf.MessageLite;

import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.utils.HashUtils;
import app.morphe.extension.youtube.yandex.YandexTranslation.AudioData;
import app.morphe.extension.youtube.yandex.YandexTranslation.AudioPart;
import app.morphe.extension.youtube.yandex.YandexTranslation.AudioUploadRequest;
import app.morphe.extension.youtube.yandex.YandexTranslation.SessionRequest;
import app.morphe.extension.youtube.yandex.YandexTranslation.SessionResponse;
import app.morphe.extension.youtube.yandex.YandexTranslation.StateRequest;
import app.morphe.extension.youtube.yandex.YandexTranslation.StateResponse;
import app.morphe.extension.youtube.yandex.YandexTranslation.TranslateRequest;
import app.morphe.extension.youtube.yandex.YandexTranslation.TranslateResponse;
import app.morphe.extension.youtube.yandex.YandexTranslation.VoiceState;

/**
 * The requests of the video translation of Yandex Browser, which has no public API.
 * The constants may have to be updated with new versions of the browser. All methods block the calling thread.
 */
final class YandexTranslationClient {

    static final int MAX_AUDIO_PART_BYTES = 5_295_308;

    private static final String SESSION_PATH = "/session/create";
    private static final String STATE_PATH = "/video-translation/cache";
    private static final String TRANSLATE_PATH = "/video-translation/translate";
    private static final String AUDIO_PATH = "/video-translation/audio";

    private static final String BROWSER_SIGNING_KEY = "bt8xH3VOlb4mqf0nqAibnDOoiPlXsisf";
    private static final String BROWSER_VERSION = "26.11.1.1124";
    private static final String BROWSER_USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
            + " (KHTML, like Gecko) Chrome/154.0.0.0 YaBrowser/26.11.0.0 Safari/537.36";
    private static final String SERVICE = "video-translation";
    private static final int PROTOCOL_VERSION = 2;
    private static final int AUDIO_FORMAT_VERSION = 1;

    /**
     * The proxy servers send these headers to Yandex, and not the headers of the request.
     */
    private static final String PROXY_HEADERS = "X-VOT-Headers";
    /**
     * Has the reason if a proxy server fails.
     */
    private static final String PROXY_STATUS_HEADER = "X-Yandex-Status";
    private static final String PROTOBUF_TYPE = "application/x-protobuf";
    private static final String SIGNATURE_ALGORITHM = "HmacSHA256";
    private static final int DEVICE_ID_BYTES = 16;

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

    enum Progress {
        FAILED,
        FINISHED,
        WAITING,
        PARTLY_FINISHED,
        AUDIO_REQUIRED,
        SIGN_IN_REQUIRED;

        static Progress of(int status) {
            return switch (status) {
                case 1 -> FINISHED;
                case 2, 3 -> WAITING;
                case 5 -> PARTLY_FINISHED;
                case 6 -> AUDIO_REQUIRED;
                case 7 -> SIGN_IN_REQUIRED;
                default -> FAILED;
            };
        }
    }

    record Translation(Progress progress, String id, String audioUrl, int remainingSeconds, String message) {
    }

    enum Availability {
        READY,
        NOT_TRANSLATED,
        FAILED;

        static Availability of(VoiceState state) {
            return switch (state.getState()) {
                case 0 -> READY;
                case 3 -> FAILED;
                default -> NOT_TRANSLATED;
            };
        }
    }

    record Video(String id, long durationMs, String title) {
        String url() {
            return "https://youtu.be/" + id;
        }

        double durationSeconds() {
            return durationMs / 1000.0;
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
        StateRequest request = StateRequest.newBuilder()
                .setVideoUrl(video.url())
                .setDurationSeconds(video.durationSeconds())
                .setSourceLanguage(sourceLanguage)
                .setTargetLanguage(targetLanguage)
                .build();
        StateResponse response = StateResponse.parseFrom(sendSigned("POST", STATE_PATH, request, null));
        // A state that is ready has only default values.
        if (liveVoice ? !response.hasLive() : !response.hasRegular()) {
            return Availability.NOT_TRANSLATED;
        }
        return Availability.of(liveVoice ? response.getLive() : response.getRegular());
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
        TranslateRequest request = TranslateRequest.newBuilder()
                .setVideoUrl(video.url())
                .setStart(true)
                .setDurationSeconds(video.durationSeconds())
                .setConstantTrue7(true)
                .setSourceLanguage(sourceLanguage)
                .setTargetLanguage(targetLanguage)
                .setConstantTrue15(true)
                .setProtocolVersion(PROTOCOL_VERSION)
                .setLiveVoice(accountToken != null)
                .setVideoTitle(video.title())
                .build();
        TranslateResponse response = TranslateResponse.parseFrom(
                sendSigned("POST", TRANSLATE_PATH, request, accountToken));
        Translation translation = new Translation(Progress.of(response.getStatus()), response.getTranslationId(),
                response.getAudioUrl(), response.getRemainingSeconds(), response.getMessage());
        Logger.printDebug(() -> "Yandex translation of " + video.id() + ": " + translation.progress()
                + " remaining: " + translation.remainingSeconds() + "s live: " + (accountToken != null)
                + " " + translation.message());
        return translation;
    }

    static void uploadAudio(Video video, String translationId, String fileId,
                            int index, int partCount, byte[] part) throws IOException {
        AudioPart.Builder audio = AudioPart.newBuilder()
                .setData(AudioData.newBuilder().setIndex(index).setBytes(ByteString.copyFrom(part)))
                .setFileId(fileId)
                .setFormatVersion(AUDIO_FORMAT_VERSION);
        if (index == partCount - 1) {
            audio.setPartCount(partCount);
        }
        sendSigned("PUT", AUDIO_PATH, AudioUploadRequest.newBuilder()
                .setTranslationId(translationId)
                .setVideoUrl(video.url())
                .setPart(audio)
                .build(), null);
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
        String token = session.deviceId + ":" + path + ":" + BROWSER_VERSION;
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Vtrans-Signature", sign(body));
        headers.put("Sec-Vtrans-Sk", session.secretKey);
        headers.put("Sec-Vtrans-Token", sign(token.getBytes(StandardCharsets.UTF_8)) + ":" + token);
        if (accountToken != null) {
            headers.put("Authorization", "OAuth " + accountToken);
        }
        return headers;
    }

    private static Session getSession(YandexServer server) throws IOException {
        String apiUrl = server.apiUrl();
        synchronized (sessionLock) {
            // A session is not shared with another server, so its owner cannot connect the requests.
            if (session == null || session.isExpired() || !session.apiUrl.equals(apiUrl)) {
                byte[] id = new byte[DEVICE_ID_BYTES];
                new SecureRandom().nextBytes(id);
                String deviceId = HashUtils.toHex(id).toUpperCase(Locale.ROOT);

                byte[] body = SessionRequest.newBuilder()
                        .setDeviceId(deviceId)
                        .setService(SERVICE)
                        .build().toByteArray();
                SessionResponse response = SessionResponse.parseFrom(
                        send(server, "POST", SESSION_PATH, body, Map.of("Vtrans-Signature", sign(body))));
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
        yandexHeaders.put("User-Agent", BROWSER_USER_AGENT);
        yandexHeaders.put("Accept", PROTOBUF_TYPE);
        yandexHeaders.put("Content-Type", PROTOBUF_TYPE);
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
                connection.setRequestProperty("Content-Type", PROTOBUF_TYPE);
                connection.setRequestProperty(PROXY_HEADERS, encodeProxyHeaders(yandexHeaders));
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

    static String encodeProxyHeaders(Map<String, String> headers) {
        return Base64.getEncoder().encodeToString(
                new JSONObject(headers).toString().getBytes(StandardCharsets.UTF_8));
    }

    static String sign(byte[] data) {
        try {
            Mac mac = Mac.getInstance(SIGNATURE_ALGORITHM);
            mac.init(new SecretKeySpec(BROWSER_SIGNING_KEY.getBytes(StandardCharsets.US_ASCII), SIGNATURE_ALGORITHM));
            return HashUtils.toHex(mac.doFinal(data));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
