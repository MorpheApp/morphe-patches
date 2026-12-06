/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5757
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 *
 * Thai word list from PyThaiNLP (Apache-2.0); words_th.txt is CC0-1.0.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import androidx.annotation.Nullable;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.StringTokenizer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * The Thai word list for dictionary segmentation, packed like the other reading tables.
 * Source: PyThaiNLP {@code pythainlp/corpus/words_th.txt} (~62k words, CC0-1.0; PyThaiNLP
 * itself Apache-2.0), pinned to a commit. One word per line; a line may carry several
 * whitespace-separated words. The reading field is unused (segmentation only); frequency
 * weighting would need {@code ttc_freq.txt}, which is not bundled.
 */
public final class ThaiDictionaryStore {

    private static final String REVISION = "269d0f9e940b71e1f4cfb8913cdef622d3bd378c";
    private static final String URL = "https://raw.githubusercontent.com/PyThaiNLP/pythainlp/"
            + REVISION + "/pythainlp/corpus/words_th.txt";
    private static final String ARCHIVE = "words_th.txt";
    static final byte[] MAGIC = {'M', 'P', 'T', 'H', '0', '0', '0', '1'};
    private static final WordTableFile WORDS =
            new WordTableFile("thai_words.bin", MAGIC, 1 << 16);
    private static final long MAX_BYTES = 8L << 20;

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "lyrics-thai-dict");
        thread.setDaemon(true);
        return thread;
    });
    private static final AtomicBoolean RUNNING = new AtomicBoolean();
    private static final RomanizationDictionary.Channel CHANNEL = new RomanizationDictionary.Channel();

    private ThaiDictionaryStore() {
    }

    public static boolean isReady() {
        return words() != null;
    }

    @Nullable
    public static WordReadingTable words() {
        return WORDS.open();
    }

    public static void delete() {
        WORDS.clear();
        File file = WORDS.file();
        if (file != null && file.exists()) Utils.deleteQuietly(file);
    }

    public static void ensure(RomanizationDictionary.Listener listener) {
        if (isReady()) {
            listener.onReady(0);
            return;
        }
        CHANNEL.attach(listener, RUNNING.get());
        if (!RUNNING.compareAndSet(false, true)) return;
        WORKER.execute(() -> {
            try {
                build();
            } catch (Exception ex) {
                Logger.printDebug(() -> "Thai dictionary build failed", ex);
                CHANNEL.onFailed();
            } finally {
                RUNNING.set(false);
                CHANNEL.detach();
            }
        });
    }

    private static void build() throws IOException {
        File directory = RomanizationDictionary.directory();
        if (directory == null) throw new IOException("no cache directory");
        WORDS.build(directory, URL, ARCHIVE, ThaiDictionaryStore::addWords, CHANNEL, MAX_BYTES);
        try (WordReadingTable table = words()) {
            CHANNEL.onReady(table == null ? 0 : table.size());
        }
    }

    static void addWords(File archive, WordReadingTable.Builder builder,
                         RomanizationDictionary.Listener listener) throws IOException {
        int seen = 0;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(archive), StandardCharsets.UTF_8), 1 << 16)) {
            String line;
            while ((line = reader.readLine()) != null) {
                StringTokenizer parts = new StringTokenizer(line, " \t");
                while (parts.hasMoreTokens()) {
                    String word = parts.nextToken();
                    if (word.isEmpty()) continue;
                    if (word.length() > WordReadingTable.MAX_WORD_LENGTH) continue;
                    builder.put(word, "1");
                    if (++seen % WordTableFile.PROGRESS_EVERY == 0) {
                        listener.onBuilding(Math.min(99, seen / WordTableFile.PROGRESS_EVERY));
                    }
                }
            }
        }
        listener.onBuilding(100);
    }
}
