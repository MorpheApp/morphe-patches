/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3750
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import androidx.annotation.Nullable;

import java.io.BufferedInputStream;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import app.morphe.extension.music.patches.lyrics.LyricsDirectories;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;

/**
 * What the two reading dictionaries have in common: how they are fetched and how the settings row
 * hears about it. Where they are kept is {@link LyricsDirectories}' business.
 */
@SuppressWarnings("unused")
public final class RomanizationDictionary {

    private static final String DOWNLOAD_SUFFIX = ".part";
    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 30000;
    private static final int BUFFER_BYTES = 1 << 16;

    private static final int PROGRESS_STEP_PERCENT = 2;
    /** The waits before a failed request is sent again. */
    private static final long[] RETRY_WAIT_MS = {1000, 3000};
    /** A later request can succeed after these: timeout, too early and too many requests. */
    private static final Set<Integer> PASSING_CLIENT_ERRORS = Set.of(408, 425, 429);

    private RomanizationDictionary() {
    }

    @Nullable
    static File directory() {
        return LyricsDirectories.directory(LyricsDirectories.ROMAN_DICT);
    }

    static File requireDirectory() throws IOException {
        File directory = directory();
        if (directory == null) throw new IOException("no cache directory");
        return directory;
    }

    /**
     * Downloads an archive into the folder, unless an earlier attempt left it behind.
     */
    static File downloadArchive(String url, File directory, String name, Listener listener)
            throws IOException {
        File archive = new File(directory, name);
        if (!archive.isFile()) {
            download(url, archive, name, listener);
        }
        return archive;
    }

    /** Deletes an archive, and what an interrupted download of it left behind. */
    static void deleteArchive(File directory, String name) {
        Utils.deleteQuietly(new File(directory, name));
        Utils.deleteQuietly(new File(directory, name + DOWNLOAD_SUFFIX));
    }

    /** The unfinished table of {@code target}, which {@link #commit} puts in place. */
    static File buildingFile(File target) {
        return new File(target.getPath() + ".building");
    }

    static Writer tableWriter(File built) throws IOException {
        return new BufferedWriter(new OutputStreamWriter(
                new FileOutputStream(built), StandardCharsets.UTF_8), 1 << 16);
    }

    /**
     * Fetches a file under a name that says it is unfinished, so an interrupted
     * download is never mistaken for a whole file.
     */
    static void download(String url, File target, String reportedName, Listener listener)
            throws IOException {
        download(url, target, reportedName, listener, Long.MAX_VALUE);
    }

    /**
     * As {@link #download(String, File, String, Listener)}, refusing a file larger than
     * {@code maxBytes}. A user-supplied address is not a promise of a reasonable size, and a
     * stream with no length would otherwise fill the disk before anything could object.
     */
    static void download(String url, File target, String reportedName, Listener listener,
                         long maxBytes) throws IOException {
        download(url, target, reportedName, listener, maxBytes, () -> true);
    }

    /** @param isWanted Whether a failed download is still worth another try. */
    static void download(String url, File target, String reportedName, Listener listener,
                         long maxBytes, BooleanSupplier isWanted) throws IOException {
        withRetries(reportedName, isWanted, () -> {
            downloadAttempt(url, target, reportedName, listener, maxBytes);
            return null;
        });
    }

    /** A failure that another try would run into again. */
    static final class LastingFailure extends IOException {
        LastingFailure(String message) {
            super(message);
        }
    }

    interface Request<T> {
        T send() throws IOException;
    }

    /**
     * Tries again if a request fails for a reason that can pass, such as a connection that breaks
     * or a server that is busy.
     *
     * @param isWanted Whether the result is still needed.
     */
    static <T> T withRetries(String reportedName, BooleanSupplier isWanted, Request<T> request)
            throws IOException {
        for (long waitMs : RETRY_WAIT_MS) {
            try {
                return request.send();
            } catch (FileNotFoundException | LastingFailure ex) {
                throw ex;
            } catch (IOException ex) {
                if (!isWanted.getAsBoolean()) throw ex;
                Logger.printDebug(() -> "Trying to download " + reportedName + " again", ex);
            }
            try {
                Thread.sleep(waitMs);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException("download of " + reportedName + " was interrupted");
            }
        }
        return request.send();
    }

    private static void downloadAttempt(String url, File target, String reportedName,
                                        Listener listener, long maxBytes) throws IOException {
        File partial = new File(target.getPath() + DOWNLOAD_SUFFIX);
        HttpURLConnection connection = null;
        try {
            connection = openConnection(url, reportedName);

            long expected = connection.getContentLength();
            String encoding = connection.getContentEncoding();
            boolean compressed = encoding != null
                    && encoding.toLowerCase(Locale.ROOT).contains("gzip");
            if (expected > maxBytes) {
                throw new LastingFailure("download of " + reportedName + " is larger than "
                        + maxBytes + " bytes");
            }
            long written = 0;
            int lastPercent = -1;

            // A compressed response reports no length, so the file is named before the wait starts.
            if (expected <= 0) listener.onDownload(reportedName, 0);

            try (InputStream in = new BufferedInputStream(connection.getInputStream(),
                    BUFFER_BYTES);
                 OutputStream out = new FileOutputStream(partial)) {
                byte[] buffer = new byte[BUFFER_BYTES];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    written += read;
                    if (written > maxBytes) {
                        throw new LastingFailure("download of " + reportedName
                                + " is larger than " + maxBytes + " bytes");
                    }
                    out.write(buffer, 0, read);
                    if (expected > 0) {
                        int percent = (int) Math.min(100, written * 100 / expected);
                        if (percent - lastPercent >= PROGRESS_STEP_PERCENT || percent >= 100) {
                            lastPercent = percent;
                            listener.onDownload(reportedName, percent);
                        }
                    }
                }
                out.flush();
            }

            // A proxy can unpack the file and still send the length it had before.
            if (expected > 0 && !compressed && written < expected) {
                throw new IOException("download of " + reportedName + " was cut short: "
                        + written + " of " + expected + " bytes");
            }
            if (target.exists() && !target.delete()) {
                throw new LastingFailure("could not replace an earlier " + reportedName);
            }
            if (!partial.renameTo(target)) {
                throw new LastingFailure("could not put " + reportedName + " in place");
            }
            listener.onDownload(reportedName, 100);
        } finally {
            if (connection != null) connection.disconnect();
            if (partial.exists()) {
                Utils.deleteQuietly(partial);
            }
        }
    }

    /**
     * Opens a file that is there to be read.
     *
     * @throws FileNotFoundException If the server does not have the file.
     */
    static HttpURLConnection openConnection(String url, String reportedName) throws IOException {
        return openConnection(url, reportedName, null);
    }

    /** Follows redirects by hand so {@code redirectAllowed} can refuse an unwanted target. */
    static HttpURLConnection openConnection(String url, String reportedName,
                                            @Nullable Predicate<String> redirectAllowed)
            throws IOException {
        String current = url;
        int redirects = 0;
        while (true) {
            HttpURLConnection connection = Requester.openConnection(current);
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setRequestProperty("User-Agent", "MorpheMusic");
            connection.setRequestProperty("Accept-Encoding", "identity");
            connection.setInstanceFollowRedirects(false);

            final int status = connection.getResponseCode();
            if (status == Requester.HTTP_STATUS_CODE_SUCCESS) return connection;

            boolean redirect = status == HttpURLConnection.HTTP_MOVED_PERM
                    || status == HttpURLConnection.HTTP_MOVED_TEMP
                    || status == HttpURLConnection.HTTP_SEE_OTHER
                    || status == 307 || status == 308;
            String location = redirect ? connection.getHeaderField("Location") : null;
            connection.disconnect();
            if (!redirect || location == null || ++redirects > 5) {
                String message = "download of " + reportedName + " returned " + status;
                if (status == Requester.HTTP_STATUS_CODE_NOT_FOUND) {
                    throw new FileNotFoundException(message);
                }
                throw status >= 500 || PASSING_CLIENT_ERRORS.contains(status)
                        ? new IOException(message)
                        : new LastingFailure(message);
            }
            final String next;
            try {
                next = new URI(current).resolve(location).toString();
            } catch (Exception ex) {
                throw new LastingFailure("download of " + reportedName + " has a bad redirect");
            }
            if (redirectAllowed != null && !redirectAllowed.test(next)) {
                throw new LastingFailure("download of " + reportedName
                        + " redirected outside its allowed address");
            }
            current = next;
        }
    }

    /**
     * Reads a downloaded file, and gives how many entries it has.
     */
    interface Loader {
        int load(File file) throws Exception;
    }

    @Nullable
    static File wordDictionaryFile(String fileName) {
        File directory = LyricsDirectories.directory(LyricsDirectories.WORD_DICT);
        return directory == null ? null : new File(directory, fileName);
    }

    /**
     * Downloads a file of the word dictionaries unless it is already there, and loads it.
     */
    static void ensureWordDictionary(String url, String fileName, String reportedName,
                                     Listener listener, Loader loader) {
        Utils.runOnBackgroundThread(() -> {
            try {
                File target = wordDictionaryFile(fileName);
                if (target == null) {
                    throw new IOException("no dictionary directory");
                }
                if (target.exists()) {
                    listener.onDownload(reportedName, 100);
                } else {
                    listener.onDownload(reportedName, 0);
                    download(url, target, reportedName, listener);
                }
                listener.onReady(loader.load(target));
            } catch (Throwable ex) {
                // Large files can also fail with an out of memory error.
                Logger.printDebug(() -> "Could not load " + reportedName,
                        ex instanceof Exception e ? e : new RuntimeException(ex));
                listener.onFailed();
            }
        });
    }

    static void deleteWordDictionary(String fileName) {
        File file = wordDictionaryFile(fileName);
        if (file != null && file.exists()) {
            Utils.deleteQuietly(file);
        }
    }

    static void commit(File built, File target) throws IOException {
        if (target.exists() && !target.delete()) {
            throw new IOException("could not replace the earlier table");
        }
        if (!built.renameTo(target)) {
            throw new IOException("could not put the table in place");
        }
    }

    /** How the settings row follows along with a dictionary being fetched and built. */
    public interface Listener {
        void onDownload(String fileName, int percent);

        void onBuilding(int percent);

        void onReady(int entries);

        /** Only some of several dictionaries are ready, with this many entries. */
        default void onPartial(int entries, int failedCount) {
            onFailed();
        }

        void onFailed();
    }

    static final class Channel implements Listener {

        private volatile Listener to;
        private volatile String fileName;
        private volatile int percent;
        private volatile boolean building;

        /** Takes over as the listener, and is told where the build is if one is going. */
        void attach(Listener listener, boolean running) {
            to = listener;
            if (!running) return;
            if (building) {
                listener.onBuilding(percent);
            } else if (fileName != null) {
                listener.onDownload(fileName, percent);
            }
        }

        /** Let's go, because holding the listener past the build would keep its page alive. */
        void detach() {
            to = null;
            fileName = null;
            building = false;
        }

        @Override
        public void onDownload(String fileName, int percent) {
            this.fileName = fileName;
            this.percent = percent;
            this.building = false;
            Listener current = to;
            if (current != null) current.onDownload(fileName, percent);
        }

        @Override
        public void onBuilding(int percent) {
            this.percent = percent;
            this.building = true;
            Listener current = to;
            if (current != null) current.onBuilding(percent);
        }

        @Override
        public void onReady(int entries) {
            Listener current = to;
            if (current != null) current.onReady(entries);
        }

        @Override
        public void onPartial(int entries, int failedCount) {
            Listener current = to;
            if (current != null) current.onPartial(entries, failedCount);
        }

        @Override
        public void onFailed() {
            Listener current = to;
            if (current != null) current.onFailed();
        }
    }
}
