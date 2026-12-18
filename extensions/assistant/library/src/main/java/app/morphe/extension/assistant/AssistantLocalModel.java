/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.shared.settings.Setting.ImportExport;

import android.annotation.SuppressLint;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Process;
import android.os.storage.StorageManager;
import android.text.format.Formatter;

import androidx.annotation.Nullable;

import com.google.ai.edge.litertlm.Backend;
import com.google.ai.edge.litertlm.EmbeddingEngine;
import com.google.ai.edge.litertlm.EmbeddingEngineConfig;
import com.google.ai.edge.litertlm.EmbeddingOptions;
import com.google.ai.edge.litertlm.EmbeddingResponse;
import com.google.ai.edge.litertlm.Engine;
import com.google.ai.edge.litertlm.InputData;
import com.google.ai.edge.litertlm.LogSeverity;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.settings.search.AiSearchAvailability;

/**
 * Search that finds settings by meaning, for phones without Gemini Nano. An embedding model the
 * user downloads turns each setting and each query into a vector, run with LiteRT-LM, and the
 * settings with the closest vectors are the results. The LiteRT-LM native library is
 * downloaded with the model, so it adds nothing to the app for users who never download it.
 */
final class AssistantLocalModel {

    /**
     * A file to download, checked against its SHA-256.
     *
     * @param libraryName Native library to take out of the downloaded AAR, or null if the file is used as is.
     */
    private record DownloadFile(String url, String fileName, long sizeBytes, String sha256,
                                @Nullable String libraryName) {

        boolean isLibrary() {
            return libraryName != null;
        }
    }

    private static final String MAVEN_URL = "https://dl.google.com/android/maven2/";

    /**
     * LiteRT-LM of the same version as the Java classes the extension is built with
     * (litertlm in libs.versions.toml). Its native library includes the LiteRT runtime.
     */
    private static final DownloadFile LITERT_LM_LIBRARY = new DownloadFile(
            MAVEN_URL + "com/google/ai/edge/litertlm/litertlm-android/0.19.1/litertlm-android-0.19.1.aar",
            "litertlm-android-0.19.1.aar",
            21_200_360L,
            "341f66349ac962e0b6733b8da419b045a4834fca2f7db0bd13e049ce1cfcca72",
            "liblitertlm_jni.so");

    /**
     * Ungated Apache 2.0 model of the LiteRT community, pinned to a revision and checked against
     * the SHA-256 Hugging Face lists for the file. It knows many languages.
     */
    private static final DownloadFile MODEL = new DownloadFile(
            "https://huggingface.co/litert-community/embeddinggemma-2-text-270m-litert-lm/resolve/"
                    + "9be6e8b90982095dc05c2bd162e4b954ee4dbac7/embeddinggemma-2-text-270m.litertlm",
            "embeddinggemma-2-text-270m.litertlm",
            164_626_432L,
            "2d079ee2f6f066b1f368e8d7c819f55214eaef1d0513b312321901f30ab286fb",
            null);

    private static final DownloadFile[] DOWNLOAD_FILES = {LITERT_LM_LIBRARY, MODEL};

    /**
     * Saved once everything is downloaded. Changes when any download file changes, so an older
     * download is replaced.
     */
    private static final String INSTALL_ID = "embeddinggemma-2-text-270m/litertlm-0.19.1";

    /**
     * A setting to find. The text is what the model reads, and the key is given back in results.
     */
    record SearchDocument(String key, String text) {
    }

    record SearchHit(String key, float score) {
    }

    interface DownloadListener {
        void onProgress(int percent);

        void onVerifying();

        void onCompleted();

        /**
         * @param message Error text to show, or null if the user canceled.
         */
        void onFailed(@Nullable String message);

        /**
         * An automatic download stopped because the phone left its unmetered network.
         * What is downloaded so far is kept for the next try.
         */
        void onPaused();
    }

    interface PrepareListener {
        /**
         * Called while settings are added to the index the first time.
         */
        void onProgress(int percent);

        /**
         * Search is ready, or for {@link #indexInBackground} every setting is in the index.
         */
        void onReady();

        void onFailed();
    }

    interface SearchListener {
        /**
         * @param hits Best first.
         */
        void onResults(List<SearchHit> hits);

        void onError();
    }

    private static final StringSetting INSTALLED_MODEL =
            new StringSetting("morphe_settings_assistant_local_model", "", false, ImportExport.EXCLUDE);

    private static final String MODELS_DIRECTORY = "assistant_models";
    private static final String INDEX_FILE = "assistant_search_index.bin";
    private static final int INDEX_FILE_VERSION = 1;
    /**
     * The settings last given to {@link #indexInBackground}, so indexing can go on at the next
     * app start without the settings being open.
     */
    private static final String DOCUMENTS_FILE = "assistant_search_settings.bin";
    private static final int DOCUMENTS_FILE_VERSION = 1;
    /**
     * Bytes an automatic download fetches between checks that the network is still unmetered.
     */
    private static final long NETWORK_CHECK_INTERVAL_BYTES = 4L * 1024 * 1024;
    /**
     * New vectors are saved after this many, so indexing that is cut short does not start over.
     */
    private static final int INDEX_SAVE_INTERVAL = 100;
    /**
     * CPU threads of the engine that indexes settings in the background.
     */
    private static final int BACKGROUND_THREAD_COUNT = 1;
    private static final String PARTIAL_SUFFIX = ".part";
    /**
     * Room for the unpacked native library and for the phone to keep working.
     */
    private static final long FREE_SPACE_RESERVE_BYTES = 100L * 1024 * 1024;
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 30_000;
    private static final int DOWNLOAD_BUFFER_BYTES = 256 * 1024;
    private static final int MAX_SEARCH_HITS = 20;
    private static final int MAX_BUILTIN_HITS = 3;

    // Prompts EmbeddingGemma was trained with for search.
    private static final String DOCUMENT_PREFIX = "title: ";
    private static final String DOCUMENT_TEXT_SEPARATOR = " | text: ";
    private static final String QUERY_PREFIX = "task: search result | query: ";

    private static final ExecutorService DOWNLOAD_EXECUTOR =
            Executors.newSingleThreadExecutor(runnable -> newDaemonThread(runnable, "assistant-download"));
    /**
     * Loading the libraries, engine creation, indexing and searches run here, one at a time.
     */
    static final ExecutorService ENGINE_EXECUTOR =
            Executors.newSingleThreadExecutor(runnable -> newDaemonThread(runnable, "assistant-model"));

    // Download state. Written on the download thread, read on the main thread.
    private static volatile boolean downloading;
    private static volatile boolean downloadCancelRequested;
    private static volatile int downloadPercent = -1;
    private static volatile boolean downloadVerifying;
    /**
     * If the download stops when the phone leaves its unmetered network.
     */
    private static volatile boolean downloadAutomatic;
    private static volatile boolean downloadPaused;
    @Nullable
    private static DownloadListener downloadListener;

    // Search state. Only used on the main thread.
    private static boolean searchReady;
    private static boolean searchPreparing;
    private static boolean searchFailed;
    private static int searchPreparePercent = -1;
    private static boolean backgroundIndexing;
    /**
     * Changed by {@link #resetSearch()}, so a preparation started before it is ignored.
     */
    private static int searchGeneration;
    /**
     * The search that is waiting for the engine thread or running, or null if there is none.
     */
    @Nullable
    private static Future<?> pendingSearch;

    // Only used on the engine thread.
    private static boolean runtimeLoaded;
    @Nullable
    private static EmbeddingEngine engine;
    /**
     * Vectors of setting texts, saved in {@link #INDEX_FILE} so they are made only once.
     */
    @Nullable
    private static Map<String, float[]> vectorsByText;
    private static List<String> indexKeys = Collections.emptyList();
    private static float[][] indexVectors = new float[0][];

    private AssistantLocalModel() {
    }

    static Thread newDaemonThread(Runnable runnable, String name) {
        Thread thread = new Thread(runnable, name);
        thread.setDaemon(true);
        return thread;
    }

    /**
     * @return If this phone cannot run the search model.
     */
    static boolean isUnsupported() {
        return !AiSearchAvailability.isSupported();
    }

    /**
     * @return If everything is downloaded and checked.
     */
    static boolean isModelInstalled(Context context) {
        if (!hasInstalledModelSetting()) {
            return false;
        }
        for (DownloadFile file : DOWNLOAD_FILES) {
            if (isFileMissing(context, file)) {
                Logger.printInfo(() -> "Downloaded file is missing: " + file.fileName);
                INSTALLED_MODEL.save("");
                return false;
            }
        }
        return true;
    }

    static boolean hasInstalledModelSetting() {
        return INSTALL_ID.equals(INSTALLED_MODEL.get());
    }

    /**
     * @return Size of everything the download fetches.
     */
    static long getDownloadSizeBytes() {
        long total = 0;
        for (DownloadFile file : DOWNLOAD_FILES) {
            total += file.sizeBytes;
        }
        return total;
    }

    static String formatSize(Context context, long bytes) {
        return Formatter.formatShortFileSize(context, bytes);
    }

    static File getModelsDirectory(Context context) {
        return new File(context.getNoBackupFilesDir(), MODELS_DIRECTORY);
    }

    /**
     * @return The model file, or the native library taken out of an AAR. A library is named after
     * its AAR, so one of another version is never taken as downloaded.
     */
    static File getOutputFile(Context context, DownloadFile file) {
        return new File(getModelsDirectory(context), getOutputName(file));
    }

    /** @return The downloaded LiteRT-LM model file, or null when the model is not installed. */
    static File getModelFile(Context context) {
        return isModelInstalled(context) ? getOutputFile(context, MODEL) : null;
    }

    /** @return The file name of the downloaded model, used to version independent indexes. */
    static String getModelFileName() {
        return MODEL.fileName;
    }

    private static String getOutputName(DownloadFile file) {
        return file.isLibrary()
                ? file.fileName.replace(".aar", ".so")
                : file.fileName;
    }

    private static boolean isFileMissing(Context context, DownloadFile file) {
        File output = getOutputFile(context, file);
        return file.isLibrary() ? !output.isFile() : output.length() != file.sizeBytes;
    }

    private static File getIndexFile(Context context) {
        return new File(context.getNoBackupFilesDir(), INDEX_FILE);
    }

    private static File getDocumentsFile(Context context) {
        return new File(context.getNoBackupFilesDir(), DOCUMENTS_FILE);
    }

    /**
     * @return If the active network is missing, roaming, or metered (not unmetered Wi-Fi).
     */
    @SuppressLint("MissingPermission")
    static boolean isUnmeteredNetworkUnavailable(Context context) {
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        if (manager == null) {
            return true;
        }
        try {
            Network network = manager.getActiveNetwork();
            NetworkCapabilities capabilities = network != null
                    ? manager.getNetworkCapabilities(network)
                    : null;
            if (capabilities == null
                    || !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                return true;
            }
            boolean metered = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                    && (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !capabilities.hasCapability(
                            NetworkCapabilities.NET_CAPABILITY_TEMPORARILY_NOT_METERED));
            boolean roaming = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                    && !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING);
            return metered || roaming;
        } catch (SecurityException ex) {
            // The app has no network state permission.
            Logger.printException(() -> "isUnmeteredNetworkUnavailable failure", ex);
            return true;
        }
    }

    // region Download

    static boolean isDownloading() {
        return downloading;
    }

    static int getDownloadPercent() {
        return downloadPercent;
    }

    static boolean isDownloadVerifying() {
        return downloadVerifying;
    }

    /**
     * @param automatic If the download stops when the phone leaves its unmetered network.
     * @param listener  Called on the main thread, also after the settings are closed.
     */
    static void startDownload(Context context, boolean automatic, DownloadListener listener) {
        if (downloading) {
            return;
        }
        // The ABI of the native library to download.
        String abi = AiSearchAvailability.getSupportedAbi();
        if (abi == null) {
            return;
        }
        Context appContext = context.getApplicationContext();
        downloadListener = listener;
        downloading = true;
        downloadCancelRequested = false;
        downloadPercent = 0;
        downloadVerifying = false;
        downloadAutomatic = automatic;
        downloadPaused = false;
        DOWNLOAD_EXECUTOR.execute(() -> runDownload(appContext, abi));
    }

    static void cancelDownload() {
        if (downloading) {
            downloadCancelRequested = true;
        }
    }

    private static void runDownload(Context context, String abi) {
        File directory = getModelsDirectory(context);
        String failure;
        try {
            if (!directory.isDirectory() && !directory.mkdirs()) {
                throw new IOException("Could not create " + directory);
            }
            deleteOtherFiles(directory);
            deleteWeightCaches(context);

            long remaining = 0;
            for (DownloadFile file : DOWNLOAD_FILES) {
                if (isFileMissing(context, file)) {
                    remaining += file.sizeBytes - getPartialFile(directory, file).length();
                }
            }
            // LiteRT-LM writes a weight cache about the size of the model to the cache directory
            // the first time the engine starts.
            long needed = remaining + MODEL.sizeBytes + FREE_SPACE_RESERVE_BYTES;
            if (!hasEnoughStorage(context, directory, needed)) {
                finishDownload(String.format(Locale.getDefault(),
                        str("morphe_settings_assistant_model_no_space"), formatSize(context, needed)));
                return;
            }

            long totalBytes = getDownloadSizeBytes();
            long doneBytes = 0;
            for (DownloadFile file : DOWNLOAD_FILES) {
                if (isFileMissing(context, file)) {
                    if (!downloadFile(context, directory, file, abi, doneBytes, totalBytes)) {
                        finishDownload(downloadCancelRequested || downloadPaused
                                ? null
                                : str("morphe_settings_assistant_model_download_failed"));
                        return;
                    }
                }
                doneBytes += file.sizeBytes;
            }

            Logger.printInfo(() -> "Downloaded search model " + INSTALL_ID);
            Utils.runOnMainThread(() -> INSTALLED_MODEL.save(INSTALL_ID));
            finishDownload("");
            return;
        } catch (IOException ex) {
            // Network errors are expected. Partial files are kept so the next try resumes.
            Logger.printInfo(() -> "Model download failed", ex);
            failure = str("morphe_settings_assistant_model_download_failed");
        } catch (Exception ex) {
            Logger.printException(() -> "runDownload failure", ex);
            failure = str("morphe_settings_assistant_model_download_failed");
        }
        finishDownload(failure);
    }

    private static boolean hasEnoughStorage(Context context, File directory, long needed) {
        StorageManager storageManager = context.getSystemService(StorageManager.class);
        if (storageManager != null) {
            try {
                UUID storageUuid = storageManager.getUuidForPath(directory);
                if (storageManager.getAllocatableBytes(storageUuid) < needed) {
                    return false;
                }
                if (directory.getUsableSpace() < needed) {
                    storageManager.allocateBytes(storageUuid, needed);
                }
                return true;
            } catch (IOException ex) {
                Logger.printDebug(() -> "Could not allocate storage via StorageManager", ex);
            }
        }
        return directory.getUsableSpace() >= needed;
    }

    private static File getPartialFile(File directory, DownloadFile file) {
        return new File(directory, file.fileName + PARTIAL_SUFFIX);
    }

    /**
     * Downloads and checks one file, and takes the native library out of it if it is an AAR.
     *
     * @return False if the user canceled or the file does not match its checksum.
     */
    private static boolean downloadFile(Context context, File directory, DownloadFile file,
                                        String abi, long doneBytes, long totalBytes)
            throws Exception {
        File partial = getPartialFile(directory, file);
        long downloaded = partial.length();
        if (downloaded > file.sizeBytes) {
            deleteFile(partial);
            downloaded = 0;
        }
        if (downloaded < file.sizeBytes
                && !downloadRemaining(context, file, partial, downloaded, doneBytes, totalBytes)) {
            if (!downloadPaused) {
                deleteFile(partial);
            }
            return false;
        }

        if (file == MODEL) {
            downloadVerifying = true;
            postDownloadEvent(DownloadListener::onVerifying);
        }
        String sha256 = sha256(partial);
        if (!file.sha256.equalsIgnoreCase(sha256)) {
            Logger.printException(() -> file.fileName + " does not match its checksum: " + sha256);
            deleteFile(partial);
            return false;
        }

        File output = getOutputFile(context, file);
        if (file.libraryName != null) {
            extractLibrary(partial, "jni/" + abi + "/" + file.libraryName, output);
            deleteFile(partial);
        } else if (!partial.renameTo(output)) {
            throw new IOException("Could not rename " + partial);
        }
        return true;
    }

    /**
     * @return False if the user canceled, or an automatic download left the unmetered network.
     */
    private static boolean downloadRemaining(Context context, DownloadFile file, File partial,
                                             long downloaded, long doneBytes, long totalBytes)
            throws IOException {
        HttpURLConnection connection = Requester.openConnection(file.url);
        try {
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            if (downloaded > 0) {
                connection.setRequestProperty("Range", "bytes=" + downloaded + "-");
            }
            int code = connection.getResponseCode();
            boolean append;
            if (code == HttpURLConnection.HTTP_PARTIAL) {
                append = true;
            } else if (code == HttpURLConnection.HTTP_OK) {
                append = false;
                downloaded = 0;
            } else {
                throw new IOException(file.fileName + " download response code: " + code);
            }

            try (InputStream in = connection.getInputStream();
                 OutputStream out = new FileOutputStream(partial, append)) {
                byte[] buffer = new byte[DOWNLOAD_BUFFER_BYTES];
                long nextNetworkCheck = downloaded + NETWORK_CHECK_INTERVAL_BYTES;
                int read;
                while ((read = in.read(buffer)) != -1) {
                    if (downloadCancelRequested) {
                        return false;
                    }
                    if (downloadAutomatic && downloaded >= nextNetworkCheck) {
                        nextNetworkCheck = downloaded + NETWORK_CHECK_INTERVAL_BYTES;
                        if (isUnmeteredNetworkUnavailable(context)) {
                            Logger.printInfo(() -> "Network is metered, pausing the download");
                            downloadPaused = true;
                            out.write(buffer, 0, read);
                            return false;
                        }
                    }
                    out.write(buffer, 0, read);
                    downloaded += read;
                    if (downloaded > file.sizeBytes) {
                        throw new IOException(file.fileName + " is larger than expected");
                    }
                    int percent = (int) ((doneBytes + downloaded) * 100 / totalBytes);
                    if (percent != downloadPercent) {
                        downloadPercent = percent;
                        postDownloadEvent(listener -> listener.onProgress(percent));
                    }
                }
            }
            if (downloaded != file.sizeBytes) {
                throw new IOException(file.fileName + " download ended early at " + downloaded);
            }
            return true;
        } finally {
            connection.disconnect();
        }
    }

    private static void extractLibrary(File archive, String entryName, File output)
            throws IOException {
        File partial = new File(output.getPath() + PARTIAL_SUFFIX);
        try (ZipFile zip = new ZipFile(archive)) {
            ZipEntry entry = zip.getEntry(entryName);
            if (entry == null) {
                throw new IOException(archive.getName() + " has no " + entryName);
            }
            try (InputStream in = zip.getInputStream(entry);
                 OutputStream out = new FileOutputStream(partial)) {
                byte[] buffer = new byte[DOWNLOAD_BUFFER_BYTES];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
            }
        }
        // Android 17 and newer refuse to load native libraries from writable files.
        if (!partial.setReadOnly()) {
            throw new IOException("Could not make " + partial + " read only");
        }
        if (!partial.renameTo(output)) {
            throw new IOException("Could not rename " + partial);
        }
    }

    /**
     * @param failure Empty if the download succeeded, null if the user canceled,
     *                otherwise the error text.
     */
    private static void finishDownload(@Nullable String failure) {
        Utils.runOnMainThread(() -> {
            boolean paused = downloadPaused;
            downloading = false;
            downloadPercent = -1;
            downloadVerifying = false;
            downloadAutomatic = false;
            downloadPaused = false;
            DownloadListener listener = downloadListener;
            downloadListener = null;
            if (listener == null) {
                return;
            }
            if (failure != null && failure.isEmpty()) {
                listener.onCompleted();
            } else if (paused) {
                listener.onPaused();
            } else {
                listener.onFailed(failure);
            }
        });
    }

    private static void postDownloadEvent(Consumer<DownloadListener> event) {
        Utils.runOnMainThread(() -> {
            DownloadListener listener = downloadListener;
            if (listener != null) {
                event.accept(listener);
            }
        });
    }

    private static String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[DOWNLOAD_BUFFER_BYTES];
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
        }
        StringBuilder hex = new StringBuilder(64);
        for (byte b : digest.digest()) {
            hex.append(String.format(Locale.ROOT, "%02x", b));
        }
        return hex.toString();
    }

    /**
     * Deletes files that are not part of the current download, such as an older model.
     */
    private static void deleteOtherFiles(File directory) {
        File[] files = directory.listFiles();
        if (files == null) {
            return;
        }
        Set<String> keep = new HashSet<>();
        for (DownloadFile file : DOWNLOAD_FILES) {
            keep.add(file.fileName + PARTIAL_SUFFIX);
            keep.add(getOutputName(file));
        }
        for (File file : files) {
            if (!keep.contains(file.getName())) {
                deleteFile(file);
            }
        }
    }

    /**
     * Deletes the weight caches LiteRT-LM made for the model. Their names start with the
     * model file name and include its modified time, so a cache is never reused after a download.
     */
    private static void deleteWeightCaches(Context context) {
        File[] files = context.getCacheDir().listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            if (file.getName().startsWith(MODEL.fileName)) {
                deleteFile(file);
            }
        }
    }

    private static void deleteFile(File file) {
        if (file.exists() && !file.delete()) {
            Logger.printException(() -> "Could not delete " + file);
        }
    }

    /**
     * Closes the engine and deletes the downloaded files and the search index.
     * Native libraries that are loaded stay loaded until the app restarts.
     */
    static void deleteModel(Context context) {
        INSTALLED_MODEL.save("");
        resetSearch();
        Context appContext = context.getApplicationContext();
        File directory = getModelsDirectory(appContext);
        ENGINE_EXECUTOR.execute(() -> {
            closeEngineOnEngineThread();
            vectorsByText = null;
            deleteFile(getIndexFile(appContext));
            deleteFile(getDocumentsFile(appContext));
            deleteWeightCaches(appContext);
            File[] files = directory.listFiles();
            if (files == null) {
                return;
            }
            for (File file : files) {
                deleteFile(file);
            }
        });
    }

    // endregion

    // region Search

    /**
     * @return If {@link #search} can be used.
     */
    static boolean isSearchReady() {
        return searchReady;
    }

    static boolean isSearchPreparing() {
        return searchPreparing;
    }

    /**
     * @return If the model could not be started.
     */
    static boolean isSearchFailed() {
        return searchFailed;
    }

    /**
     * @return Percent of the settings indexed so far, or -1 if nothing is indexed right now.
     */
    static int getSearchPreparePercent() {
        return searchPreparePercent;
    }

    /**
     * Forgets the search state, so the next {@link #prepareSearch} starts over.
     */
    static void resetSearch() {
        cancelSearch();
        searchGeneration++;
        searchReady = false;
        searchPreparing = false;
        searchFailed = false;
        searchPreparePercent = -1;
    }

    /**
     * Starts the engine and adds the settings to the index. Settings indexed before are read from
     * the index file, so only new or changed settings take time.
     *
     * @param documents Every setting search can find. Replaces the settings of an earlier call.
     * @param listener  Called on the main thread.
     */
    static void prepareSearch(Context context, List<SearchDocument> documents,
                              PrepareListener listener) {
        if (!isModelInstalled(context)) {
            listener.onFailed();
            return;
        }
        searchPreparing = true;
        final int generation = searchGeneration;
        File directory = getModelsDirectory(context);
        String modelPath = getOutputFile(context, MODEL).getPath();
        String cacheDir = context.getCacheDir().getPath();
        File indexFile = getIndexFile(context);
        ENGINE_EXECUTOR.execute(() -> {
            boolean ready;
            try {
                // Someone is waiting to search.
                Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT);
                loadRuntime(directory);
                buildIndex(modelPath, cacheDir, indexFile, documents, percent ->
                        Utils.runOnMainThread(() -> {
                            if (generation == searchGeneration) {
                                searchPreparePercent = percent;
                                listener.onProgress(percent);
                            }
                        }));
                ready = true;
            } catch (Throwable ex) {
                Logger.printException(() -> "prepareSearch failure", ex);
                ready = false;
            }
            final boolean searchIsReady = ready;
            Utils.runOnMainThread(() -> {
                if (generation != searchGeneration) {
                    Logger.printDebug(() -> "Search was reset while it was prepared");
                    return;
                }
                searchPreparing = false;
                searchPreparePercent = -1;
                searchReady = searchIsReady;
                searchFailed = !searchIsReady;
                if (searchIsReady) {
                    listener.onReady();
                } else {
                    listener.onFailed();
                }
            });
        });
    }

    /**
     * Loads the downloaded native library. LiteRT-LM then finds it loaded and does
     * not look for it in the app.
     * <p>
     * System.loadLibrary cannot load libraries outside the APK's native library directory.
     * The downloaded AAR is verified by SHA-256 and extracted read-only into app-private storage.
     */
    @SuppressLint("UnsafeDynamicallyLoadedCode")
    static void loadRuntime(File directory) {
        if (runtimeLoaded) {
            return;
        }
        System.load(new File(directory, getOutputName(LITERT_LM_LIBRARY)).getPath());
        Engine.Companion.setNativeMinLogSeverity(LogSeverity.ERROR);
        runtimeLoaded = true;
    }

    /**
     * Adds settings to the index on a low priority thread, without making search ready.
     * The engine is closed again if this started it, so it takes no memory while search is not
     * used. Does nothing if the search model is not downloaded.
     *
     * @param documents Every setting search can find, or null for the settings of the last call,
     *                  such as at app start.
     * @param listener  Called on the main thread.
     */
    static void indexInBackground(Context context, @Nullable List<SearchDocument> documents,
                                  PrepareListener listener) {
        if (backgroundIndexing || searchPreparing || !isModelInstalled(context)) {
            return;
        }
        backgroundIndexing = true;
        File directory = getModelsDirectory(context);
        String modelPath = getOutputFile(context, MODEL).getPath();
        String cacheDir = context.getCacheDir().getPath();
        File indexFile = getIndexFile(context);
        File documentsFile = getDocumentsFile(context);
        ENGINE_EXECUTOR.execute(() -> {
            boolean success;
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
                List<SearchDocument> current = documents;
                if (current != null) {
                    writeDocumentsFile(documentsFile, current);
                } else {
                    current = readDocumentsFile(documentsFile);
                }
                if (!getMissing(getKnownVectors(indexFile), current).isEmpty()) {
                    loadRuntime(directory);
                    EmbeddingEngine indexEngine = engine;
                    // An engine of its own on one thread, so indexing all settings after an
                    // update does not take every core while the app is in use.
                    boolean startedEngine = indexEngine == null;
                    if (startedEngine) {
                        indexEngine = createEngine(modelPath, cacheDir, BACKGROUND_THREAD_COUNT);
                    }
                    try {
                        addMissingVectors(indexEngine, indexFile, current,
                                percent -> Utils.runOnMainThread(() -> {
                                    if (backgroundIndexing) {
                                        searchPreparePercent = percent;
                                        listener.onProgress(percent);
                                    }
                                }));
                    } finally {
                        if (startedEngine) {
                            try {
                                indexEngine.close();
                            } catch (Exception ex) {
                                Logger.printException(() -> "closeEngine failure", ex);
                            }
                        }
                    }
                }
                success = true;
            } catch (Throwable ex) {
                Logger.printException(() -> "indexInBackground failure", ex);
                success = false;
            } finally {
                Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT);
            }
            final boolean indexed = success;
            Utils.runOnMainThread(() -> {
                backgroundIndexing = false;
                if (!searchPreparing) {
                    searchPreparePercent = -1;
                }
                if (indexed) {
                    listener.onReady();
                } else {
                    listener.onFailed();
                }
            });
        });
    }

    private static void buildIndex(String modelPath, String cacheDir, File indexFile,
                                   List<SearchDocument> documents, IntConsumer progress)
            throws IOException {
        Map<String, float[]> known = addMissingVectors(
                getEngine(modelPath, cacheDir), indexFile, documents, progress);
        List<String> keys = new ArrayList<>(documents.size());
        float[][] vectors = new float[documents.size()][];
        for (int i = 0; i < documents.size(); i++) {
            SearchDocument document = documents.get(i);
            keys.add(document.key);
            vectors[i] = known.get(document.text);
        }
        indexKeys = keys;
        indexVectors = vectors;
    }

    private static Map<String, float[]> getKnownVectors(File indexFile) {
        Map<String, float[]> known = vectorsByText;
        if (known == null) {
            known = readIndexFile(indexFile);
            vectorsByText = known;
        }
        return known;
    }

    private static List<SearchDocument> getMissing(Map<String, float[]> known,
                                                   List<SearchDocument> documents) {
        List<SearchDocument> missing = new ArrayList<>();
        for (SearchDocument document : documents) {
            if (!known.containsKey(document.text)) {
                missing.add(document);
            }
        }
        return missing;
    }

    /**
     * Makes the vectors of settings that are not in the index file yet, and saves them.
     *
     * @return Vectors by setting text, including every document.
     */
    private static Map<String, float[]> addMissingVectors(
            EmbeddingEngine current, File indexFile, List<SearchDocument> documents,
            IntConsumer progress) throws IOException {
        Map<String, float[]> known = getKnownVectors(indexFile);
        List<SearchDocument> missing = getMissing(known, documents);
        if (!missing.isEmpty()) {
            final long start = System.currentTimeMillis();
            int lastPercent = -1;
            for (int i = 0; i < missing.size(); i++) {
                String text = missing.get(i).text;
                known.put(text, embed(current, text));
                int percent = (i + 1) * 100 / missing.size();
                if (percent != lastPercent) {
                    lastPercent = percent;
                    progress.accept(percent);
                }
                if ((i + 1) % INDEX_SAVE_INTERVAL == 0 && i + 1 < missing.size()) {
                    writeIndexFile(indexFile, known);
                }
            }
            Logger.printDebug(() -> "Indexed " + missing.size() + " settings in "
                    + (System.currentTimeMillis() - start) + "ms");

            // Keep only the current settings, so the file does not grow with every app update.
            Map<String, float[]> currentVectors = new HashMap<>();
            for (SearchDocument document : documents) {
                currentVectors.put(document.text, known.get(document.text));
            }
            known = currentVectors;
            vectorsByText = known;
            writeIndexFile(indexFile, known);
        }
        return known;
    }

    /**
     * @param listener Called on the main thread.
     */
    static void search(String query, SearchListener listener) {
        cancelSearch();
        pendingSearch = ENGINE_EXECUTOR.submit(() -> {
            List<SearchHit> hits;
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT);
                EmbeddingEngine current = engine;
                if (current == null) {
                    throw new IllegalStateException("Engine is closed");
                }
                final long start = System.currentTimeMillis();
                float[] queryVector = embed(current, QUERY_PREFIX + query);
                hits = findClosest(queryVector);
                Logger.printDebug(() -> "Searched in " + (System.currentTimeMillis() - start) + "ms");
            } catch (Exception ex) {
                Logger.printException(() -> "search failure", ex);
                Utils.runOnMainThread(listener::onError);
                return;
            }
            final List<SearchHit> results = hits;
            Utils.runOnMainThread(() -> listener.onResults(results));
        });
    }

    /**
     * Stops the search that waits for the engine thread, such as behind indexing, so it never
     * runs. A search that already runs cannot be stopped and finishes first.
     */
    static void cancelSearch() {
        Future<?> search = pendingSearch;
        pendingSearch = null;
        if (search != null) {
            search.cancel(false);
        }
    }

    private static List<SearchHit> findClosest(float[] queryVector) {
        List<String> keys = indexKeys;
        float[][] vectors = indexVectors;
        List<SearchHit> modHits = new ArrayList<>(vectors.length);
        List<SearchHit> builtInHits = new ArrayList<>();
        for (int i = 0; i < vectors.length; i++) {
            float[] vector = vectors[i];
            if (vector.length != queryVector.length) {
                continue;
            }
            // Vectors are normalized, so the dot product is the cosine similarity.
            float score = 0;
            for (int j = 0; j < vector.length; j++) {
                score += vector[j] * queryVector[j];
            }
            String key = keys.get(i);
            SearchHit hit = new SearchHit(key, score);
            if (key.startsWith(BuiltInSetting.KEY_PREFIX)) {
                builtInHits.add(hit);
            } else {
                modHits.add(hit);
            }
        }
        Comparator<SearchHit> byScoreDesc = (a, b) -> Float.compare(b.score, a.score);
        modHits.sort(byScoreDesc);
        builtInHits.sort(byScoreDesc);
        int modCount = Math.min(modHits.size(), MAX_SEARCH_HITS);
        int builtInCount = Math.min(builtInHits.size(), MAX_BUILTIN_HITS);
        List<SearchHit> combined = new ArrayList<>(modCount + builtInCount);
        combined.addAll(modHits.subList(0, modCount));
        combined.addAll(builtInHits.subList(0, builtInCount));
        combined.sort(byScoreDesc);
        return combined;
    }

    /**
     * @return The text the model reads for a setting.
     */
    static String buildDocumentText(String title, String text) {
        return DOCUMENT_PREFIX + title + DOCUMENT_TEXT_SEPARATOR + text;
    }

    static float[] embed(EmbeddingEngine current, String text) {
        return current.computeEmbedding(
                Collections.singletonList(new InputData.Text(text)),
                new EmbeddingOptions(true)).getEmbedding();
    }

    /**
     * Embeds several independent texts in one native call. The embedding engine is the same one
     * used for settings search, so this must only run on {@link #ENGINE_EXECUTOR}.
     */
    static float[][] embedBatch(EmbeddingEngine current, List<String> texts) {
        if (texts.isEmpty()) {
            return new float[0][];
        }
        List<List<InputData>> batch = new ArrayList<>(texts.size());
        for (String text : texts) {
            batch.add(Collections.singletonList(new InputData.Text(text)));
        }
        List<EmbeddingResponse> responses = current.computeEmbeddingBatch(
                batch, new EmbeddingOptions(true));
        float[][] out = new float[responses.size()][];
        for (int i = 0; i < responses.size(); i++) {
            out[i] = responses.get(i).getEmbedding();
        }
        return out;
    }

    static EmbeddingEngine getEngine(String modelPath, String cacheDir) {
        EmbeddingEngine current = engine;
        if (current != null) {
            return current;
        }
        EmbeddingEngine created = createEngine(modelPath, cacheDir, null);
        engine = created;
        return created;
    }

    /**
     * @param threadCount CPU threads the engine computes with, or null for the default of the
     *                    runtime, which uses most of the cores.
     */
    private static EmbeddingEngine createEngine(String modelPath, String cacheDir,
                                                @Nullable Integer threadCount) {
        final long start = System.currentTimeMillis();
        // The CPU is fast enough for embeddings, and the GPU delegate of some phones gives
        // broken output for models that work on the CPU.
        EmbeddingEngine created = new EmbeddingEngine(new EmbeddingEngineConfig(
                modelPath, new Backend.CPU(threadCount, null), null, null, cacheDir));
        try {
            created.initialize();
        } catch (Throwable ex) {
            // Closing an engine that failed to initialize throws and would hide this exception.
            if (created.isInitialized()) {
                created.close();
            }
            throw ex;
        }
        Logger.printDebug(() -> "Created embedding engine in "
                + (System.currentTimeMillis() - start) + "ms");
        return created;
    }

    static void closeEngine() {
        ENGINE_EXECUTOR.execute(AssistantLocalModel::closeEngineOnEngineThread);
    }

    private static void closeEngineOnEngineThread() {
        EmbeddingEngine closing = engine;
        engine = null;
        indexKeys = Collections.emptyList();
        indexVectors = new float[0][];
        if (closing != null) {
            try {
                closing.close();
            } catch (Exception ex) {
                Logger.printException(() -> "closeEngine failure", ex);
            }
        }
    }

    /**
     * @return Vectors by setting text, empty if the file is missing or made by another model.
     */
    private static Map<String, float[]> readIndexFile(File file) {
        Map<String, float[]> vectors = new HashMap<>();
        try (DataInputStream in = new DataInputStream(
                new BufferedInputStream(new FileInputStream(file)))) {
            if (in.readInt() != INDEX_FILE_VERSION || !MODEL.fileName.equals(in.readUTF())) {
                Logger.printInfo(() -> "Search index is from another version, rebuilding it");
                return vectors;
            }
            int count = in.readInt();
            for (int i = 0; i < count; i++) {
                String text = in.readUTF();
                float[] vector = new float[in.readInt()];
                for (int j = 0; j < vector.length; j++) {
                    vector[j] = in.readFloat();
                }
                vectors.put(text, vector);
            }
        } catch (FileNotFoundException ex) {
            Logger.printDebug(() -> "No search index yet");
        } catch (IOException ex) {
            Logger.printException(() -> "Could not read the search index, rebuilding it", ex);
            vectors.clear();
        }
        return vectors;
    }

    private static List<SearchDocument> readDocumentsFile(File file) throws IOException {
        List<SearchDocument> documents = new ArrayList<>();
        try (DataInputStream in = new DataInputStream(
                new BufferedInputStream(new FileInputStream(file)))) {
            if (in.readInt() != DOCUMENTS_FILE_VERSION) {
                return documents;
            }
            int count = in.readInt();
            for (int i = 0; i < count; i++) {
                documents.add(new SearchDocument(in.readUTF(), in.readUTF()));
            }
        } catch (FileNotFoundException ex) {
            Logger.printDebug(() -> "No saved search settings yet");
        }
        return documents;
    }

    private static void writeDocumentsFile(File file, List<SearchDocument> documents)
            throws IOException {
        File partial = new File(file.getPath() + PARTIAL_SUFFIX);
        try (DataOutputStream out = new DataOutputStream(
                new BufferedOutputStream(new FileOutputStream(partial)))) {
            out.writeInt(DOCUMENTS_FILE_VERSION);
            out.writeInt(documents.size());
            for (SearchDocument document : documents) {
                out.writeUTF(document.key);
                out.writeUTF(document.text);
            }
        }
        if (!partial.renameTo(file)) {
            throw new IOException("Could not rename " + partial);
        }
    }

    private static void writeIndexFile(File file, Map<String, float[]> vectors) throws IOException {
        File partial = new File(file.getPath() + PARTIAL_SUFFIX);
        try (DataOutputStream out = new DataOutputStream(
                new BufferedOutputStream(new FileOutputStream(partial)))) {
            out.writeInt(INDEX_FILE_VERSION);
            out.writeUTF(MODEL.fileName);
            out.writeInt(vectors.size());
            for (Map.Entry<String, float[]> entry : vectors.entrySet()) {
                out.writeUTF(entry.getKey());
                float[] vector = entry.getValue();
                out.writeInt(vector.length);
                for (float value : vector) {
                    out.writeFloat(value);
                }
            }
        }
        if (!partial.renameTo(file)) {
            throw new IOException("Could not rename " + partial);
        }
    }

    // endregion
}
