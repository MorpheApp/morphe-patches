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
import java.util.concurrent.Callable;
import java.util.concurrent.Future;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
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
    @Nullable
    private Window current;
    @Nullable
    private Future<?> fill;
    private volatile boolean closed;

    CastReadAhead(boolean video) {
        maxBytes = video ? MAX_VIDEO_BYTES : MAX_AUDIO_BYTES;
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
            synchronized (this) {
                if (closed) {
                    throw new IOException("Cast buffer closed");
                }
                if (current == null || current.source != source
                        || position < current.start || position >= current.end) {
                    cancelFill();
                    final long length = Math.min(source.length() - position, Math.max(end - position, windowBytes));
                    current = new Window(source, itag, position, (int) length);
                    // Each fill has its own thread. A stalled network read does not end when it is
                    // interrupted, and must not delay the range that replaces it.
                    fill = Utils.submitOnBackgroundThread(current);
                    notifyAll();
                }
                window = current;
            }
            final long next = Math.min(window.end, end);
            final long delivered = window.send(output, position, next);
            if (delivered < next) {
                // An overlapping seek, a track switch or a failed fill. Resume exactly where
                // the response stopped, without duplicating bytes already sent to the receiver.
                source.write(output, delivered, end - delivered);
                return;
            }
            position = next;
        }
    }

    private void cancelFill() {
        if (fill != null) {
            fill.cancel(true);
            fill = null;
        }
    }

    /**
     * Frees the buffer. Requests that wait for it end with an exception.
     */
    @Override
    public synchronized void close() {
        closed = true;
        current = null;
        cancelFill();
        notifyAll();
    }

    // The fill only appends. Readers can write a published prefix to a socket without
    // holding the monitor, even while the fill is adding more data.
    private final class Window extends OutputStream implements Callable<Void> {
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
        public Void call() {
            try {
                final long startTime = System.currentTimeMillis();
                source.write(this, start, bytes.length);
                Logger.printDebug(() -> "Cast buffer of itag " + itag + " filled from " + start + " with "
                        + bytes.length + " bytes in " + (System.currentTimeMillis() - startTime) + "ms");
            } catch (IOException ex) {
                // Replaced, closed, or failed. A failure is not final, as the waiting request asks again.
                Logger.printDebug(() -> "Cast buffer of itag " + itag + " stopped filling from " + start
                        + ": " + ex.getMessage());
            } catch (Exception ex) {
                Logger.printException(() -> "Cast buffer fill failure", ex);
            } finally {
                synchronized (CastReadAhead.this) {
                    if (available < bytes.length && current == this) {
                        current = null;
                        CastReadAhead.this.notifyAll();
                    }
                }
            }
            return null;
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
