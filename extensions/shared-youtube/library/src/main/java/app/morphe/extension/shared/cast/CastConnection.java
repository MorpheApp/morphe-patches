/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5484
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.cast;

import android.annotation.SuppressLint;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.cast.CastChannel.CastMessage;

/**
 * Sender side of the Cast v2 protocol, used to play media on the Default Media Receiver.
 * <p>
 * The Default Media Receiver is hosted by Google, needs no registration and plays a DASH manifest
 * or a file from a url. Unlike the YouTube receiver, it does not show ads.
 */
public final class CastConnection implements Closeable {

    /**
     * The media to load: the title and image the receiver shows, and the position to start at.
     *
     * @param artist          Artist of a song, which the receiver shows below the title, or null for a video.
     * @param live            If the media is a live stream without an end, which the receiver cannot seek.
     * @param durationSeconds Length of the media, or 0 to let the receiver find it.
     * @param textTracks      Captions the receiver can show.
     * @param activeTrackId   ID of the captions to show, or {@link #NO_TRACK}.
     */
    public record Media(String title, @Nullable String artist, @Nullable String imageUrl, double startSeconds,
                        boolean live, double durationSeconds, List<TextTrack> textTracks, int activeTrackId) {
    }

    /**
     * WebVTT captions.
     */
    public record TextTrack(int id, String url, String language) {
    }

    private record QueueRequest(int id, CompletableFuture<Boolean> accepted) {
    }

    public static final int NO_TRACK = -1;
    /**
     * The receiver refuses other playback rates.
     */
    public static final float MIN_PLAYBACK_RATE = 0.5f;
    public static final float MAX_PLAYBACK_RATE = 2;

    public interface Listener {
        /**
         * Called on the reader thread with each media status.
         */
        void onMediaStatus(JSONObject status);

        /**
         * Called on the reader thread when the volume of the device changed.
         *
         * @param level From 0 to 1.
         */
        default void onVolumeChanged(double level) {
        }

        /**
         * Called on the reader thread if the receiver could not play the media.
         */
        void onLoadFailed();

        /**
         * Called on the reader thread once the receiver app or the connection has closed.
         */
        void onClosed();
    }

    /**
     * Receiver app that plays a media url, available on every Cast device.
     */
    private static final String DEFAULT_MEDIA_RECEIVER_APP_ID = "CC1AD845";

    private static final String NAMESPACE_CONNECTION = "urn:x-cast:com.google.cast.tp.connection";
    private static final String NAMESPACE_HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat";
    private static final String NAMESPACE_RECEIVER = "urn:x-cast:com.google.cast.receiver";
    private static final String NAMESPACE_MEDIA = "urn:x-cast:com.google.cast.media";

    private static final String SENDER_ID = "sender-0";
    private static final String RECEIVER_ID = "receiver-0";
    private static final int PROTOCOL_VERSION_CASTV2_1_0 = 0;
    private static final int PAYLOAD_TYPE_STRING = 0;
    private static final int METADATA_TYPE_GENERIC = 0;
    private static final int METADATA_TYPE_MUSIC_TRACK = 3;

    private static final int CONNECT_TIMEOUT_MILLISECONDS = 10_000;
    /**
     * The receiver closes the connection if it receives no ping for a while.
     */
    private static final int HEARTBEAT_INTERVAL_MILLISECONDS = 5_000;
    /**
     * Time without any message, pongs included, after which the device is taken to be gone.
     */
    private static final int SILENCE_TIMEOUT_MILLISECONDS = 3 * HEARTBEAT_INTERVAL_MILLISECONDS;
    /**
     * How long a read waits for a message, so the reader can stop to load another video.
     */
    private static final int READ_TIMEOUT_MILLISECONDS = 500;
    private static final int AVAILABILITY_TIMEOUT_MILLISECONDS = 5_000;
    private static final int LAUNCH_TIMEOUT_MILLISECONDS = 20_000;
    private static final int STOP_TIMEOUT_MILLISECONDS = 2_000;
    /**
     * Time for the receiver to start playing after a load, including its first buffering.
     */
    private static final int LOAD_TIMEOUT_MILLISECONDS = 45_000;
    /**
     * How long before the end of the media the receiver may load the next one in the queue.
     */
    private static final int QUEUE_PRELOAD_SECONDS = 10;
    private static final int QUEUE_TIMEOUT_MILLISECONDS = 2_000;
    private static final int MAX_MESSAGE_BYTES = 64 * 1024;

    private final SSLSocket socket;
    private final DataInputStream input;
    private final DataOutputStream output;
    private final AtomicInteger requestId = new AtomicInteger(1);

    @Nullable
    private volatile String transportId;
    @Nullable
    private volatile String sessionId;
    private final AtomicInteger mediaSessionId = new AtomicInteger();
    /**
     * Item of the receiver queue that plays, or 0 if unknown.
     */
    private volatile int currentItemId;
    /**
     * Item that played when media was last added to the queue, or 0 if none was.
     */
    private volatile int queuedAfterItemId;
    @Nullable
    private volatile QueueRequest queueRequest;
    private volatile double volumeLevel = 1;
    private volatile boolean closed;
    private volatile boolean receiverAppClosed;
    /**
     * If {@link #readUntilClosed} or {@link #loadAndWait} returns, to load another video.
     */
    private volatile boolean stopReading;
    private long lastPingTime;
    private long lastMessageTime = System.currentTimeMillis();
    /**
     * Request id of the last load. Failures of other requests do not end the cast.
     */
    private int activeLoadRequestId = -1;
    /**
     * Url of the last load, or empty if nothing was loaded.
     */
    private String loadedUrl = "";

    public CastConnection(InetAddress host, int port) throws IOException {
        try {
            // Cast devices use a self-signed certificate. Senders authenticate the device
            // with a separate challenge, which is not needed to play media.
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, new TrustManager[]{new TrustAllManager()}, null);
            socket = (SSLSocket) context.getSocketFactory().createSocket();
            socket.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MILLISECONDS);
            socket.setSoTimeout(READ_TIMEOUT_MILLISECONDS);
            socket.setTcpNoDelay(true);
            socket.startHandshake();
        } catch (GeneralSecurityException ex) {
            throw new IOException(ex);
        }
        input = new DataInputStream(socket.getInputStream());
        output = new DataOutputStream(socket.getOutputStream());
    }

    /**
     * Volume of the device, from 0 to 1, as last reported.
     */
    public double getVolumeLevel() {
        return volumeLevel;
    }

    /**
     * Asks the device if it can start the Default Media Receiver, without starting it.
     * Blocks until the device answers.
     *
     * @return If {@link #launch} can work. The speakers of a stereo pair refuse it, as only the pair plays.
     */
    public boolean canLaunch() throws IOException, JSONException {
        send(RECEIVER_ID, NAMESPACE_CONNECTION, new JSONObject().put("type", "CONNECT"));
        send(RECEIVER_ID, NAMESPACE_RECEIVER, new JSONObject()
                .put("type", "GET_APP_AVAILABILITY")
                .put("appId", new JSONArray().put(DEFAULT_MEDIA_RECEIVER_APP_ID))
                .put("requestId", requestId.getAndIncrement()));

        final long deadline = System.currentTimeMillis() + AVAILABILITY_TIMEOUT_MILLISECONDS;
        while (System.currentTimeMillis() < deadline) {
            @Nullable CastMessage message = read();
            if (message == null) {
                continue;
            }
            @Nullable JSONObject availability = new JSONObject(message.getPayloadUtf8())
                    .optJSONObject("availability");
            if (availability != null) {
                return !"APP_UNAVAILABLE".equals(availability.optString(DEFAULT_MEDIA_RECEIVER_APP_ID));
            }
        }
        throw new IOException("No answer to the app availability");
    }

    /**
     * Starts the Default Media Receiver and connects to it. Blocks until it runs.
     * Closes this connection if it does not start.
     */
    public void launch() throws IOException, JSONException {
        try {
            launchAndConnect();
        } catch (IOException | JSONException ex) {
            close();
            throw ex;
        }
    }

    private void launchAndConnect() throws IOException, JSONException {
        send(RECEIVER_ID, NAMESPACE_CONNECTION, new JSONObject().put("type", "CONNECT"));
        send(RECEIVER_ID, NAMESPACE_RECEIVER, new JSONObject()
                .put("type", "LAUNCH")
                .put("appId", DEFAULT_MEDIA_RECEIVER_APP_ID)
                .put("requestId", requestId.getAndIncrement()));

        final long deadline = System.currentTimeMillis() + LAUNCH_TIMEOUT_MILLISECONDS;
        while (transportId == null) {
            if (System.currentTimeMillis() > deadline) {
                throw new IOException("Default Media Receiver did not start");
            }
            pingIfDue();
            @Nullable CastMessage message = read();
            if (message == null) {
                continue;
            }
            JSONObject payload = new JSONObject(message.getPayloadUtf8());
            if ("LAUNCH_ERROR".equals(payload.optString("type"))) {
                throw new IOException("Launch failed: " + payload.optString("reason"));
            }
            readApp(payload);
        }
        send(transportId, NAMESPACE_CONNECTION, new JSONObject().put("type", "CONNECT"));
    }

    /**
     * Loads the media and waits until it plays. Blocks the calling thread.
     *
     * @return If the receiver plays the media, or false if it cannot play it.
     */
    public boolean loadAndWait(String url, String contentType, Media media, Listener listener)
            throws IOException, JSONException {
        final int loadRequestId = requestId.getAndIncrement();
        // Media loaded into a running receiver app replaces the media of the previous load.
        int previousSessionId = mediaSessionId.get();
        final String previousUrl = loadedUrl;
        loadedUrl = url;
        send(transportId, NAMESPACE_MEDIA, new JSONObject()
                .put("type", "LOAD")
                .put("requestId", loadRequestId)
                .put("media", mediaInfo(url, contentType, media))
                .put("activeTrackIds", activeTrackIds(media.activeTrackId()))
                .put("autoplay", true)
                .put("currentTime", media.startSeconds()));

        activeLoadRequestId = loadRequestId;
        // A load replaces the queue.
        queuedAfterItemId = 0;
        final long deadline = System.currentTimeMillis() + LOAD_TIMEOUT_MILLISECONDS;
        while (System.currentTimeMillis() < deadline) {
            if (stopReading) {
                // Another video is loaded instead.
                stopReading = false;
                return false;
            }
            pingIfDue();
            @Nullable CastMessage message = read();
            if (message == null) {
                continue;
            }
            JSONObject payload = new JSONObject(message.getPayloadUtf8());
            switch (payload.optString("type")) {
                case "MEDIA_STATUS" -> {
                    JSONArray statuses = payload.optJSONArray("status");
                    if (statuses == null || statuses.length() == 0) {
                        continue;
                    }
                    JSONObject status = statuses.getJSONObject(0);
                    if (!previousUrl.equals(url) && isStatusOf(status, previousUrl)) {
                        // The previous load was replaced before any status of it was read.
                        previousSessionId = status.optInt("mediaSessionId");
                    }
                    if (previousSessionId != 0 && status.optInt("mediaSessionId") == previousSessionId) {
                        continue;
                    }
                    updateMediaSessionId(status);
                    listener.onMediaStatus(status);
                    String state = status.optString("playerState");
                    if (state.equals("PLAYING") || state.equals("PAUSED")) {
                        return true;
                    }
                    if (state.equals("IDLE") && "ERROR".equals(status.optString("idleReason"))) {
                        return false;
                    }
                }
                case "LOAD_FAILED", "LOAD_CANCELLED", "INVALID_REQUEST" -> {
                    if (payload.optInt("requestId") == loadRequestId) {
                        Logger.printInfo(() -> "Receiver did not load the media: " + payload);
                        return false;
                    }
                }
                case "RECEIVER_STATUS" -> {
                    if (!readApp(payload, listener)) {
                        throw new IOException("Receiver app closed");
                    }
                }
            }
        }
        Logger.printInfo(() -> "Receiver did not start playing in time");
        return false;
    }

    /**
     * Adds media to the end of the queue of the receiver, to play once the media before it ends.
     * Blocks until the receiver answers, which {@link #readUntilClosed} reads on another thread.
     *
     * @return If the receiver accepted the media.
     */
    public boolean queueNext(String url, String contentType, Media media) throws IOException, JSONException {
        final int sessionId = mediaSessionId.get();
        if (transportId == null || sessionId == 0) {
            return false;
        }
        final int itemId = currentItemId;
        if (itemId != 0 && itemId == queuedAfterItemId) {
            // The media queued before did not play yet, and would play first.
            return false;
        }
        QueueRequest request = new QueueRequest(requestId.getAndIncrement(), new CompletableFuture<>());
        queueRequest = request;
        send(transportId, NAMESPACE_MEDIA, new JSONObject()
                .put("type", "QUEUE_INSERT")
                .put("mediaSessionId", sessionId)
                .put("requestId", request.id())
                .put("items", new JSONArray().put(new JSONObject()
                        .put("media", mediaInfo(url, contentType, media))
                        .put("autoplay", true)
                        .put("preloadTime", QUEUE_PRELOAD_SECONDS))));
        try {
            final boolean accepted = request.accepted().get(QUEUE_TIMEOUT_MILLISECONDS, TimeUnit.MILLISECONDS);
            if (accepted) {
                queuedAfterItemId = itemId;
            }
            return accepted;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        } catch (ExecutionException | TimeoutException ex) {
            Logger.printInfo(() -> "Receiver did not answer to the queued media", ex);
            return false;
        }
    }

    private static JSONObject mediaInfo(String url, String contentType, Media media) throws JSONException {
        JSONObject info = new JSONObject()
                .put("contentId", url)
                .put("contentType", contentType)
                .put("streamType", media.live() ? "LIVE" : "BUFFERED")
                .put("metadata", metadata(media))
                .put("tracks", textTracks(media.textTracks()));
        if (media.durationSeconds() > 0) {
            info.put("duration", media.durationSeconds());
        }
        return info;
    }

    /**
     * Shows the captions, or no captions for {@link #NO_TRACK}.
     */
    public void setActiveTextTrack(int trackId) throws IOException, JSONException {
        final int sessionId = mediaSessionId.get();
        if (transportId == null || sessionId == 0) {
            return;
        }
        send(transportId, NAMESPACE_MEDIA, new JSONObject()
                .put("type", "EDIT_TRACKS_INFO")
                .put("mediaSessionId", sessionId)
                .put("requestId", requestId.getAndIncrement())
                .put("activeTrackIds", activeTrackIds(trackId)));
    }

    private static JSONObject metadata(Media media) throws JSONException {
        JSONObject metadata = new JSONObject().put("title", media.title());
        if (media.artist() == null) {
            metadata.put("metadataType", METADATA_TYPE_GENERIC);
        } else {
            metadata.put("metadataType", METADATA_TYPE_MUSIC_TRACK).put("artist", media.artist());
        }
        if (media.imageUrl() != null) {
            metadata.put("images", new JSONArray().put(new JSONObject().put("url", media.imageUrl())));
        }
        return metadata;
    }

    private static JSONArray textTracks(List<TextTrack> tracks) throws JSONException {
        JSONArray array = new JSONArray();
        for (TextTrack track : tracks) {
            array.put(new JSONObject()
                    .put("trackId", track.id())
                    .put("type", "TEXT")
                    .put("subtype", "SUBTITLES")
                    .put("trackContentId", track.url())
                    .put("trackContentType", "text/vtt")
                    .put("language", track.language()));
        }
        return array;
    }

    private static JSONArray activeTrackIds(int trackId) {
        JSONArray array = new JSONArray();
        if (trackId != NO_TRACK) {
            array.put(trackId);
        }
        return array;
    }

    /**
     * Makes {@link #readUntilClosed} or {@link #loadAndWait} return, such as to load another video into the
     * receiver app.
     */
    public void stopReading() {
        stopReading = true;
    }

    /**
     * Forgets a {@link #stopReading} that no reader returned for.
     */
    public void clearStopReading() {
        stopReading = false;
    }

    /**
     * @return If {@link #launch} finished, so the receiver app can be stopped.
     */
    public boolean isLaunched() {
        return sessionId != null;
    }

    public boolean isClosed() {
        return closed;
    }

    public void play() throws IOException, JSONException {
        sendMediaCommand("PLAY", null, null);
    }

    public void pause() throws IOException, JSONException {
        sendMediaCommand("PAUSE", null, null);
    }

    public void seek(double seconds) throws IOException, JSONException {
        sendMediaCommand("SEEK", "currentTime", seconds);
    }

    /**
     * @param rate From {@link #MIN_PLAYBACK_RATE} to {@link #MAX_PLAYBACK_RATE}. A load resets it to 1.
     */
    public void setPlaybackRate(float rate) throws IOException, JSONException {
        sendMediaCommand("SET_PLAYBACK_RATE", "playbackRate", (double) rate);
    }

    /**
     * Asks for the media status, which {@link #readUntilClosed} passes to its listener.
     */
    public void requestStatus() throws IOException, JSONException {
        if (transportId == null) {
            return;
        }
        // Without a media session id, which changes with each load.
        send(transportId, NAMESPACE_MEDIA, new JSONObject()
                .put("type", "GET_STATUS")
                .put("requestId", requestId.getAndIncrement()));
    }

    /**
     * Sets the volume of the device, from 0 to 1.
     */
    public void setVolume(double level) throws IOException, JSONException {
        send(RECEIVER_ID, NAMESPACE_RECEIVER, new JSONObject()
                .put("type", "SET_VOLUME")
                .put("volume", new JSONObject().put("level", level))
                .put("requestId", requestId.getAndIncrement()));
    }

    /**
     * Closes the receiver app, which returns the device to its idle screen.
     */
    public void stopReceiverApp() throws IOException, JSONException {
        if (sessionId == null) {
            return;
        }
        send(RECEIVER_ID, NAMESPACE_RECEIVER, new JSONObject()
                .put("type", "STOP")
                .put("sessionId", sessionId)
                .put("requestId", requestId.getAndIncrement()));
    }

    /**
     * Closes the receiver app and waits until it closed. Closing the connection with unread messages can drop
     * the command before the device gets it. Another thread can read the messages at the same time.
     */
    public void stopReceiverAppAndWait() throws IOException, JSONException {
        if (sessionId == null) {
            return;
        }
        stopReceiverApp();
        final long deadline = System.currentTimeMillis() + STOP_TIMEOUT_MILLISECONDS;
        while (!receiverAppClosed && System.currentTimeMillis() < deadline) {
            @Nullable CastMessage message = read();
            if (message != null) {
                readApp(new JSONObject(message.getPayloadUtf8()));
            }
        }
    }

    /**
     * Reads messages until the receiver app or the connection closes, or until {@link #stopReading}.
     * Blocks the calling thread.
     */
    public void readUntilClosed(Listener listener) {
        try {
            while (!closed) {
                if (stopReading) {
                    stopReading = false;
                    return;
                }
                pingIfDue();
                @Nullable CastMessage message = read();
                if (message == null) {
                    continue;
                }
                JSONObject payload = new JSONObject(message.getPayloadUtf8());
                String type = payload.optString("type");
                QueueRequest request = queueRequest;
                if (request != null && payload.optInt("requestId", -1) == request.id()) {
                    request.accepted().complete(type.equals("MEDIA_STATUS") || type.equals("QUEUE_CHANGE"));
                }
                switch (type) {
                    case "MEDIA_STATUS" -> {
                        JSONArray statuses = payload.optJSONArray("status");
                        if (statuses != null && statuses.length() > 0) {
                            JSONObject status = statuses.getJSONObject(0);
                            updateMediaSessionId(status);
                            listener.onMediaStatus(status);
                        }
                    }
                    case "RECEIVER_STATUS" -> {
                        // Another sender or the remote of the device can close the receiver app.
                        if (!readApp(payload, listener)) {
                            return;
                        }
                    }
                    case "LOAD_FAILED", "LOAD_CANCELLED", "INVALID_REQUEST" -> {
                        // A failed command, such as a seek, or a late answer to an earlier load, does not end the cast.
                        if (payload.optInt("requestId", -1) != activeLoadRequestId) {
                            Logger.printInfo(() -> "Receiver did not do a command: " + payload);
                            continue;
                        }
                        Logger.printInfo(() -> "Receiver did not play the media: " + payload);
                        listener.onLoadFailed();
                        return;
                    }
                    case "CLOSE" -> {
                        if (message.getSourceId().equals(transportId)) {
                            return;
                        }
                    }
                }
            }
        } catch (IOException | JSONException ex) {
            if (!closed) {
                Logger.printInfo(() -> "Cast connection ended", ex);
            }
        } finally {
            listener.onClosed();
        }
    }

    /**
     * @return If the Default Media Receiver is running.
     */
    private boolean readApp(JSONObject receiverStatus, Listener listener) throws JSONException {
        final double previousLevel = volumeLevel;
        final boolean running = readApp(receiverStatus);
        if (volumeLevel != previousLevel) {
            listener.onVolumeChanged(volumeLevel);
        }
        return running;
    }

    /**
     * @return If the Default Media Receiver is running.
     */
    private boolean readApp(JSONObject receiverStatus) throws JSONException {
        if (!"RECEIVER_STATUS".equals(receiverStatus.optString("type"))) {
            return true;
        }
        JSONObject status = receiverStatus.getJSONObject("status");
        @Nullable JSONObject volume = status.optJSONObject("volume");
        if (volume != null) {
            final double level = volume.optDouble("level", Double.NaN);
            if (!Double.isNaN(level)) {
                volumeLevel = level;
            }
        }
        JSONArray apps = status.optJSONArray("applications");
        if (apps != null) {
            for (int i = 0; i < apps.length(); i++) {
                JSONObject app = apps.getJSONObject(i);
                if (DEFAULT_MEDIA_RECEIVER_APP_ID.equals(app.optString("appId"))
                        && app.has("transportId")) {
                    transportId = app.getString("transportId");
                    sessionId = app.getString("sessionId");
                    return true;
                }
            }
        }
        receiverAppClosed = transportId != null;
        return !receiverAppClosed;
    }

    private void sendMediaCommand(String type, @Nullable String parameter, @Nullable Double value)
            throws IOException, JSONException {
        final int sessionId = mediaSessionId.get();
        if (transportId == null || sessionId == 0) {
            return;
        }
        JSONObject command = new JSONObject()
                .put("type", type)
                .put("mediaSessionId", sessionId)
                .put("requestId", requestId.getAndIncrement());
        if (parameter != null) {
            command.put(parameter, value);
        }
        send(transportId, NAMESPACE_MEDIA, command);
    }

    private static boolean isStatusOf(JSONObject status, String url) {
        @Nullable JSONObject media = status.optJSONObject("media");
        return media != null && url.equals(media.optString("contentId"));
    }

    private void updateMediaSessionId(JSONObject status) {
        if (status.has("mediaSessionId")) {
            mediaSessionId.updateAndGet(current -> status.optInt("mediaSessionId", current));
        }
        currentItemId = status.optInt("currentItemId", currentItemId);
    }

    private void pingIfDue() throws IOException, JSONException {
        final long now = System.currentTimeMillis();
        if (now - lastPingTime >= HEARTBEAT_INTERVAL_MILLISECONDS) {
            if (now - lastPingTime > SILENCE_TIMEOUT_MILLISECONDS) {
                // Nothing was read for a while, such as during the download of a video, so the silence
                // is counted from this ping.
                lastMessageTime = now;
            }
            lastPingTime = now;
            send(RECEIVER_ID, NAMESPACE_HEARTBEAT, new JSONObject().put("type", "PING"));
        }
    }

    private void send(@Nullable String destinationId, String namespace, JSONObject payload) throws IOException {
        if (destinationId == null) {
            throw new IOException("Not connected to the receiver app");
        }
        byte[] bytes = CastMessage.newBuilder()
                .setProtocolVersion(PROTOCOL_VERSION_CASTV2_1_0)
                .setSourceId(SENDER_ID)
                .setDestinationId(destinationId)
                .setNamespace(namespace)
                .setPayloadType(PAYLOAD_TYPE_STRING)
                .setPayloadUtf8(payload.toString())
                .build()
                .toByteArray();
        // One write, so closing the connection right after cannot send only a part of the message.
        ByteBuffer message = ByteBuffer.allocate(Integer.BYTES + bytes.length).putInt(bytes.length).put(bytes);
        synchronized (output) {
            output.write(message.array());
            output.flush();
        }
    }

    /**
     * @return The next message, or null if none arrived within the heartbeat interval.
     * Heartbeat messages are answered here and not returned.
     */
    @Nullable
    private synchronized CastMessage read() throws IOException, JSONException {
        while (true) {
            final int length;
            try {
                length = input.readInt();
            } catch (SocketTimeoutException ex) {
                if (System.currentTimeMillis() - lastMessageTime > SILENCE_TIMEOUT_MILLISECONDS) {
                    // The device answers each ping, so it is gone, such as when it lost power.
                    // The connection itself can take many minutes to time out then.
                    close();
                    throw new IOException("Cast device stopped answering");
                }
                return null;
            }
            lastMessageTime = System.currentTimeMillis();
            if (length <= 0 || length > MAX_MESSAGE_BYTES) {
                throw new IOException("Invalid Cast message length: " + length);
            }
            byte[] bytes = new byte[length];
            input.readFully(bytes);
            CastMessage message = CastMessage.parseFrom(bytes);
            if (!NAMESPACE_HEARTBEAT.equals(message.getNamespace())) {
                return message;
            }
            if ("PING".equals(new JSONObject(message.getPayloadUtf8()).optString("type"))) {
                send(message.getSourceId(), NAMESPACE_HEARTBEAT, new JSONObject().put("type", "PONG"));
            }
        }
    }

    @Override
    public void close() {
        closed = true;
        try {
            socket.close();
        } catch (IOException ex) {
            Logger.printInfo(() -> "Could not close Cast connection", ex);
        }
    }

    @SuppressLint("CustomX509TrustManager")
    private static final class TrustAllManager implements X509TrustManager {
        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            throw new CertificateException("Client authentication is not supported");
        }

        @SuppressLint("TrustAllX509TrustManager")
        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
            // Cast receivers present self-signed certificates that cannot be verified against public CAs.
            if (chain == null || chain.length == 0) {
                throw new CertificateException("Server certificate chain is empty");
            }
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
        }
    }
}
