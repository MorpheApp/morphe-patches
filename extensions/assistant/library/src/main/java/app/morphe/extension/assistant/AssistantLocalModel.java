/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.text.format.Formatter;

import androidx.annotation.Nullable;

import com.google.ai.edge.litertlm.Backend;
import com.google.ai.edge.litertlm.EmbeddingEngine;
import com.google.ai.edge.litertlm.EmbeddingEngineConfig;
import com.google.ai.edge.litertlm.EmbeddingOptions;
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
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.settings.StringSetting;

/**
 * Search that finds settings by meaning, for phones without Gemini Nano. An embedding model the
 * user downloads turns each setting and each query into a vector, run with LiteRT-LM, and the
 * settings with the closest vectors are the results.
 * The patch adds the LiteRT-LM native libraries only if its option is on, so
 * {@link #isRuntimeAvailable()} must be checked before anything else is used.
 */
final class AssistantLocalModel {

    static final class ModelOption {
        final String id;
        final String url;
        final String fileName;
        final long sizeBytes;
        final String sha256;

        ModelOption(String id, String repo, String revision, String fileName,
                    long sizeBytes, String sha256) {
            this.id = id;
            this.url = "https://huggingface.co/" + repo + "/resolve/" + revision + "/" + fileName;
            this.fileName = fileName;
            this.sizeBytes = sizeBytes;
            this.sha256 = sha256;
        }
    }

    /**
     * Ungated Apache 2.0 model of the LiteRT community, pinned to a revision and checked against
     * the SHA-256 Hugging Face lists for the file. It knows many languages.
     */
    static final ModelOption MODEL = new ModelOption(
            "embeddinggemma-2-text-270m",
            "litert-community/embeddinggemma-2-text-270m-litert-lm",
            "9be6e8b90982095dc05c2bd162e4b954ee4dbac7",
            "embeddinggemma-2-text-270m.litertlm",
            164_626_432L,
            "2d079ee2f6f066b1f368e8d7c819f55214eaef1d0513b312321901f30ab286fb");

    /**
     * A setting to find. The text is what the model reads, and the key is given back in results.
     */
    static final class SearchDocument {
        final String key;
        final String text;

        SearchDocument(String key, String text) {
            this.key = key;
            this.text = text;
        }
    }

    static final class SearchHit {
        final String key;
        final float score;

        SearchHit(String key, float score) {
            this.key = key;
            this.score = score;
        }
    }

    interface DownloadListener {
        void onProgress(int percent);

        void onVerifying();

        void onCompleted();

        /**
         * @param message Error text to show, or null if the user canceled.
         */
        void onFailed(@Nullable String message);
    }

    interface PrepareListener {
        /**
         * Called while settings are added to the index the first time.
         */
        void onProgress(int percent);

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
            new StringSetting("morphe_settings_assistant_local_model", "", false, false);

    private static final String MODELS_DIRECTORY = "assistant_models";
    private static final String INDEX_FILE = "assistant_search_index.bin";
    private static final int INDEX_FILE_VERSION = 1;
    private static final String PARTIAL_SUFFIX = ".part";
    private static final long FREE_SPACE_RESERVE_BYTES = 100L * 1024 * 1024;
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 30_000;
    private static final int MAX_SEARCH_HITS = 20;

    // Prompts EmbeddingGemma was trained with for search.
    private static final String DOCUMENT_PREFIX = "title: ";
    private static final String DOCUMENT_TEXT_SEPARATOR = " | text: ";
    private static final String QUERY_PREFIX = "task: search result | query: ";

    private static final ExecutorService DOWNLOAD_EXECUTOR =
            Executors.newSingleThreadExecutor(runnable -> newDaemonThread(runnable, "assistant-download"));
    /**
     * Engine creation, indexing and searches run here, one at a time.
     */
    private static final ExecutorService ENGINE_EXECUTOR =
            Executors.newSingleThreadExecutor(runnable -> newDaemonThread(runnable, "assistant-model"));

    @Nullable
    private static Boolean runtimeAvailable;

    // Download state. Written on the download thread, read on the main thread.
    private static volatile boolean downloading;
    private static volatile boolean downloadCancelRequested;
    private static volatile int downloadPercent = -1;
    private static volatile boolean downloadVerifying;
    @Nullable
    private static DownloadListener downloadListener;

    // Search state. Only used on the main thread.
    private static boolean searchReady;
    private static boolean searchPreparing;
    private static boolean searchFailed;
    private static int searchPreparePercent = -1;

    // Only used on the engine thread.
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

    private static Thread newDaemonThread(Runnable runnable, String name) {
        Thread thread = new Thread(runnable, name);
        thread.setDaemon(true);
        return thread;
    }

    /**
     * @return If the patch added the LiteRT-LM native libraries for this phone's ABI.
     */
    static synchronized boolean isRuntimeAvailable() {
        if (runtimeAvailable == null) {
            boolean available;
            try {
                System.loadLibrary("litertlm_jni");
                Engine.Companion.setNativeMinLogSeverity(LogSeverity.ERROR);
                available = true;
            } catch (UnsatisfiedLinkError error) {
                // Patched without the option, or a 32-bit phone.
                Logger.printInfo(() -> "LiteRT-LM native library is not available");
                available = false;
            }
            runtimeAvailable = available;
        }
        return runtimeAvailable;
    }

    /**
     * @return If the model is downloaded and checked.
     */
    static boolean isModelInstalled(Context context) {
        if (!MODEL.id.equals(INSTALLED_MODEL.get())) {
            return false;
        }
        File file = getModelFile(context);
        if (file.length() != MODEL.sizeBytes) {
            Logger.printInfo(() -> "Downloaded model file is missing: " + file);
            INSTALLED_MODEL.save("");
            return false;
        }
        return true;
    }

    static boolean hasInstalledModelSetting() {
        return MODEL.id.equals(INSTALLED_MODEL.get());
    }

    static String formatSize(Context context, long bytes) {
        return Formatter.formatShortFileSize(context, bytes);
    }

    private static File getModelsDirectory(Context context) {
        return new File(context.getNoBackupFilesDir(), MODELS_DIRECTORY);
    }

    private static File getModelFile(Context context) {
        return new File(getModelsDirectory(context), MODEL.fileName);
    }

    private static File getIndexFile(Context context) {
        return new File(context.getNoBackupFilesDir(), INDEX_FILE);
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
     * @param listener Called on the main thread. Replaces the previous listener.
     */
    static void setDownloadListener(@Nullable DownloadListener listener) {
        downloadListener = listener;
    }

    static void startDownload(Context context) {
        if (downloading) {
            return;
        }
        Context appContext = context.getApplicationContext();
        downloading = true;
        downloadCancelRequested = false;
        downloadPercent = 0;
        downloadVerifying = false;
        DOWNLOAD_EXECUTOR.execute(() -> runDownload(appContext));
    }

    static void cancelDownload() {
        if (downloading) {
            downloadCancelRequested = true;
        }
    }

    private static void runDownload(Context context) {
        File directory = getModelsDirectory(context);
        File partial = new File(directory, MODEL.fileName + PARTIAL_SUFFIX);
        File target = getModelFile(context);
        String failure;
        try {
            if (!directory.isDirectory() && !directory.mkdirs()) {
                throw new IOException("Could not create " + directory);
            }
            deleteOtherFiles(directory);
            deleteWeightCaches(context);

            long downloaded = partial.length();
            if (downloaded > MODEL.sizeBytes) {
                deleteFile(partial);
                downloaded = 0;
            }
            // LiteRT-LM writes a weight cache about the size of the model to the cache directory
            // the first time the engine starts.
            long needed = MODEL.sizeBytes - downloaded + MODEL.sizeBytes;
            if (directory.getUsableSpace() < needed + FREE_SPACE_RESERVE_BYTES) {
                String size = formatSize(context, needed + FREE_SPACE_RESERVE_BYTES);
                finishDownload(String.format(Locale.getDefault(),
                        str("morphe_settings_assistant_model_no_space"), size));
                return;
            }

            if (downloaded < MODEL.sizeBytes && !downloadRemaining(partial, downloaded)) {
                deleteFile(partial);
                finishDownload(null);
                return;
            }

            downloadVerifying = true;
            postDownloadEvent(DownloadListener::onVerifying);
            String sha256 = sha256(partial);
            if (!MODEL.sha256.equalsIgnoreCase(sha256)) {
                Logger.printException(() -> "Downloaded model does not match its checksum: " + sha256);
                deleteFile(partial);
                finishDownload(str("morphe_settings_assistant_model_download_failed"));
                return;
            }
            if (!partial.renameTo(target)) {
                throw new IOException("Could not rename " + partial);
            }
            Logger.printInfo(() -> "Downloaded model " + MODEL.id);
            Utils.runOnMainThread(() -> INSTALLED_MODEL.save(MODEL.id));
            finishDownload("");
            return;
        } catch (IOException ex) {
            // Network errors are expected. The partial file is kept so the next try resumes.
            Logger.printInfo(() -> "Model download failed", ex);
            failure = str("morphe_settings_assistant_model_download_failed");
        } catch (Exception ex) {
            Logger.printException(() -> "runDownload failure", ex);
            failure = str("morphe_settings_assistant_model_download_failed");
        }
        finishDownload(failure);
    }

    /**
     * @return False if the user canceled.
     */
    private static boolean downloadRemaining(File partial, long downloaded) throws IOException {
        HttpURLConnection connection = Requester.openConnection(MODEL.url);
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
                throw new IOException("Model download response code: " + code);
            }

            try (InputStream in = connection.getInputStream();
                 OutputStream out = new FileOutputStream(partial, append)) {
                byte[] buffer = new byte[256 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    if (downloadCancelRequested) {
                        return false;
                    }
                    out.write(buffer, 0, read);
                    downloaded += read;
                    if (downloaded > MODEL.sizeBytes) {
                        throw new IOException("Model download is larger than expected");
                    }
                    int percent = (int) (downloaded * 100 / MODEL.sizeBytes);
                    if (percent != downloadPercent) {
                        downloadPercent = percent;
                        postDownloadEvent(listener -> listener.onProgress(percent));
                    }
                }
            }
            if (downloaded != MODEL.sizeBytes) {
                throw new IOException("Model download ended early at " + downloaded);
            }
            return true;
        } finally {
            connection.disconnect();
        }
    }

    /**
     * @param failure Empty if the download succeeded, null if the user canceled,
     *                otherwise the error text.
     */
    private static void finishDownload(@Nullable String failure) {
        Utils.runOnMainThread(() -> {
            downloading = false;
            downloadPercent = -1;
            downloadVerifying = false;
            DownloadListener listener = downloadListener;
            if (listener == null) {
                return;
            }
            if (failure != null && failure.isEmpty()) {
                listener.onCompleted();
            } else {
                listener.onFailed(failure);
            }
        });
    }

    private interface DownloadEvent {
        void send(DownloadListener listener);
    }

    private static void postDownloadEvent(DownloadEvent event) {
        Utils.runOnMainThread(() -> {
            DownloadListener listener = downloadListener;
            if (listener != null) {
                event.send(listener);
            }
        });
    }

    private static String sha256(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[1024 * 1024];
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
     * Deletes files of other models, such as an older version of the model.
     */
    private static void deleteOtherFiles(File directory) {
        File[] files = directory.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            String name = file.getName();
            if (!name.equals(MODEL.fileName) && !name.equals(MODEL.fileName + PARTIAL_SUFFIX)) {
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
     * Closes the engine and deletes the downloaded model and the search index.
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
            deleteWeightCaches(appContext);
            File[] files = directory.listFiles();
            if (files == null) {
                return;
            }
            for (File file : files) {
                // A download that is still running writes its partial file and removes it itself.
                if (downloading && file.getName().equals(MODEL.fileName + PARTIAL_SUFFIX)) {
                    continue;
                }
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
     * @return Percent of the settings indexed so far, or -1 if indexing has not started.
     */
    static int getSearchPreparePercent() {
        return searchPreparePercent;
    }

    /**
     * Forgets the search state, so the next {@link #prepareSearch} starts over.
     */
    static void resetSearch() {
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
        if (!isRuntimeAvailable() || !isModelInstalled(context)) {
            listener.onFailed();
            return;
        }
        searchPreparing = true;
        String modelPath = getModelFile(context).getPath();
        String cacheDir = context.getCacheDir().getPath();
        File indexFile = getIndexFile(context);
        ENGINE_EXECUTOR.execute(() -> {
            boolean ready;
            try {
                buildIndex(modelPath, cacheDir, indexFile, documents, percent ->
                        Utils.runOnMainThread(() -> {
                            searchPreparePercent = percent;
                            listener.onProgress(percent);
                        }));
                ready = true;
            } catch (Exception ex) {
                Logger.printException(() -> "prepareSearch failure", ex);
                ready = false;
            }
            final boolean searchIsReady = ready;
            Utils.runOnMainThread(() -> {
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

    private interface ProgressCallback {
        void onProgress(int percent);
    }

    private static void buildIndex(String modelPath, String cacheDir, File indexFile,
                                   List<SearchDocument> documents, ProgressCallback progress)
            throws IOException {
        EmbeddingEngine current = getEngine(modelPath, cacheDir);
        Map<String, float[]> known = vectorsByText;
        if (known == null) {
            known = readIndexFile(indexFile);
            vectorsByText = known;
        }

        List<SearchDocument> missing = new ArrayList<>();
        for (SearchDocument document : documents) {
            if (!known.containsKey(document.text)) {
                missing.add(document);
            }
        }
        if (!missing.isEmpty()) {
            final long start = System.currentTimeMillis();
            int lastPercent = -1;
            for (int i = 0; i < missing.size(); i++) {
                String text = missing.get(i).text;
                known.put(text, embed(current, text));
                int percent = (i + 1) * 100 / missing.size();
                if (percent != lastPercent) {
                    lastPercent = percent;
                    progress.onProgress(percent);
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

    /**
     * @param listener Called on the main thread.
     */
    static void search(String query, SearchListener listener) {
        ENGINE_EXECUTOR.execute(() -> {
            List<SearchHit> hits;
            try {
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

    private static List<SearchHit> findClosest(float[] queryVector) {
        List<String> keys = indexKeys;
        float[][] vectors = indexVectors;
        List<SearchHit> hits = new ArrayList<>(vectors.length);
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
            hits.add(new SearchHit(keys.get(i), score));
        }
        hits.sort((a, b) -> Float.compare(b.score, a.score));
        return hits.size() > MAX_SEARCH_HITS
                ? new ArrayList<>(hits.subList(0, MAX_SEARCH_HITS))
                : hits;
    }

    /**
     * @return The text the model reads for a setting.
     */
    static String buildDocumentText(String title, String text) {
        return DOCUMENT_PREFIX + title + DOCUMENT_TEXT_SEPARATOR + text;
    }

    private static float[] embed(EmbeddingEngine current, String text) {
        return current.computeEmbedding(
                Collections.singletonList(new InputData.Text(text)),
                new EmbeddingOptions(true)).getEmbedding();
    }

    private static EmbeddingEngine getEngine(String modelPath, String cacheDir) {
        EmbeddingEngine current = engine;
        if (current != null) {
            return current;
        }
        final long start = System.currentTimeMillis();
        // The CPU is fast enough for embeddings, and the GPU delegate of some phones gives
        // broken output for models that work on the CPU.
        EmbeddingEngine created = new EmbeddingEngine(new EmbeddingEngineConfig(
                modelPath, new Backend.CPU(), null, null, cacheDir));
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
        engine = created;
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
            if (in.readInt() != INDEX_FILE_VERSION || !MODEL.id.equals(in.readUTF())) {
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

    private static void writeIndexFile(File file, Map<String, float[]> vectors) throws IOException {
        File partial = new File(file.getPath() + PARTIAL_SUFFIX);
        try (DataOutputStream out = new DataOutputStream(
                new BufferedOutputStream(new FileOutputStream(partial)))) {
            out.writeInt(INDEX_FILE_VERSION);
            out.writeUTF(MODEL.id);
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
