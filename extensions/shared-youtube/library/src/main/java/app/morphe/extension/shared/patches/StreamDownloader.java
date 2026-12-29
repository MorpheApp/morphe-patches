/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.requests.Requester;

/**
 * Downloads a stream of a video to a file with range requests.
 */
public final class StreamDownloader {

    /**
     * Size of each range request. The server can send larger ranges slowly.
     */
    private static final long CHUNK_BYTES = 8L * 1024 * 1024;
    /**
     * Times a range request is tried before the download fails.
     */
    private static final int CHUNK_ATTEMPTS = 3;
    private static final int HTTP_TIMEOUT_MILLISECONDS = 20_000;
    private static final int BUFFER_SIZE = 64 * 1024;

    /**
     * Thrown by a {@link ProgressListener} to stop the download.
     */
    public static class CanceledException extends IOException {
    }

    public interface ProgressListener {
        void onDownloaded(int count) throws IOException;
    }

    private StreamDownloader() {
    }

    /**
     * Blocks the calling thread.
     */
    public static void download(String url, String userAgent, long length, File file,
                                ProgressListener listener) throws IOException {
        byte[] buffer = new byte[BUFFER_SIZE];
        try (RandomAccessFile output = new RandomAccessFile(file, "rw")) {
            output.setLength(0);
            long position = 0;
            int failures = 0;
            while (position < length) {
                final long chunkStart = position;
                final long chunkEnd = Math.min(length, position + CHUNK_BYTES) - 1;
                HttpURLConnection connection = null;
                try {
                    connection = Requester.openConnection(url);
                    connection.setConnectTimeout(HTTP_TIMEOUT_MILLISECONDS);
                    connection.setReadTimeout(HTTP_TIMEOUT_MILLISECONDS);
                    connection.setRequestProperty("User-Agent", userAgent);
                    connection.setRequestProperty("Range", "bytes=" + chunkStart + "-" + chunkEnd);
                    final int code = connection.getResponseCode();
                    if (code != HttpURLConnection.HTTP_PARTIAL
                            && (code != HttpURLConnection.HTTP_OK || chunkStart != 0)) {
                        throw new IOException("Response code: " + code);
                    }

                    output.seek(chunkStart);
                    try (InputStream input = connection.getInputStream()) {
                        int read;
                        while (position < length && (read = input.read(buffer)) > 0) {
                            final int count = (int) Math.min(read, length - position);
                            output.write(buffer, 0, count);
                            position += count;
                            listener.onDownloaded(count);
                        }
                    }
                    if (position == chunkStart) {
                        throw new IOException("Empty response");
                    }
                    failures = 0;
                } catch (CanceledException ex) {
                    throw ex;
                } catch (IOException ex) {
                    if (++failures >= CHUNK_ATTEMPTS) {
                        throw ex;
                    }
                    final long failedPosition = position;
                    Logger.printInfo(() -> "Retrying download of " + file.getName() + " at: " + failedPosition, ex);
                } finally {
                    if (connection != null) {
                        connection.disconnect();
                    }
                }
            }
        }
    }
}
