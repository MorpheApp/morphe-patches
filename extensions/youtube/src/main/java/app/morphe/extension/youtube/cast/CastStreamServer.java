/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5484
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.cast;

import androidx.annotation.Nullable;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.cast.LocalHttpServer;
import app.morphe.extension.shared.requests.Requester;

/**
 * Serves media to the Cast device over HTTP, with byte ranges and CORS.
 * <p>
 * DASH requests can share a short read-ahead buffer in memory. Single files are served on demand.
 * <p>
 * The receiver needs ranges for single files, as it reads the index at the start or the end of the file,
 * and CORS for DASH, as its player fetches the segments with scripts from another origin.
 */
final class CastStreamServer implements Closeable {

    /**
     * Bytes of a resource, written for a range.
     */
    interface Source {
        long length();

        String contentType();

        void write(OutputStream output, long start, long count) throws IOException;
    }

    static final String MANIFEST_PATH = "manifest.mpd";
    static final String MP4_PATH = "media.mp4";
    static final String FILE_PATH = "file.mp4";
    private static final String STREAM_PATH_PREFIX = "stream/";
    private static final String CAPTIONS_PATH_PREFIX = "captions/";
    private static final String VTT_CONTENT_TYPE = "text/vtt";
    /**
     * Captions without cues, for captions that could not be fetched.
     */
    private static final byte[] EMPTY_VTT = "WEBVTT\n\n".getBytes(StandardCharsets.UTF_8);
    private static final int UPSTREAM_TIMEOUT_MILLISECONDS = 20_000;
    private static final int BUFFER_SIZE = 64 * 1024;
    /**
     * Largest range asked from YouTube at once, so a receiver that stops reading costs little.
     */
    private static final long UPSTREAM_CHUNK_BYTES = 4L * 1024 * 1024;

    static String streamPath(int itag) {
        return STREAM_PATH_PREFIX + itag;
    }

    static String captionsPath(int index) {
        return CAPTIONS_PATH_PREFIX + index + ".vtt";
    }

    private final Map<String, Source> sources = new ConcurrentHashMap<>();
    private final LocalHttpServer server;
    @Nullable
    private CastReadAhead videoBuffer;
    @Nullable
    private CastReadAhead audioBuffer;

    /**
     * Serves only on the network of the Cast device, and only to it.
     */
    CastStreamServer(InetAddress castDevice) throws IOException {
        server = new LocalHttpServer(castDevice, castDevice, "Morphe cast server", this::serve);
    }

    void put(String path, Source source) {
        sources.put(path, source);
    }

    /**
     * Serves the streams of a video, and stops serving the media of the previous video.
     *
     * @param readAhead If the streams are buffered ahead of the receiver.
     */
    synchronized void putStreams(String pathPrefix, CastStreams streams, boolean readAhead) {
        stopReadAhead();
        sources.clear();
        if (readAhead) {
            videoBuffer = new CastReadAhead(true);
            audioBuffer = new CastReadAhead(false);
        }
        for (CastStreams.Stream stream : streams.streams) {
            Source source = stream(stream, streams.userAgent);
            @Nullable CastReadAhead buffer = stream.isVideo() ? videoBuffer : audioBuffer;
            if (buffer != null) {
                source = buffer.wrap(source, stream, streams.durationSeconds);
            }
            put(pathPrefix + streamPath(stream.itag), source);
        }
    }

    /**
     * Frees the buffers. The buffered streams can no longer be requested.
     */
    synchronized void stopReadAhead() {
        if (videoBuffer != null) {
            videoBuffer.close();
            videoBuffer = null;
        }
        if (audioBuffer != null) {
            audioBuffer.close();
            audioBuffer = null;
        }
    }

    String getUrl(String path) {
        return server.getUrl(path);
    }

    private void serve(LocalHttpServer.Request request, Socket socket, OutputStream output) throws IOException {
        String method = request.method();
        if (method.equals("OPTIONS")) {
            writeHead(output, "204 No Content", null, 0, null);
            return;
        }
        @Nullable Source source = sources.get(request.path());
        if (source == null) {
            writeHead(output, LocalHttpServer.STATUS_NOT_FOUND, null, 0, null);
            return;
        }
        final boolean head = method.equals("HEAD");
        if (!head && !method.equals("GET")) {
            writeHead(output, "405 Method Not Allowed", null, 0, null);
            return;
        }

        final long length = source.length();
        @Nullable long[] bounds = parseRange(request.range(), length);
        Logger.printDebug(() -> "Cast request: " + request.path() + " " + request.range());
        if (bounds == null) {
            writeHead(output, LocalHttpServer.STATUS_OK, source.contentType(), length, null);
            bounds = new long[]{0, length - 1};
        } else {
            writeHead(output, "206 Partial Content", source.contentType(), bounds[1] - bounds[0] + 1,
                    "bytes " + bounds[0] + "-" + bounds[1] + "/" + length);
        }
        if (!head && length > 0) {
            source.write(output, bounds[0], bounds[1] - bounds[0] + 1);
        }
    }

    private static void writeHead(OutputStream output, String status, @Nullable String contentType,
                                  long contentLength, @Nullable String contentRange) throws IOException {
        List<String> headers = new ArrayList<>(Arrays.asList(
                "Content-Length: " + contentLength,
                "Accept-Ranges: bytes",
                "Access-Control-Allow-Origin: *",
                "Access-Control-Allow-Headers: Range",
                "Access-Control-Expose-Headers: Content-Range, Content-Length"));
        if (contentType != null) {
            headers.add("Content-Type: " + contentType);
        }
        if (contentRange != null) {
            headers.add("Content-Range: " + contentRange);
        }
        LocalHttpServer.writeHead(output, status, headers.toArray(new String[0]));
    }

    /**
     * @return First and last byte of the range, or null to send the whole resource.
     */
    @Nullable
    static long[] parseRange(@Nullable String header, long length) {
        if (header == null || !header.startsWith("bytes=") || length == 0) {
            return null;
        }
        String spec = header.substring("bytes=".length());
        final int comma = spec.indexOf(',');
        if (comma >= 0) {
            spec = spec.substring(0, comma);
        }
        final int dash = spec.indexOf('-');
        if (dash < 0) {
            return null;
        }
        try {
            String first = spec.substring(0, dash).trim();
            String last = spec.substring(dash + 1).trim();
            if (first.isEmpty()) {
                final long suffix = Long.parseLong(last);
                return new long[]{Math.max(0, length - suffix), length - 1};
            }
            final long start = Long.parseLong(first);
            final long end = last.isEmpty() ? length - 1 : Math.min(Long.parseLong(last), length - 1);
            return start <= end ? new long[]{start, end} : null;
        } catch (NumberFormatException ex) {
            Logger.printInfo(() -> "Invalid range: " + header, ex);
            return null;
        }
    }

    @Override
    public synchronized void close() throws IOException {
        stopReadAhead();
        sources.clear();
        server.close();
    }

    /**
     * Fixed bytes, such as the manifest.
     */
    static Source bytes(byte[] data, String contentType) {
        return new Source() {
            @Override
            public long length() {
                return data.length;
            }

            @Override
            public String contentType() {
                return contentType;
            }

            @Override
            public void write(OutputStream output, long start, long count) throws IOException {
                output.write(data, (int) start, (int) count);
            }
        };
    }

    static Source file(File file, String contentType) {
        return new Source() {
            @Override
            public long length() {
                return file.length();
            }

            @Override
            public String contentType() {
                return contentType;
            }

            @Override
            public void write(OutputStream output, long start, long count) throws IOException {
                try (RandomAccessFile input = new RandomAccessFile(file, "r")) {
                    input.seek(start);
                    byte[] buffer = new byte[BUFFER_SIZE];
                    long remaining = count;
                    while (remaining > 0) {
                        final int read = input.read(buffer, 0, (int) Math.min(buffer.length, remaining));
                        if (read < 0) {
                            return;
                        }
                        output.write(buffer, 0, read);
                        remaining -= read;
                    }
                }
            }
        };
    }

    /**
     * A YouTube stream, passed through.
     */
    private static Source stream(CastStreams.Stream stream, String userAgent) {
        return new Source() {
            @Override
            public long length() {
                return stream.contentLength;
            }

            @Override
            public String contentType() {
                return stream.mimeType;
            }

            @Override
            public void write(OutputStream output, long start, long count) throws IOException {
                copyUpstream(stream.url, userAgent, start, count, output, null);
            }
        };
    }

    /**
     * YouTube captions as WebVTT, which the receiver shows. Fetched once, when first asked for.
     */
    static Source captions(String url, String userAgent) {
        return new Source() {
            @Nullable
            private byte[] data;

            private synchronized byte[] data() {
                if (data == null) {
                    data = fetchCaptions(url, userAgent);
                }
                return data;
            }

            @Override
            public long length() {
                return data().length;
            }

            @Override
            public String contentType() {
                return VTT_CONTENT_TYPE;
            }

            @Override
            public void write(OutputStream output, long start, long count) throws IOException {
                output.write(data(), (int) start, (int) count);
            }
        };
    }

    private static byte[] fetchCaptions(String url, String userAgent) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url.replaceAll("&fmt=[^&]*", "") + "&fmt=vtt").openConnection();
            connection.setConnectTimeout(UPSTREAM_TIMEOUT_MILLISECONDS);
            connection.setReadTimeout(UPSTREAM_TIMEOUT_MILLISECONDS);
            connection.setRequestProperty("User-Agent", userAgent);
            final int code = connection.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                Logger.printInfo(() -> "Captions request failed with HTTP " + code);
                return EMPTY_VTT;
            }
            byte[] data = Requester.parseBytes(connection);
            return data.length > 0 ? data : EMPTY_VTT;
        } catch (IOException ex) {
            Logger.printInfo(() -> "Captions request failed", ex);
            return EMPTY_VTT;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    interface Patcher {
        /**
         * Changes bytes before they are written.
         *
         * @param position Offset of {@code buffer[0]} in the upstream resource.
         */
        void patch(byte[] buffer, int length, long position);
    }

    /**
     * Copies a range of a YouTube stream, in chunks.
     */
    static void copyUpstream(String url, String userAgent, long start, long count, OutputStream output,
                             @Nullable Patcher patcher) throws IOException {
        byte[] buffer = new byte[BUFFER_SIZE];
        long position = start;
        final long end = start + count;
        while (position < end) {
            final long chunkEnd = Math.min(end, position + UPSTREAM_CHUNK_BYTES);
            final long chunkStart = position;
            HttpURLConnection connection = openUpstream(url, userAgent, position, chunkEnd - 1);
            try (InputStream input = connection.getInputStream()) {
                int read;
                while (position < chunkEnd
                        && (read = input.read(buffer, 0, (int) Math.min(buffer.length, chunkEnd - position))) > 0) {
                    if (patcher != null) {
                        patcher.patch(buffer, read, position);
                    }
                    output.write(buffer, 0, read);
                    position += read;
                }
                if (position == chunkStart) {
                    throw new IOException("Empty response for stream range at " + position);
                }
            } finally {
                connection.disconnect();
            }
        }
    }

    static byte[] readUpstream(String url, String userAgent, long start, long end) throws IOException {
        HttpURLConnection connection = openUpstream(url, userAgent, start, end);
        try (InputStream input = connection.getInputStream()) {
            byte[] data = new byte[(int) (end - start + 1)];
            int offset = 0;
            int read;
            while (offset < data.length && (read = input.read(data, offset, data.length - offset)) > 0) {
                offset += read;
            }
            if (offset != data.length) {
                throw new IOException("Short read from stream: " + offset + " of " + data.length);
            }
            return data;
        } finally {
            connection.disconnect();
        }
    }

    private static HttpURLConnection openUpstream(String url, String userAgent, long start, long end) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(UPSTREAM_TIMEOUT_MILLISECONDS);
        connection.setReadTimeout(UPSTREAM_TIMEOUT_MILLISECONDS);
        connection.setRequestProperty("User-Agent", userAgent);
        connection.setRequestProperty("Range", "bytes=" + start + "-" + end);
        final int code = connection.getResponseCode();
        // A whole stream instead of the range only has the right bytes for a range at the start.
        if (code != HttpURLConnection.HTTP_PARTIAL && (code != HttpURLConnection.HTTP_OK || start != 0)) {
            connection.disconnect();
            throw new IOException("Stream request failed with HTTP " + code);
        }
        return connection;
    }
}
