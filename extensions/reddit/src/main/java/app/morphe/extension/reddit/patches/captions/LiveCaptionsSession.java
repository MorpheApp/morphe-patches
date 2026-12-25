/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6988
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches.captions;

import android.media.AudioTrack;
import android.os.Handler;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;

import androidx.annotation.Nullable;

import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;

import app.morphe.extension.assistant.captions.CaptionEngine;
import app.morphe.extension.assistant.captions.CaptionEngines;
import app.morphe.extension.shared.Logger;

/**
 * One run of a caption engine for one audio track. The audio thread only adds sound to a queue,
 * and a worker thread converts it and writes it to the pipe the engine reads.
 */
final class LiveCaptionsSession {

    /**
     * Sound copied from the player.
     */
    static final class AudioChunk {
        final ByteBuffer data;
        final int size;
        final int sampleRate;
        final int channelCount;
        final int encoding;

        AudioChunk(ByteBuffer source, int sampleRate, int channelCount, int encoding) {
            size = source.remaining();
            data = ByteBuffer.allocate(size).order(source.order());
            data.put(source.duplicate()).flip();
            this.sampleRate = sampleRate;
            this.channelCount = channelCount;
            this.encoding = encoding;
        }
    }

    /**
     * Sound that waits for a session to start.
     */
    static final class TrackBuffer {
        private final ArrayDeque<AudioChunk> chunks = new ArrayDeque<>();
        private long bufferedBytes;

        void addDropOldest(AudioChunk chunk, long maxBytes) {
            chunks.addLast(chunk);
            bufferedBytes += chunk.size;
            while (bufferedBytes > maxBytes && !chunks.isEmpty()) {
                bufferedBytes -= chunks.removeFirst().size;
            }
        }

        void addDropNewest(AudioChunk chunk, long maxBytes) {
            if (bufferedBytes + chunk.size <= maxBytes) {
                chunks.addLast(chunk);
                bufferedBytes += chunk.size;
            }
        }
    }

    private static final int OUT_CHUNK_BYTES = 3200; // 100 ms of 16 kHz mono 16-bit PCM
    private static final long PACE_REFILL_BYTES_PER_MS = 48L; // 1.5x of 32 bytes/ms real time
    private static final long PACE_MAX_BUDGET_BYTES = 9600L; // 300 ms of 16 kHz mono 16-bit PCM

    final WeakReference<AudioTrack> trackRef;
    final CaptionEngine engine;
    private final long queueMaxBytes;
    private final Handler mainHandler;

    volatile boolean aborted;

    // Main thread only.
    /**
     * Changes when the engine is started again, so results of an older run are ignored.
     */
    int engineRunId;
    boolean restartedForLanguage;
    boolean gotAnyText;
    String locale;
    @Nullable
    private Runnable restartTimeout;

    // Guarded by queueLock.
    private final Object queueLock = new Object();
    private final ArrayDeque<AudioChunk> queue = new ArrayDeque<>();
    private long bufferedBytes;
    private boolean inputClosed;
    private boolean pausedForRestart;
    @Nullable
    private Thread worker;
    @Nullable
    private ParcelFileDescriptor writeFd;
    /**
     * Pipe the worker did not switch to yet.
     */
    @Nullable
    private ParcelFileDescriptor pendingFd;

    // Worker thread only.
    @Nullable
    private FileOutputStream output;
    private final byte[] outChunk = new byte[OUT_CHUNK_BYTES];
    private int outLength;
    private long paceBudgetBytes;
    private long paceUpdatedMs;

    LiveCaptionsSession(
            WeakReference<AudioTrack> trackRef,
            CaptionEngine engine,
            String locale,
            ParcelFileDescriptor writeFd,
            long queueMaxBytes,
            Handler mainHandler) {
        this.trackRef = trackRef;
        this.engine = engine;
        this.locale = locale;
        this.writeFd = writeFd;
        this.pendingFd = writeFd;
        this.queueMaxBytes = queueMaxBytes;
        this.mainHandler = mainHandler;
    }

    void drainFrom(TrackBuffer source) {
        for (AudioChunk chunk : source.chunks) {
            enqueue(chunk);
        }
    }

    void enqueue(AudioChunk chunk) {
        synchronized (queueLock) {
            if (inputClosed || bufferedBytes + chunk.size > queueMaxBytes) {
                return;
            }
            queue.addLast(chunk);
            bufferedBytes += chunk.size;
            queueLock.notifyAll();
        }
    }

    void startWorker() {
        Thread thread = new Thread(this::runWorker, "auto-captions-audio");
        synchronized (queueLock) {
            worker = thread;
        }
        thread.start();
    }

    /**
     * Ends the sound, so the engine finishes after it recognized what is left.
     */
    void finishInput() {
        synchronized (queueLock) {
            inputClosed = true;
            queueLock.notifyAll();
        }
    }

    /**
     * Closes the pipe and keeps new sound in the queue until {@link #completeSwap}.
     */
    void beginSwap() {
        ParcelFileDescriptor oldFd;
        synchronized (queueLock) {
            pausedForRestart = true;
            oldFd = writeFd;
            writeFd = null;
            pendingFd = null;
            queueLock.notifyAll();
        }
        CaptionEngines.close(oldFd);
    }

    void completeSwap(ParcelFileDescriptor newWriteFd) {
        synchronized (queueLock) {
            if (!aborted) {
                pendingFd = newWriteFd;
                writeFd = newWriteFd;
                pausedForRestart = false;
                queueLock.notifyAll();
                return;
            }
        }
        CaptionEngines.close(newWriteFd);
    }

    void scheduleRestartTimeout(Runnable timeout, long delayMs) {
        cancelRestartTimeout();
        restartTimeout = timeout;
        mainHandler.postDelayed(timeout, delayMs);
    }

    void cancelRestartTimeout() {
        if (restartTimeout != null) {
            mainHandler.removeCallbacks(restartTimeout);
            restartTimeout = null;
        }
    }

    void abort(boolean stopEngine) {
        cancelRestartTimeout();
        ParcelFileDescriptor fd;
        Thread thread;
        synchronized (queueLock) {
            aborted = true;
            inputClosed = true;
            pausedForRestart = false;
            queue.clear();
            bufferedBytes = 0L;
            fd = writeFd;
            writeFd = null;
            pendingFd = null;
            thread = worker;
            worker = null;
            queueLock.notifyAll();
        }
        CaptionEngines.close(fd);
        if (thread != null) {
            thread.interrupt();
        }
        if (stopEngine) {
            engine.stop();
        }
    }

    private void runWorker() {
        PcmConverter converter = null;
        int converterRate = 0;
        try {
            while (true) {
                AudioChunk chunk;
                ParcelFileDescriptor newFd;
                synchronized (queueLock) {
                    while (!aborted && (pausedForRestart || (queue.isEmpty() && !inputClosed))) {
                        queueLock.wait();
                    }
                    chunk = queue.pollFirst();
                    if (aborted || chunk == null) {
                        break;
                    }
                    bufferedBytes -= chunk.size;
                    newFd = pendingFd;
                    pendingFd = null;
                }
                if (newFd != null) {
                    // The stream does not own the descriptor, which is closed with the pipe.
                    output = new FileOutputStream(newFd.getFileDescriptor());
                    outLength = 0;
                    paceBudgetBytes = PACE_MAX_BUDGET_BYTES;
                    paceUpdatedMs = SystemClock.elapsedRealtime();
                }
                if (converter == null || converterRate != chunk.sampleRate) {
                    converterRate = chunk.sampleRate;
                    converter = new PcmConverter(converterRate, this::writeSample);
                }
                converter.push(chunk.data, chunk.size, chunk.channelCount, chunk.encoding);
            }
            flushOutput();
        } catch (IOException ex) {
            // Expected if the engine closes its end of the pipe first.
            Logger.printDebug(() -> "Caption audio pipe closed: " + ex);
        } catch (InterruptedException ex) {
            Logger.printDebug(() -> "Caption audio worker stopped");
        } catch (Exception ex) {
            Logger.printException(() -> "runWorker failure", ex);
        } finally {
            ParcelFileDescriptor fd;
            synchronized (queueLock) {
                fd = writeFd;
                writeFd = null;
                pendingFd = null;
                worker = null;
            }
            CaptionEngines.close(fd);
        }
    }

    private void writeSample(float sample) throws IOException, InterruptedException {
        final short pcm = PcmConverter.toPcm16(sample);
        outChunk[outLength++] = (byte) pcm;
        outChunk[outLength++] = (byte) (pcm >>> 8);
        if (outLength == outChunk.length) {
            flushOutput();
        }
    }

    /**
     * Writes at most 1.5x as fast as the sound plays, also if a queue of older sound is left.
     */
    private void flushOutput() throws IOException, InterruptedException {
        final int length = outLength;
        outLength = 0;
        if (length == 0 || output == null) {
            return;
        }
        while (true) {
            final long now = SystemClock.elapsedRealtime();
            paceBudgetBytes = Math.min(PACE_MAX_BUDGET_BYTES,
                    paceBudgetBytes + (now - paceUpdatedMs) * PACE_REFILL_BYTES_PER_MS);
            paceUpdatedMs = now;
            synchronized (queueLock) {
                if (aborted || pausedForRestart) {
                    return;
                }
                if (paceBudgetBytes >= length) {
                    break;
                }
                final long deficit = length - paceBudgetBytes;
                queueLock.wait((deficit + PACE_REFILL_BYTES_PER_MS - 1) / PACE_REFILL_BYTES_PER_MS);
            }
        }
        try {
            output.write(outChunk, 0, length);
            paceBudgetBytes -= length;
        } catch (IOException ex) {
            synchronized (queueLock) {
                // The old pipe was closed to restart the engine.
                if (pausedForRestart || pendingFd != null) {
                    return;
                }
            }
            throw ex;
        }
    }
}
