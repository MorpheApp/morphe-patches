/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 *
 * Thai syllable list from PyThaiNLP (CC0-1.0); the splitter mirrors PyThaiNLP's
 * dictionary syllable tokenizer (Apache-2.0).
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import androidx.annotation.Nullable;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * The Thai syllable list, packed like the other reading tables. Source: PyThaiNLP
 * {@code pythainlp/corpus/syllables_th.txt} (~10k syllables, CC0-1.0; PyThaiNLP itself
 * Apache-2.0), pinned to a branch. One syllable per line. The reading field is unused
 * (segmentation only), as with {@link ThaiDictionaryStore}.
 *
 * <p>Syllables are the display unit for Thai: one syllable gets one horizontal slot,
 * the way one Han character gets one slot, so each short RTGS reading sits over its
 * syllable instead of a whole-word block pressing into the neighbouring romanization.
 */
public final class ThaiSyllableStore {

    private static final String REVISION = "dev";
    private static final String URL = "https://raw.githubusercontent.com/PyThaiNLP/pythainlp/"
            + REVISION + "/pythainlp/corpus/syllables_th.txt";
    private static final String ARCHIVE = "syllables_th.txt";
    static final byte[] MAGIC = {'M', 'P', 'T', 'S', '0', '0', '0', '1'};
    private static final WordTableFile SYLLABLES =
            new WordTableFile("thai_syllables.bin", MAGIC, 1 << 15);
    private static final long MAX_BYTES = 1L << 20;

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "lyrics-thai-syllables");
        thread.setDaemon(true);
        return thread;
    });
    private static final AtomicBoolean RUNNING = new AtomicBoolean();
    private static final RomanizationDictionary.Channel CHANNEL = new RomanizationDictionary.Channel();

    private ThaiSyllableStore() {
    }

    /** The downloaded syllable table, or null when it is not built. */
    @Nullable
    static WordReadingTable table() {
        return SYLLABLES.open();
    }

    /** A syllable splitter backed by the downloaded list, or null when it is not built. */
    @Nullable
    public static ThaiSyllableSplitter splitter() {
        WordReadingTable table = table();
        return table == null ? null : new ThaiSyllableSplitter(table);
    }

    public static boolean isReady() {
        return SYLLABLES.open() != null;
    }

    public static void delete() {
        SYLLABLES.clear();
        File file = SYLLABLES.file();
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
                Logger.printDebug(() -> "Thai syllable list build failed", ex);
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
        SYLLABLES.build(directory, URL, ARCHIVE, ThaiSyllableStore::addSyllables, CHANNEL, MAX_BYTES);
        try (WordReadingTable table = SYLLABLES.open()) {
            CHANNEL.onReady(table == null ? 0 : table.size());
        }
    }

    static void addSyllables(File archive, WordReadingTable.Builder builder,
                             RomanizationDictionary.Listener listener) throws IOException {
        int seen = 0;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(archive), StandardCharsets.UTF_8), 1 << 16)) {
            String line;
            while ((line = reader.readLine()) != null) {
                String syllable = line.trim();
                if (syllable.isEmpty()) continue;
                builder.put(syllable, "1");
                if (++seen % WordTableFile.PROGRESS_EVERY == 0) {
                    listener.onBuilding(Math.min(99, seen / WordTableFile.PROGRESS_EVERY));
                }
            }
        }
        listener.onBuilding(100);
    }
}
