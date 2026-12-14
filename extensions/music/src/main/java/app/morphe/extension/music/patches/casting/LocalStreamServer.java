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
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.cast.LocalHttpServer;

/**
 * HTTP server on the phone that the speaker plays from. It streams the audio as an endless WAV file.
 * <p>
 * The speaker plays a few seconds behind the phone, as it buffers the stream. To play from a seek or
 * the start of a track without the audio still buffered on the speaker, the stream is marked where
 * that audio starts and the speaker loads the stream again, which then begins at the mark.
 */
final class LocalStreamServer {

    private static final String STREAM_PATH = "live.wav";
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

    private LocalStreamServer() {
    }

    /**
     * Starts the server on the network of the speaker.
     */
    static synchronized void start(String speakerIp) throws IOException {
        stop();

        LocalHttpServer httpServer = new LocalHttpServer(InetAddress.getByName(speakerIp), null,
                "morphe-casting-stream", LocalStreamServer::handle);
        server = httpServer;
        new Thread(() -> pumpLoop(httpServer), "morphe-casting-pump").start();
    }

    static synchronized void stop() {
        final LocalHttpServer httpServer = server;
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
        final LocalHttpServer httpServer = server;
        return httpServer == null ? null : httpServer.getUrl(STREAM_PATH);
    }

    /**
     * @param version Changes the URL for each cover, as speakers cache images by their URL.
     */
    @Nullable
    static String getCoverUrl(int version) {
        final LocalHttpServer httpServer = server;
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
        final Client client = latestClient;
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

        final byte[] silence = new byte[SILENCE_CHUNK_BYTES];
        long lastAudioMillis = System.currentTimeMillis();

        while (server == httpServer) {
            final byte[] chunk;
            try {
                chunk = liveQueue.poll(SILENCE_CHUNK_MILLIS, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }

            final long now = System.currentTimeMillis();
            if (chunk == START_MARK) {
                synchronized (history) {
                    markPosition = streamEnd;
                }
            } else if (chunk != null) {
                lastAudioMillis = now;
                broadcast(chunk);
            } else if (now - lastAudioMillis >= SILENCE_AFTER_MILLIS) {
                broadcast(silence);
            }
        }
    }

    private static void broadcast(byte[] chunk) {
        final Client[] targets;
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
        } else if (STREAM_PATH.equals(request.path())) {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
            socket.setTcpNoDelay(true);
            socket.setSendBufferSize(SEND_BUFFER_BYTES);
            try {
                sendStream(new BufferedOutputStream(output, OUTPUT_BUFFER_BYTES),
                        "HEAD".equalsIgnoreCase(request.method()));
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        } else {
            writeHead(output, STATUS_NOT_FOUND);
        }
    }

    private static void sendCover(OutputStream output) throws IOException {
        final byte[] cover = coverArt;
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

        final Client client = new Client();
        final byte[][] burst;
        final long burstStart;
        final long burstEnd;
        long position;
        synchronized (history) {
            final boolean fromMark = SystemClock.elapsedRealtime() < playFromMarkUntil;
            final long firstByte = fromMark
                    ? Math.max(markPosition, streamEnd - playFromMarkMaxBytes)
                    : streamEnd - BURST_BYTES;
            burstStart = Math.max(firstByte, historyStart);
            burstEnd = streamEnd;
            position = historyStart;
            burst = history.toArray(new byte[0][]);
            clients.add(client);
        }
        latestClient = client;

        try {
            output.write(wavHeader());
            // Start with silence, so the speaker always gets a full burst.
            final long silenceBytes = Math.max(0, BURST_BYTES - (burstEnd - burstStart));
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
                final byte[] chunk = client.queue.poll(CLIENT_IDLE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                if (chunk == null) {
                    return;
                }
                write(client, output, chunk, 0);
                if (client.queue.isEmpty()) {
                    output.flush();
                }
            }
        } finally {
            clients.remove(client);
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
        final ByteBuffer header = ByteBuffer.allocate(WAV_HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN);
        header.put("RIFF".getBytes(StandardCharsets.US_ASCII)).putInt(WAV_UNKNOWN_SIZE);
        header.put("WAVEfmt ".getBytes(StandardCharsets.US_ASCII)).putInt(WAV_FMT_CHUNK_BYTES);
        header.putShort(WAV_FORMAT_PCM).putShort((short) OUTPUT_CHANNELS);
        header.putInt(OUTPUT_SAMPLE_RATE).putInt(OUTPUT_BYTES_PER_SECOND);
        header.putShort((short) OUTPUT_BYTES_PER_FRAME).putShort((short) OUTPUT_BITS_PER_SAMPLE);
        header.put("data".getBytes(StandardCharsets.US_ASCII)).putInt(WAV_UNKNOWN_SIZE);
        return header.array();
    }
}
