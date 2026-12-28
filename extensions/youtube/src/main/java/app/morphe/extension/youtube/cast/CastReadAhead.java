/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7235
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.cast;

import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.utils.DaemonThreads;
import app.morphe.extension.youtube.cast.CastStreamServer.Source;

/**
 * One forward range for the active video representation and another for audio. The receiver
 * gets bytes as they arrive, while the same upstream request continues past the segment end.
 * A seek or a change of quality replaces the range on the next media request.
 */
final class CastReadAhead implements Closeable {
    private static final int READ_AHEAD_SECONDS = 20;
    private static final int MAX_VIDEO_BYTES = 4 * 1024 * 1024;
    private static final int MAX_AUDIO_BYTES = 512 * 1024;
    private static final int MAX_HEADER_BYTES = 64 * 1024;

    private final int maxBytes;
    private final ExecutorService loader;
    @Nullable
    private Window current;
    @Nullable
    private Future<?> fill;
    private volatile boolean closed;

    CastReadAhead(boolean video) {
        maxBytes = video ? MAX_VIDEO_BYTES : MAX_AUDIO_BYTES;
        loader = DaemonThreads.newSingleThreadExecutor(video ? "Cast video buffer" : "Cast audio buffer");
    }

    Source wrap(Source source, CastStreams.Stream stream, double durationSeconds) {
        // Only combine adjacent ranges. Some indexes are at the end of the file.
        final long headerLength = stream.indexStart == stream.initEnd + 1
                ? stream.indexEnd + 1 : stream.initEnd + 1;
        // Estimate from the actual file size, as the advertised bitrate can be much higher.
        final int windowBytes = durationSeconds > 0
                ? (int) Math.min(maxBytes, READ_AHEAD_SECONDS * (source.length() / durationSeconds)) : 0;
        return new Source() {
            @Nullable
            private byte[] header;

            @Override
            public long length() {
                return source.length();
            }

            @Override
            public String contentType() {
                return source.contentType();
            }

            // The receiver often asks for the index and initialization bytes several times.
            // These probes must not evict the media buffer or start fetching unselected tracks.
            private synchronized byte[] header() throws IOException {
                if (header == null) {
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream((int) headerLength);
                    source.write(bytes, 0, headerLength);
                    header = bytes.toByteArray();
                }
                return header;
            }

            @Override
            public void write(OutputStream output, long start, long count) throws IOException {
                if (closed) {
                    throw new IOException("Cast buffer closed");
                }
                if (start + count <= headerLength && headerLength <= MAX_HEADER_BYTES && headerLength <= length()) {
                    output.write(header(), (int) start, (int) count);
                } else if (start < headerLength || (start >= stream.indexStart && start <= stream.indexEnd)
                        || count > maxBytes || windowBytes == 0) {
                    source.write(output, start, count);
                } else {
                    writeMedia(source, stream.itag, windowBytes, output, start, count);
                }
            }
        };
    }

    private void writeMedia(Source source, int itag, int windowBytes, OutputStream output,
                            long start, long count) throws IOException {
        final long end = start + count;
        long position = start;
        while (position < end) {
            Window window;
            final long ready;
            synchronized (this) {
                if (closed) {
                    throw new IOException("Cast buffer closed");
                }
                if (current == null || current.source != source
                        || position < current.start || position >= current.end) {
                    if (fill != null) {
                        // Discard queued fills and interrupt obsolete network reads after a seek.
                        fill.cancel(true);
                    }
                    final long length = Math.min(source.length() - position, Math.max(end - position, windowBytes));
                    current = new Window(source, itag, position, (int) length);
                    fill = loader.submit(current);
                    notifyAll();
                }
                window = current;
                ready = Math.max(0, Math.min(end, window.start + window.available) - position);
            }
            final long next = Math.min(window.end, end);
            final long begin = Logger.isDebugEnabled() ? System.nanoTime() : 0;
            final long delivered = window.send(output, position, next);
            if (delivered < next) {
                // An overlapping seek, a track switch or a failed fill. Resume exactly where
                // the response stopped, without duplicating bytes already sent to the receiver.
                source.write(output, delivered, end - delivered);
                return;
            }
            if (begin != 0) {
                final long rangeStart = position;
                Logger.printDebug(() -> "Cast buffer itag=" + itag + " start=" + rangeStart
                        + " bytes=" + (next - rangeStart) + " ready=" + ready
                        + " elapsedMs=" + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin));
            }
            position = next;
        }
    }

    @Override
    public synchronized void close() {
        closed = true;
        current = null;
        notifyAll();
        loader.shutdownNow();
    }

    // The loader only appends. Readers can write a published prefix to a socket without
    // holding the monitor, even while the loader is adding more data.
    private final class Window extends OutputStream implements Runnable {
        final Source source;
        final int itag;
        final long start;
        final long end;
        final byte[] bytes;
        private int available;

        Window(Source source, int itag, long start, int size) {
            this.source = source;
            this.itag = itag;
            this.start = start;
            end = start + size;
            bytes = new byte[size];
        }

        @Override
        public void run() {
            synchronized (CastReadAhead.this) {
                if (current != this) {
                    return;
                }
            }
            try {
                final long begin = Logger.isDebugEnabled() ? System.nanoTime() : 0;
                source.write(this, start, bytes.length);
                if (begin != 0) {
                    Logger.printDebug(() -> "Cast upstream itag=" + itag + " start=" + start
                            + " bytes=" + bytes.length + " elapsedMs="
                            + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin));
                }
            } catch (IOException ex) {
                Logger.printDebug(() -> "Cast buffer fill stopped at " + start + " (" + ex.getClass().getSimpleName() + ")");
            } catch (RuntimeException ex) {
                // An upstream exception message can include the signed stream URL.
                Logger.printException(() -> "Cast buffer fill failure: " + ex.getClass().getSimpleName());
            } finally {
                synchronized (CastReadAhead.this) {
                    if (available < bytes.length && current == this) {
                        current = null;
                        CastReadAhead.this.notifyAll();
                    }
                }
            }
        }

        @Override
        public void write(int value) throws IOException {
            write(new byte[]{(byte) value}, 0, 1);
        }

        @Override
        public void write(byte[] data, int offset, int count) throws IOException {
            synchronized (CastReadAhead.this) {
                if (current != this) {
                    throw new InterruptedIOException("Cast range replaced");
                }
                System.arraycopy(data, offset, bytes, available, count);
                available += count;
                CastReadAhead.this.notifyAll();
            }
        }

        long send(OutputStream output, long position, long limit) throws IOException {
            while (position < limit) {
                final int count;
                synchronized (CastReadAhead.this) {
                    while (position >= start + available) {
                        if (closed) {
                            throw new IOException("Cast buffer closed");
                        }
                        if (current != this) {
                            return position;
                        }
                        try {
                            CastReadAhead.this.wait();
                        } catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                            throw new InterruptedIOException("Cast request interrupted");
                        }
                    }
                    count = (int) (Math.min(limit, start + available) - position);
                }
                output.write(bytes, (int) (position - start), count);
                position += count;
            }
            return position;
        }
    }
}
