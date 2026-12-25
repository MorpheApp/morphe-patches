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
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.cast.LocalHttpServer;

/**
 * HTTP server on the phone that the speaker plays from. It streams the audio as an endless WAV file.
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
    static final long HISTORY_MILLIS = 15_000;
    private static final int HISTORY_BYTES = (int) (HISTORY_MILLIS / 1000 * OUTPUT_BYTES_PER_SECOND);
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
    private static final Set<Client> clients = Collections.synchronizedSet(new LinkedHashSet<>());

    /**
     * The last audio sent, for the start of a new connection. Synchronizing on it also guards adding
     * a client, so a client never misses or repeats a chunk.
     */
    private static final ArrayDeque<byte[]> history = new ArrayDeque<>();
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
     * Until when new connections begin at the mark, in {@link SystemClock#elapsedRealtime}.
     */
    @GuardedBy("history")
    private static long playFromMarkUntil;
    @GuardedBy("history")
    private static int playFromMarkMaxBytes;
    /**
     * Stream position where the stream that {@link #startNextStream} started begins.
     */
    @GuardedBy("history")
    private static long nextStreamStart;
    /**
     * Until when new connections begin at the start of that stream, in {@link SystemClock#elapsedRealtime},
     * or {@link Long#MAX_VALUE} until the first one. The speaker can make it seconds later, once it
     * played the previous stream.
     */
    @GuardedBy("history")
    private static long nextStreamUntil;
    /**
     * When the previous stream ended, only to log how long the speaker takes to go on.
     */
    @GuardedBy("history")
    private static long nextStreamTime;

    /**
     * Audio to hold back, or 0 to send all audio right away.
     */
    private static volatile int maxHeldBytes;
    /**
     * Audio a new connection gets at least at once. A Cast device needs more to still play the
     * previous track until the next stream has enough audio to start.
     */
    private static volatile int burstBytes = BURST_BYTES;
    /**
     * How much of the audio queued so far already belongs to the next stream, or -1 if the current
     * stream goes on.
     */
    private static final AtomicInteger nextStreamBytes = new AtomicInteger(-1);

    /**
     * Number of the current stream, which is part of its URL.
     */
    private static volatile int streamNumber;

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
     * Audio not sent yet.
     */
    private static final class HeldAudio {
        private final ArrayDeque<byte[]> chunks = new ArrayDeque<>();
        private int bytes;

        void add(byte[] chunk) {
            chunks.addLast(chunk);
            bytes += chunk.length;
        }

        /**
         * Sends the oldest audio until no more than this is left.
         */
        void send(int bytesLeft) {
            while (bytes > bytesLeft) {
                byte[] chunk = chunks.removeFirst();
                final int excess = bytes - bytesLeft;
                if (excess < chunk.length) {
                    chunks.addFirst(Arrays.copyOfRange(chunk, excess, chunk.length));
                    chunk = Arrays.copyOf(chunk, excess);
                }
                bytes -= chunk.length;
                broadcast(chunk);
            }
        }
    }

    private LocalStreamServer() {
    }

    /**
     * Starts the server on the network of the speaker.
     */
    static synchronized void start(String speakerIp, boolean splitsStream, boolean largeBurst) throws IOException {
        stop();
        maxHeldBytes = splitsStream ? toBytes(HELD_MILLIS) : 0;
        burstBytes = BURST_BYTES + (largeBurst ? maxHeldBytes : 0);
        nextStreamBytes.set(-1);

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
        clients.clear();
        synchronized (history) {
            history.clear();
            historyStart = streamEnd = markPosition = 0;
            playFromMarkUntil = 0;
            nextStreamUntil = 0;
        }
        latestClient = null;
        coverArt = null;
        Logger.printInfo(() -> "Stream server stopped");
    }

    static boolean hasClients() {
        return !clients.isEmpty();
    }

    /**
     * @return The URL of the stream, or null if the server is stopped.
     */
    @Nullable
    static String getStreamUrl() {
        LocalHttpServer httpServer = server;
        return httpServer == null ? null : httpServer.getUrl(getStreamPath());
    }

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
     * from now on.
     *
     * @param writtenMillis How much of the audio queued so far already belongs to the new stream.
     */
    static void startNextStream(long writtenMillis) {
        if (server != null) {
            streamNumber++;
            nextStreamBytes.set(toBytes(Math.max(0, writtenMillis)));
        }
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
            playFromMarkUntil = SystemClock.elapsedRealtime() + PLAY_FROM_MARK_MILLIS;
            nextStreamUntil = 0;
            playFromMarkMaxBytes = toFrameBytes(Math.max(BURST_BYTES,
                    maxMillis * OUTPUT_BYTES_PER_SECOND / 1000));
        }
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
        long lastAudioMillis = System.currentTimeMillis();
        HeldAudio held = new HeldAudio();

        while (server == httpServer) {
            byte[] chunk;
            try {
                chunk = liveQueue.poll(SILENCE_CHUNK_MILLIS, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }

            final long now = System.currentTimeMillis();
            if (chunk == START_MARK) {
                held.send(0);
                synchronized (history) {
                    markPosition = streamEnd;
                }
            } else if (chunk != null) {
                lastAudioMillis = now;
                held.add(chunk);
            } else if (now - lastAudioMillis >= SILENCE_AFTER_MILLIS) {
                held.add(silence);
            }

            final int nextBytes = nextStreamBytes.getAndSet(-1);
            if (nextBytes >= 0) {
                held.send(nextBytes);
                endStream();
            }
            held.send(maxHeldBytes);
        }
    }

    private static void endStream() {
        Client[] targets;
        synchronized (history) {
            markPosition = streamEnd;
            nextStreamStart = streamEnd;
            nextStreamUntil = Long.MAX_VALUE;
            nextStreamTime = SystemClock.elapsedRealtime();
            targets = clients.toArray(new Client[0]);
            // Audio queued from now on belongs to the next stream.
            clients.clear();
        }
        for (Client client : targets) {
            offerDroppingOldest(client.queue, STREAM_END);
        }
    }

    private static void broadcast(byte[] chunk) {
        Client[] targets;
        synchronized (history) {
            history.addLast(chunk);
            streamEnd += chunk.length;
            while (streamEnd - historyStart > HISTORY_BYTES) {
                historyStart += history.removeFirst().length;
            }
            targets = clients.toArray(new Client[0]);
        }

        for (Client client : targets) {
            offerDroppingOldest(client.queue, chunk);
        }
    }

    private static void handle(LocalHttpServer.Request request, Socket socket, OutputStream output)
            throws IOException {
        if (COVER_PATH.equals(request.path())) {
            sendCover(output);
        } else if (getStreamPath().equals(request.path())) {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
            socket.setTcpNoDelay(true);
            socket.setSendBufferSize(SEND_BUFFER_BYTES);
            try {
                sendStream(new BufferedOutputStream(output, OUTPUT_BUFFER_BYTES),
                        "HEAD".equalsIgnoreCase(request.method()));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        } else if (request.path().startsWith(STREAM_PATH_PREFIX)) {
            // The track was skipped before the speaker got to it. It goes on with the next stream.
            writeHead(output, STATUS_OK, "Content-Type: audio/wav", "Cache-Control: no-cache, no-store");
            output.write(wavHeader());
            output.write(new byte[SILENCE_CHUNK_BYTES]);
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

    private static void sendStream(OutputStream output, boolean isHead) throws IOException, InterruptedException {
        writeHead(output, STATUS_OK, "Content-Type: audio/wav", "Cache-Control: no-cache, no-store");
        if (isHead) {
            output.flush();
            return;
        }

        Client client = new Client();
        final int clientStreamNumber = streamNumber;
        final long connectTime = SystemClock.elapsedRealtime();
        final boolean isNextStream;
        byte[][] burst;
        final long burstStart;
        final long burstEnd;
        long position;
        synchronized (history) {
            isNextStream = connectTime < nextStreamUntil;
            final long firstByte;
            if (isNextStream) {
                nextStreamUntil = Math.min(nextStreamUntil, connectTime + PLAY_FROM_MARK_MILLIS);
                firstByte = nextStreamStart;
                final long waitedMillis = connectTime - nextStreamTime;
                final long readyMillis = (streamEnd - firstByte) * 1000 / OUTPUT_BYTES_PER_SECOND;
                Logger.printDebug(() -> "Speaker connected to the next track after " + waitedMillis
                        + " ms, audio ready: " + readyMillis + " ms");
            } else if (connectTime < playFromMarkUntil) {
                firstByte = Math.max(markPosition, streamEnd - playFromMarkMaxBytes);
            } else {
                firstByte = streamEnd - BURST_BYTES;
            }
            burstStart = Math.max(firstByte, historyStart);
            burstEnd = streamEnd;
            position = historyStart;
            burst = history.toArray(new byte[0][]);
            clients.add(client);
        }
        latestClient = client;

        try {
            output.write(wavHeader());
            // Start with silence, so the speaker always gets a full burst. Not between tracks, where
            // the silence is heard and the speaker still plays the previous track.
            final long silenceBytes = isNextStream ? 0 : Math.max(0, burstBytes - (burstEnd - burstStart));
            if (silenceBytes > 0) {
                write(client, output, new byte[(int) silenceBytes], 0);
            }
            for (byte[] chunk : burst) {
                // The first byte can be in the middle of a chunk.
                final long skip = burstStart - position;
                if (skip < chunk.length) {
                    write(client, output, chunk, (int) Math.max(0, skip));
                }
                position += chunk.length;
            }
            output.flush();

            while (server != null) {
                byte[] chunk = client.queue.poll(CLIENT_IDLE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                if (chunk == null) {
                    return;
                }
                if (chunk == STREAM_END) {
                    output.flush();
                    return;
                }
                write(client, output, chunk, 0);
                if (client.queue.isEmpty()) {
                    output.flush();
                }
            }
        } finally {
            clients.remove(client);
            if (isNextStream && SystemClock.elapsedRealtime() - connectTime < PLAY_FROM_MARK_MILLIS) {
                synchronized (history) {
                    // The speaker only looked at the stream, and connects again to play it.
                    if (nextStreamUntil != 0 && clientStreamNumber == streamNumber) {
                        nextStreamUntil = Long.MAX_VALUE;
                    }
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
