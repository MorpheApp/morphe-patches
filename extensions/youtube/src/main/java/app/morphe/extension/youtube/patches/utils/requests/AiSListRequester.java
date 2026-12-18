/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/1972
 * https://github.com/MorpheApp/morphe-patches/pull/2763
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils.requests;

import android.util.AtomicFile;

import androidx.annotation.Nullable;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPInputStream;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Fetches the AiSList blocklist and warnlist raw text files from GitHub and stores them
 * in files of the app. Failure is silent (logged only) - the filter continues
 * to use the previous cache.
 *
 * <p>The lists are not settings, because the blocklist is over a megabyte and every save of
 * any setting writes the whole settings file again.
 */
public final class AiSListRequester {

    private static final String BLOCKLIST_URL =
            "https://raw.githubusercontent.com/Override92/AiSList/main/AiSList/aislist_blocklist.txt";
    private static final String WARNLIST_URL =
            "https://raw.githubusercontent.com/Override92/AiSList/main/AiSList/aislist_warnlist.txt";

    /** Refresh the cached list from GitHub raw after this long since last successful fetch. */
    public static final long REFRESH_CHECK_INTERVAL_MS = 4 * 60 * 60 * 1000L; // 4 hours.

    private static final int CONNECT_TIMEOUT_MS = 30_000;
    private static final int READ_TIMEOUT_MS = 30_000;
    private static final int MAX_RESPONSE_BYTES = 5 * 1024 * 1024; // 5 MB safety cap.

    private static final String BLOCKLIST_FILE_NAME = "morphe_aislist_blocklist.txt";
    private static final String WARNLIST_FILE_NAME = "morphe_aislist_warnlist.txt";

    /**
     * The text of both lists, and the number of channel handles of each.
     */
    public static final class Lists {
        public final String blocklist;
        public final String warnlist;
        public final int blocklistHandles;
        public final int warnlistHandles;

        private Lists(String blocklist, String warnlist) {
            this.blocklist = blocklist;
            this.warnlist = warnlist;
            blocklistHandles = countHandles(blocklist);
            warnlistHandles = countHandles(warnlist);
        }

        private static int countHandles(String list) {
            int count = 0;
            int lineStart = 0;
            while (lineStart < list.length()) {
                if (list.charAt(lineStart) == '@') count++;
                final int lineEnd = list.indexOf('\n', lineStart);
                if (lineEnd < 0) break;
                lineStart = lineEnd + 1;
            }
            return count;
        }
    }

    /**
     * The stored lists, or null until they are read from their files.
     */
    @Nullable
    private static volatile Lists lists;

    private AiSListRequester() {}

    /**
     * @return The stored lists, or null if their files are not read yet.
     */
    @Nullable
    public static Lists getLoadedLists() {
        return lists;
    }

    /**
     * @return The stored lists, read from their files on the first call.
     */
    public static Lists getLists() {
        Lists current = lists;
        if (current != null) return current;

        synchronized (AiSListRequester.class) {
            if (lists == null) {
                lists = new Lists(readList(BLOCKLIST_FILE_NAME), readList(WARNLIST_FILE_NAME));
            }
            return lists;
        }
    }

    private static AtomicFile listFile(String fileName) {
        return new AtomicFile(new File(Utils.getContext().getNoBackupFilesDir(), fileName));
    }

    private static String readList(String fileName) {
        try {
            return new String(listFile(fileName).readFully(), StandardCharsets.UTF_8);
        } catch (FileNotFoundException ex) {
            return ""; // Not fetched yet.
        } catch (IOException ex) {
            Logger.printException(() -> "Could not read " + fileName, ex);
            return "";
        }
    }

    private static void writeList(String fileName, String list) {
        AtomicFile file = listFile(fileName);
        FileOutputStream out = null;
        try {
            out = file.startWrite();
            out.write(list.getBytes(StandardCharsets.UTF_8));
            file.finishWrite(out);
        } catch (IOException ex) {
            if (out != null) file.failWrite(out);
            Logger.printException(() -> "Could not write " + fileName, ex);
        }
    }

    /**
     * Makes the lists available to a caller that does not run the filters, which are what
     * normally keep them fresh. Must be called off the main thread.
     *
     * <p>Waits for the fetch only when nothing is cached, because there is otherwise
     * something usable to answer with right away.
     */
    public static void fetchIfStale() {
        Utils.verifyOffMainThread();

        Lists current = getLists();
        if (current.blocklist.isEmpty() && current.warnlist.isEmpty()) {
            fetchAndStore();
        } else if (System.currentTimeMillis() - Settings.AISLIST_LAST_FETCH_MS.get()
                > REFRESH_CHECK_INTERVAL_MS) {
            Utils.runOnBackgroundThread(AiSListRequester::fetchAndStore);
        }
    }

    /**
     * Fetches both lists sequentially. Must be called off the main thread.
     * Persists whichever list succeeds and only advances the last-fetch timestamp
     * when at least one succeeded.
     */
    public static void fetchAndStore() {
        Utils.verifyOffMainThread();

        String block = fetch(BLOCKLIST_URL, false);
        String warn = fetch(WARNLIST_URL, true);

        if (block != null || warn != null) {
            synchronized (AiSListRequester.class) {
                Lists current = getLists();
                // An unchanged list keeps its text, so the filter does not parse it again.
                final boolean blocklistChanged = block != null && !block.equals(current.blocklist);
                final boolean warnlistChanged = warn != null && !warn.equals(current.warnlist);
                if (blocklistChanged) writeList(BLOCKLIST_FILE_NAME, block);
                if (warnlistChanged) writeList(WARNLIST_FILE_NAME, warn);
                if (blocklistChanged || warnlistChanged) {
                    lists = new Lists(blocklistChanged ? block : current.blocklist,
                            warnlistChanged ? warn : current.warnlist);
                }
            }
            // Also refreshes the stats of the settings, which show the number of channels.
            Settings.AISLIST_LAST_FETCH_MS.save(System.currentTimeMillis());
            Logger.printDebug(() -> "AiSList fetch stored" +
                    (block != null ? " blocklist=" + block.length() + "B" : "") +
                    (warn != null ? " warnlist=" + warn.length() + "B" : ""));
        } else {
            Logger.printDebug(() -> "AiSList fetch: both lists failed, keeping cached copy");
        }
    }

    @Nullable
    private static String fetch(String url, boolean disconnect) {
        HttpURLConnection connection = null;
        final long start = System.currentTimeMillis();
        try {
            connection = Requester.openConnection(url);
            connection.setFixedLengthStreamingMode(0);
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setRequestProperty("Accept-Encoding", "gzip");
            connection.setRequestProperty("User-Agent", "Morphe-AiSList");

            final int code = connection.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                Logger.printDebug(() -> "AiSList fetch response: " + code + " url: " + url);
                return null;
            }

            InputStream raw = connection.getInputStream();
            InputStream stream = "gzip".equalsIgnoreCase(connection.getContentEncoding())
                    ? new GZIPInputStream(raw)
                    : raw;

            StringBuilder sb = new StringBuilder(256 * 1024);
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                char[] buf = new char[8192];
                int read;
                while ((read = reader.read(buf)) >= 0) {
                    if (sb.length() + read > MAX_RESPONSE_BYTES) {
                        Logger.printException(() -> "AiSList response exceeded "
                                + MAX_RESPONSE_BYTES + " bytes: " + url);
                        return null;
                    }
                    sb.append(buf, 0, read);
                }
            }
            return sb.toString();
        } catch (Exception ex) {
            Logger.printInfo(() -> "AiSList fetch failed for url: " + url, ex);
            return null;
        } finally {
            if (disconnect && connection != null) connection.disconnect();
            Logger.printDebug(() -> "AiSList fetch took "
                    + (System.currentTimeMillis() - start) + "ms url: " + url);
        }
    }
}
