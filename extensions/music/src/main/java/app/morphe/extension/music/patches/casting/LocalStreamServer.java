/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4891
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.casting;

import static app.morphe.extension.music.patches.casting.PcmConverter.OUTPUT_BITS_PER_SAMPLE;
import static app.morphe.extension.music.patches.casting.PcmConverter.OUTPUT_BYTES_PER_FRAME;
import static app.morphe.extension.music.patches.casting.PcmConverter.OUTPUT_BYTES_PER_SECOND;
import static app.morphe.extension.music.patches.casting.PcmConverter.OUTPUT_CHANNELS;
import static app.morphe.extension.music.patches.casting.PcmConverter.OUTPUT_SAMPLE_RATE;
import static app.morphe.extension.shared.cast.LocalHttpServer.STATUS_NOT_FOUND;
import static app.morphe.extension.shared.cast.LocalHttpServer.STATUS_OK;
import static app.morphe.extension.shared.cast.LocalHttpServer.writeHead;

import android.os.Process;
import android.os.SystemClock;

import androidx.annotation.GuardedBy;
import androidx.annotation.Nullable;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.cast.LocalHttpServer;

/**
 * HTTP server on the phone that the speaker plays from. It streams the audio as a WAV file without
 * a known end.
 * <p>
 * The speaker plays a few seconds behind the phone, as it buffers the stream. To play from a seek or
 * the start of a track without the audio still buffered on the speaker, the stream is marked where
 * that audio starts and the speaker loads the stream again, which then begins at the mark.
 * <p>
 * Each track can also have its own stream. The stream of a track ends exactly where the next one
 * begins, so a speaker that is given the next stream in advance plays them without a repeat.
 */
final class LocalStreamServer {

    private static final String STREAM_PATH_PREFIX = "live-";
    private static final String STREAM_PATH_SUFFIX = ".wav";
    private static final String COVER_PATH = "cover.jpg";

    /**
     * Audio a new connection gets at least at once, so the speaker can start playing without waiting.
     */
    private static final int BURST_BYTES = OUTPUT_BYTES_PER_SECOND;
    /**
     * Audio kept for a new connection, which is more than a speaker buffers.
     */
    private static final int HISTORY_BYTES = 15 * OUTPUT_BYTES_PER_SECOND;
    /**
     * More than any speaker plays behind the stream. A speaker that needs time to load each track falls
     * behind up to this, and then misses the start of the next track.
     */
    static final long MAX_LAG_MILLIS = 10_000;
    /**
     * How long the connections after {@link #playFromMark} begin at the mark. A speaker can make
     * more than one connection to load the stream.
     */
    private static final long PLAY_FROM_MARK_MILLIS = 5000;
    /**
     * Silence is sent when the app writes no audio for this long, such as while paused,
     * so the speaker keeps the connection open.
     */
    private static final long SILENCE_AFTER_MILLIS = 1500;
    private static final long SILENCE_CHUNK_MILLIS = 20;
    private static final int SILENCE_CHUNK_BYTES = (int) (OUTPUT_BYTES_PER_SECOND * SILENCE_CHUNK_MILLIS / 1000);
    private static final int QUEUE_CHUNKS = 512;
    private static final long CLIENT_IDLE_TIMEOUT_SECONDS = 30;
    private static final int SEND_BUFFER_BYTES = 512 * 1024;
    private static final int OUTPUT_BUFFER_BYTES = 64 * 1024;
    private static final int WAV_HEADER_BYTES = 44;
    private static final int WAV_FMT_CHUNK_BYTES = 16;
    private static final short WAV_FORMAT_PCM = 1;
    /**
     * Size of a stream with no end.
     */
    private static final int WAV_UNKNOWN_SIZE = -1;
    /**
     * Queued in place of audio by {@link #markStart}, so the mark is in order with the audio.
     */
    private static final byte[] START_MARK = new byte[0];
    /**
     * Queued for a connection after the last audio of its stream.
     */
    private static final byte[] STREAM_END = new byte[0];
    /**
     * Audio held back while each track has its own stream. The app tells of a track change when the
     * track is heard on the phone, and has already written the start of the track by then.
     */
    static final int HELD_MILLIS = 1500;

    private static final ArrayBlockingQueue<byte[]> liveQueue = new ArrayBlockingQueue<>(QUEUE_CHUNKS);

    /**
     * The last audio sent, for the start of a new connection. Synchronizing on it also guards the
     * connections and the positions, so a client never misses or repeats a chunk.
     */
    private static final ArrayDeque<byte[]> history = new ArrayDeque<>();
    @GuardedBy("history")
    private static final Set<Client> clients = new LinkedHashSet<>();
    /**
     * Audio after the last byte sent, which is not sent yet.
     */
    @GuardedBy("history")
    private static final HeldAudio held = new HeldAudio(LocalStreamServer::broadcast);
    /**
     * Stream position of the first byte of the history.
     */
    @GuardedBy("history")
    private static long historyStart;
    /**
     * Stream position after the last byte sent.
     */
    @GuardedBy("history")
    private static long streamEnd;
    /**
     * Stream position of the last mark.
     */
    @GuardedBy("history")
    private static long markPosition;
    /**
     * Number of the current stream, which is part of its URL, and the position where it starts.
     */
    @GuardedBy("history")
    private static int streamNumber;
    @GuardedBy("history")
    private static long streamStart;
    /**
     * If the speaker did not load the current stream since {@link #startNextStream}. It can still
     * connect to it on its own, if it was told to play it next.
     */
    @GuardedBy("history")
    private static boolean isNextStream;
    /**
     * Position where new connections begin until this time, in {@link SystemClock#elapsedRealtime}.
     * The time is {@link Long#MAX_VALUE} until the speaker connects to the next stream, which it can
     * do seconds later, once it played the previous one.
     */
    @GuardedBy("history")
    private static long connectPosition;
    @GuardedBy("history")
    private static long connectPositionUntil;
    @GuardedBy("history")
    private static int connectMaxBytes;

    /**
     * Audio to hold back, or 0 to send all audio right away.
     */
    private static volatile int maxHeldBytes;
    /**
     * Audio a new connection gets at least at once. A Cast device needs more to still play the
     * previous track until the next stream has enough audio to start.
     */
    private static volatile int burstBytes = BURST_BYTES;

    @Nullable
    private static volatile LocalHttpServer server;
    @Nullable
    private static volatile Client latestClient;
    @Nullable
    private static volatile byte[] coverArt;

    private static final class Client {
        final ArrayBlockingQueue<byte[]> queue = new ArrayBlockingQueue<>(QUEUE_CHUNKS);
        /**
         * Audio written to the connection, including the burst.
         */
        final AtomicLong sentBytes = new AtomicLong();
    }

    /**
     * The audio a new connection gets at once.
     *
     * @param skipBytes How much of the chunks is before the start of it.
     * @param size      Bytes after that.
     * @param isNext    If the speaker connected on its own to the stream it was told to play next.
     */
    private record Burst(byte[][] chunks, long skipBytes, long size, boolean isNext) {
    }

    /**
     * Audio in the order it is sent.
     */
    static final class HeldAudio {
        private final ArrayDeque<byte[]> chunks = new ArrayDeque<>();
        private final Consumer<byte[]> sender;
        private int size;

        HeldAudio(Consumer<byte[]> sender) {
            this.sender = sender;
        }

        void add(byte[] chunk) {
            chunks.addLast(chunk);
            size += chunk.length;
        }

        int size() {
            return size;
        }

        void clear() {
            chunks.clear();
            size = 0;
        }

        /**
         * Sends the oldest chunks as long as at least this many bytes are left.
         */
        void send(int bytesLeft) {
            while (!chunks.isEmpty() && size - chunks.getFirst().length >= bytesLeft) {
                byte[] chunk = chunks.removeFirst();
                size -= chunk.length;
                sender.accept(chunk);
            }
        }

        /**
         * Sends all audio before the newest bytes. The position can be in the middle of a chunk.
         */
        void sendAllBefore(int newestBytes) {
            send(newestBytes);
            final int excess = size - newestBytes;
            if (excess > 0) {
                byte[] chunk = chunks.removeFirst();
                chunks.addFirst(Arrays.copyOfRange(chunk, excess, chunk.length));
                size -= excess;
                sender.accept(Arrays.copyOf(chunk, excess));
            }
        }
    }

    private LocalStreamServer() {
    }

    /**
     * Starts the server on the network of the speaker.
     *
     * @param splitsStream If {@link #startNextStream} is used, which needs audio to be held back.
     * @param largeBurst   If the speaker starts further behind the phone, so it still plays the
     *                     previous track while it loads the next stream.
     */
    static synchronized void start(String speakerIp, boolean splitsStream, boolean largeBurst) throws IOException {
        stop();
        maxHeldBytes = splitsStream ? toBytes(HELD_MILLIS) : 0;
        burstBytes = BURST_BYTES + (largeBurst ? maxHeldBytes : 0);

        LocalHttpServer httpServer = new LocalHttpServer(InetAddress.getByName(speakerIp), null,
                "morphe-casting-stream", LocalStreamServer::handle);
        server = httpServer;
        new Thread(() -> pumpLoop(httpServer), "morphe-casting-pump").start();
    }

    static synchronized void stop() {
        LocalHttpServer httpServer = server;
        if (httpServer == null) {
            return;
        }
        server = null;

        try {
            httpServer.close();
        } catch (IOException ex) {
            Logger.printInfo(() -> "Could not close the stream server", ex);
        }

        liveQueue.clear();
        synchronized (history) {
            endConnections();
            held.clear();
            history.clear();
            historyStart = streamEnd = markPosition = streamStart = 0;
            isNextStream = false;
            connectPositionUntil = 0;
        }
        latestClient = null;
        coverArt = null;
        Logger.printInfo(() -> "Stream server stopped");
    }

    static boolean hasClients() {
        synchronized (history) {
            return !clients.isEmpty();
        }
    }

    /**
     * @return The URL of the current stream, or null if the server is stopped.
     */
    @Nullable
    static String getStreamUrl() {
        LocalHttpServer httpServer = server;
        if (httpServer == null) {
            return null;
        }
        synchronized (history) {
            return httpServer.getUrl(getStreamPath());
        }
    }

    @GuardedBy("history")
    private static String getStreamPath() {
        return STREAM_PATH_PREFIX + streamNumber + STREAM_PATH_SUFFIX;
    }

    /**
     * @return If the URL is that of the current stream or an earlier one, which the speaker still
     *         plays for a few seconds after a track change.
     */
    static boolean isStreamUrl(String url) {
        LocalHttpServer httpServer = server;
        return httpServer != null && url.startsWith(httpServer.getUrl(STREAM_PATH_PREFIX));
    }

    /**
     * Ends the current stream and starts a new one, with the URL {@link #getStreamUrl} returns
     * from now on. The speaker plays it from its start, once it connects to it.
     *
     * @param writtenMillis How much of the audio queued so far already belongs to the new stream.
     */
    static void startNextStream(long writtenMillis) {
        synchronized (history) {
            if (server == null) {
                return;
            }
            held.sendAllBefore(toBytes(writtenMillis));
            endConnections();
            streamNumber++;
            streamStart = streamEnd;
            isNextStream = true;
            setConnectPosition(streamStart, Long.MAX_VALUE, toBytes(MAX_LAG_MILLIS));
        }
    }

    /**
     * @return If {@link #startNextStream} started the current stream a few seconds ago, and the speaker
     *         was not told to load it since. It may not have started to play it.
     */
    static boolean isNextStreamPending() {
        synchronized (history) {
            return isNextStream && historyStart <= streamStart;
        }
    }

    /**
     * @return If the speaker did not connect to that stream, or only looked at it, although it must
     *         have played the previous one by now.
     */
    static boolean isNextStreamLate() {
        synchronized (history) {
            return isNextStreamPending() && connectPositionUntil == Long.MAX_VALUE
                    && streamEnd - streamStart > toBytes(MAX_LAG_MILLIS);
        }
    }

    /**
     * Sends the end of the stream to all connections.
     */
    @GuardedBy("history")
    private static void endConnections() {
        for (Client client : clients) {
            offerDroppingOldest(client.queue, STREAM_END);
        }
        clients.clear();
    }

    private static int toBytes(long millis) {
        return toFrameBytes(millis * OUTPUT_BYTES_PER_SECOND / 1000);
    }

    /**
     * @param version Changes the URL for each cover, as speakers cache images by their URL.
     */
    @Nullable
    static String getCoverUrl(int version) {
        LocalHttpServer httpServer = server;
        return httpServer == null ? null : httpServer.getUrl(COVER_PATH + "?v=" + version);
    }

    static void setCoverArt(@Nullable byte[] jpeg) {
        coverArt = jpeg;
    }

    /**
     * @return Seconds of audio sent on the latest connection of the speaker, or null if it has none.
     */
    @Nullable
    static Double getSentSeconds() {
        Client client = latestClient;
        return client == null ? null : client.sentBytes.get() / (double) OUTPUT_BYTES_PER_SECOND;
    }

    /**
     * Queues audio in the stream format.
     */
    static void offer(byte[] audio) {
        if (server != null && audio.length > 0) {
            offerDroppingOldest(liveQueue, audio);
        }
    }

    /**
     * Marks the stream where the audio queued next starts.
     */
    static void markStart() {
        if (server != null) {
            offerDroppingOldest(liveQueue, START_MARK);
        }
    }

    /**
     * Makes the next connections begin at the mark, so the speaker plays the audio from the mark on
     * once it loads the stream again.
     *
     * @param maxMillis The most audio before the live audio a connection gets. Audio from the mark
     *                  that is older is skipped, so the speaker does not fall further behind.
     */
    static void playFromMark(long maxMillis) {
        synchronized (history) {
            // The end of the audio before the mark can still be held back.
            held.sendAllBefore((int) Math.max(0, streamEnd + held.size() - markPosition));
            loadFrom(Math.max(markPosition, streamStart), Math.max(BURST_BYTES, toBytes(maxMillis)));
        }
    }

    /**
     * Makes the next connections begin at the start of the current stream, so the speaker plays the
     * whole track once it loads the stream.
     */
    static void playFromStreamStart() {
        synchronized (history) {
            loadFrom(streamStart, toBytes(MAX_LAG_MILLIS));
        }
    }

    @GuardedBy("history")
    private static void loadFrom(long position, int maxBytes) {
        isNextStream = false;
        setConnectPosition(position, SystemClock.elapsedRealtime() + PLAY_FROM_MARK_MILLIS, maxBytes);
    }

    @GuardedBy("history")
    private static void setConnectPosition(long position, long until, int maxBytes) {
        connectPosition = position;
        connectPositionUntil = until;
        connectMaxBytes = maxBytes;
    }

    private static int toFrameBytes(long bytes) {
        return (int) (Math.min(bytes, HISTORY_BYTES) / OUTPUT_BYTES_PER_FRAME * OUTPUT_BYTES_PER_FRAME);
    }

    private static void offerDroppingOldest(ArrayBlockingQueue<byte[]> queue, byte[] chunk) {
        while (!queue.offer(chunk)) {
            queue.poll();
        }
    }

    private static void pumpLoop(LocalHttpServer httpServer) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);

        byte[] silence = new byte[SILENCE_CHUNK_BYTES];
        long lastAudioMillis = SystemClock.elapsedRealtime();

        while (server == httpServer) {
            byte[] chunk;
            try {
                chunk = liveQueue.poll(SILENCE_CHUNK_MILLIS, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }

            final long now = SystemClock.elapsedRealtime();
            synchronized (history) {
                if (server != httpServer) {
                    return;
                }
                if (chunk == START_MARK) {
                    markPosition = streamEnd + held.size();
                } else if (chunk != null) {
                    lastAudioMillis = now;
                    held.add(chunk);
                } else if (now - lastAudioMillis >= SILENCE_AFTER_MILLIS) {
                    held.add(silence);
                }
                // While the app writes nothing, such as when paused or after the last track, the audio
                // held back is sent in time. Otherwise the speaker could run out of audio before the end.
                held.send(maxHeldBytes - toBytes(now - lastAudioMillis));
            }
        }
    }

    @GuardedBy("history")
    private static void broadcast(byte[] chunk) {
        history.addLast(chunk);
        streamEnd += chunk.length;
        while (streamEnd - historyStart > HISTORY_BYTES) {
            historyStart += history.removeFirst().length;
        }
        for (Client client : clients) {
            offerDroppingOldest(client.queue, chunk);
        }
    }

    private static void handle(LocalHttpServer.Request request, Socket socket, OutputStream output)
            throws IOException {
        if (COVER_PATH.equals(request.path())) {
            sendCover(output);
        } else if (request.path().startsWith(STREAM_PATH_PREFIX)) {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
            socket.setTcpNoDelay(true);
            socket.setSendBufferSize(SEND_BUFFER_BYTES);
            try {
                sendStream(new BufferedOutputStream(output, OUTPUT_BUFFER_BYTES), request.path(),
                        "HEAD".equalsIgnoreCase(request.method()));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        } else {
            writeHead(output, STATUS_NOT_FOUND);
        }
    }

    private static void sendCover(OutputStream output) throws IOException {
        byte[] cover = coverArt;
        if (cover == null) {
            writeHead(output, STATUS_NOT_FOUND);
            return;
        }
        writeHead(output, STATUS_OK, "Content-Type: image/jpeg", "Content-Length: " + cover.length);
        output.write(cover);
    }

    /**
     * Adds a connection to the stream.
     *
     * @return The first audio of the connection, or null if the stream already ended.
     */
    @Nullable
    private static Burst connect(Client client, String path) {
        synchronized (history) {
            if (server == null || !getStreamPath().equals(path)) {
                return null;
            }
            final long now = SystemClock.elapsedRealtime();
            final boolean isConnectPosition = now < connectPositionUntil;
            final long firstByte = isConnectPosition
                    ? Math.max(connectPosition, streamEnd - connectMaxBytes)
                    : Math.max(streamStart, streamEnd - BURST_BYTES);
            final long burstStart = Math.max(firstByte, historyStart);
            connectPositionUntil = Math.min(connectPositionUntil, now + PLAY_FROM_MARK_MILLIS);
            clients.add(client);
            return new Burst(history.toArray(new byte[0][]), burstStart - historyStart, streamEnd - burstStart,
                    isConnectPosition && isNextStream);
        }
    }

    private static void sendStream(OutputStream output, String path, boolean isHead)
            throws IOException, InterruptedException {
        writeHead(output, STATUS_OK, "Content-Type: audio/wav", "Cache-Control: no-cache, no-store");
        if (isHead) {
            output.flush();
            return;
        }
        output.write(wavHeader());

        final long connectTime = SystemClock.elapsedRealtime();
        Client client = new Client();
        Burst burst = connect(client, path);
        if (burst == null) {
            // The track was skipped before the speaker got to it. It goes on with the next stream.
            output.write(new byte[SILENCE_CHUNK_BYTES]);
            output.flush();
            return;
        }
        latestClient = client;
        final boolean isNext = burst.isNext();

        try {
            // Start with silence, so the speaker always gets a full burst. Not between tracks, where
            // the silence is heard and the speaker still plays the previous track.
            final long silenceBytes = isNext ? 0 : Math.max(0, burstBytes - burst.size());
            if (silenceBytes > 0) {
                write(client, output, new byte[(int) silenceBytes], 0);
            }
            long skip = burst.skipBytes();
            for (byte[] chunk : burst.chunks()) {
                // The first byte can be in the middle of a chunk.
                if (skip < chunk.length) {
                    write(client, output, chunk, (int) Math.max(0, skip));
                }
                skip -= chunk.length;
            }
            output.flush();

            while (true) {
                byte[] chunk = client.queue.poll(CLIENT_IDLE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                if (chunk == null || chunk == STREAM_END) {
                    output.flush();
                    return;
                }
                write(client, output, chunk, 0);
                if (client.queue.isEmpty()) {
                    output.flush();
                }
            }
        } finally {
            synchronized (history) {
                // It is no longer a client if its stream ended.
                if (clients.remove(client) && clients.isEmpty() && isNext && isNextStream
                        && SystemClock.elapsedRealtime() - connectTime < PLAY_FROM_MARK_MILLIS) {
                    // The speaker only looked at the stream, and connects again to play it.
                    connectPositionUntil = Long.MAX_VALUE;
                }
            }
            if (latestClient == client) {
                latestClient = null;
            }
        }
    }

    private static void write(Client client, OutputStream output, byte[] audio, int offset) throws IOException {
        output.write(audio, offset, audio.length - offset);
        client.sentBytes.addAndGet(audio.length - offset);
    }

    private static byte[] wavHeader() {
        ByteBuffer header = ByteBuffer.allocate(WAV_HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN);
        header.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(WAV_UNKNOWN_SIZE);
        header.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(WAV_FMT_CHUNK_BYTES);
        header.putShort(WAV_FORMAT_PCM).putShort((short) OUTPUT_CHANNELS);
        header.putInt(OUTPUT_SAMPLE_RATE).putInt(OUTPUT_BYTES_PER_SECOND);
        header.putShort((short) OUTPUT_BYTES_PER_FRAME).putShort((short) OUTPUT_BITS_PER_SAMPLE);
        header.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(WAV_UNKNOWN_SIZE);
        return header.array();
    }
}
