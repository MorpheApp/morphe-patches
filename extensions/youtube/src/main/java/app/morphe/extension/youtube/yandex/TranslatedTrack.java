/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.yandex;

import android.media.MediaDataSource;

import androidx.annotation.GuardedBy;
import androidx.annotation.Nullable;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.utils.StreamUtils;

/**
 * Downloads the parts of a track that play. The player could stream the url itself, but would not use the proxy
 * of the user, and would seek inaccurately (see {@link Mp3Layout}).
 */
public final class TranslatedTrack extends MediaDataSource {

    private static final int PAGE_BYTES = 256 * 1024;
    private static final int MAX_PAGES = 12;
    private static final int ATTEMPTS = 3;
    private static final int TIMEOUT_MILLISECONDS = 10_000;

    private final String url;
    private final Mp3Layout layout;
    private final long trackBytes;
    /**
     * If the track is of the whole video, and not only of its beginning.
     */
    private final boolean complete;
    private volatile boolean closed;
    @Nullable
    private volatile HttpURLConnection activeConnection;

    @GuardedBy("this")
    private final Map<Long, byte[]> pages = Utils.createSizeRestrictedMap(MAX_PAGES, true);

    private TranslatedTrack(String url, Mp3Layout layout, long trackBytes, boolean complete) {
        this.url = url;
        this.layout = layout;
        this.trackBytes = trackBytes;
        this.complete = complete;
    }

    /**
     * Blocks the calling thread.
     *
     * @param yandexUrl Url as Yandex gives it, also if a proxy server is used.
     */
    static TranslatedTrack open(String yandexUrl, boolean complete) throws IOException {
        String url = YandexServer.selected().audioUrl(yandexUrl);
        HttpURLConnection connection = openRange(url, 0, Mp3Layout.HEAD_BYTES);
        try {
            byte[] head = Requester.parseBytes(connection);
            // Such as "bytes 0-16383/6736941".
            String range = connection.getHeaderField("Content-Range");
            final long trackBytes = Long.parseLong(range.substring(range.lastIndexOf('/') + 1));
            return new TranslatedTrack(url, Mp3Layout.parse(head), trackBytes, complete);
        } catch (RuntimeException ex) {
            throw new IOException("Unexpected track", ex);
        } finally {
            connection.disconnect();
        }
    }

    /**
     * @return The same track for another reader, since a player closes its track.
     */
    public TranslatedTrack copy() {
        return new TranslatedTrack(url, layout, trackBytes, complete);
    }

    public boolean isComplete() {
        return complete;
    }

    public long getDurationMs() {
        return layout.durationMs(trackBytes);
    }

    @Override
    public long getSize() {
        return trackBytes - layout.audioOffset();
    }

    @Override
    public synchronized int readAt(long position, byte[] buffer, int offset, int size) throws IOException {
        if (position >= getSize()) {
            return -1;
        }
        if (size == 0) {
            return 0;
        }
        final long pageIndex = position / PAGE_BYTES;
        byte[] page = pages.get(pageIndex);
        if (page == null) {
            page = downloadPage(pageIndex);
            pages.put(pageIndex, page);
        }
        final int start = (int) (position % PAGE_BYTES);
        final int count = Math.min(size, page.length - start);
        System.arraycopy(page, start, buffer, offset, count);
        return count;
    }

    private byte[] downloadPage(long pageIndex) throws IOException {
        final long start = pageIndex * PAGE_BYTES;
        final int length = (int) Math.min(PAGE_BYTES, getSize() - start);
        for (int attempt = 1; ; attempt++) {
            if (closed) {
                throw new IOException("Closed");
            }
            HttpURLConnection connection = null;
            try {
                connection = openRange(url, layout.audioOffset() + start, length);
                activeConnection = connection;
                byte[] page = StreamUtils.readBytes(connection.getInputStream(), length);
                if (page.length != length) {
                    throw new IOException("Incomplete page: " + page.length + " of " + length);
                }
                return page;
            } catch (IOException ex) {
                if (attempt == ATTEMPTS) {
                    throw ex;
                }
                Logger.printInfo(() -> "Downloading the page of the track again: " + pageIndex, ex);
            } finally {
                activeConnection = null;
                if (connection != null) {
                    connection.disconnect();
                }
            }
        }
    }

    private static HttpURLConnection openRange(String url, long start, int length) throws IOException {
        HttpURLConnection connection = Requester.openConnection(url);
        connection.setConnectTimeout(TIMEOUT_MILLISECONDS);
        connection.setReadTimeout(TIMEOUT_MILLISECONDS);
        // The default user agent of Android has the model of the phone.
        connection.setRequestProperty("User-Agent", YandexBrowser.USER_AGENT);
        connection.setRequestProperty("Accept-Encoding", "identity");
        connection.setRequestProperty("Range", "bytes=" + start + "-" + (start + length - 1));
        final int statusCode = connection.getResponseCode();
        if (statusCode != HttpURLConnection.HTTP_PARTIAL) {
            connection.disconnect();
            throw new IOException("HTTP " + statusCode + " of the track");
        }
        return connection;
    }

    /**
     * Also ends a download that the player waits for. Must be called off the main thread.
     */
    @Override
    public void close() {
        closed = true;
        HttpURLConnection connection = activeConnection;
        if (connection != null) {
            connection.disconnect();
        }
    }
}
