/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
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

/**
 * Downloadable word lists that split a line into words, packed like the reading tables.
 * Each source is pinned to a commit.
 */
public enum WordListStore {

    /**
     * The jieba table of Chinese words and how frequent they are.
     */
    JIEBA("https://raw.githubusercontent.com/fxsjy/jieba/67fa2e36e72f69d9134b8a1037b83fbb070b9775/jieba/dict.txt",
            "jieba_dict.txt", 16L << 20,
            "jieba_words_67fa2e36e72f.bin", "MPJB0001", 1 << 20,
            "lyrics-jieba-dict", "Jieba dictionary build failed") {
        @Override
        int addLine(String line, WordReadingTable.Builder builder) {
            StringTokenizer parts = new StringTokenizer(line, " \t");
            if (parts.countTokens() < 2) return 0;
            builder.put(parts.nextToken(), parts.nextToken());
            return 1;
        }
    },

    /**
     * The Thai words of PyThaiNLP {@code pythainlp/corpus/words_th.txt} (~62k words, CC0-1.0;
     * PyThaiNLP itself Apache-2.0). A line may have several words. The reading field is unused;
     * frequency weighting would need {@code ttc_freq.txt}, which is not bundled.
     */
    THAI_WORDS("https://raw.githubusercontent.com/PyThaiNLP/pythainlp/269d0f9e940b71e1f4cfb8913cdef622d3bd378c/pythainlp/corpus/words_th.txt",
            "words_th.txt", 8L << 20,
            "thai_words.bin", "MPTH0001", 1 << 16,
            "lyrics-thai-dict", "Thai dictionary build failed") {
        @Override
        int addLine(String line, WordReadingTable.Builder builder) {
            StringTokenizer parts = new StringTokenizer(line, " \t");
            final int count = parts.countTokens();
            while (parts.hasMoreTokens()) {
                builder.put(parts.nextToken(), UNUSED_READING);
            }
            return count;
        }
    },

    /**
     * The Thai syllables of PyThaiNLP {@code pythainlp/corpus/syllables_th.txt} (~10k syllables,
     * CC0-1.0; PyThaiNLP itself Apache-2.0), one per line. The reading field is unused.
     *
     * <p>Syllables are the display unit for Thai: one syllable gets one horizontal slot,
     * the way one Han character gets one slot, so each short RTGS reading sits over its
     * syllable instead of a whole-word block pressing into the neighbouring romanization.
     */
    THAI_SYLLABLES("https://raw.githubusercontent.com/PyThaiNLP/pythainlp/269d0f9e940b71e1f4cfb8913cdef622d3bd378c/pythainlp/corpus/syllables_th.txt",
            "syllables_th.txt", 1L << 20,
            "thai_syllables.bin", "MPTS0001", 1 << 15,
            "lyrics-thai-syllables", "Thai syllable list build failed") {
        @Override
        int addLine(String line, WordReadingTable.Builder builder) {
            String syllable = line.trim();
            if (syllable.isEmpty()) return 0;
            builder.put(syllable, UNUSED_READING);
            return 1;
        }
    };

    private static final String UNUSED_READING = "1";

    /**
     * Says which list a table file was built from.
     */
    final byte[] magic;

    private final String url;
    private final String archiveName;
    private final long maxArchiveBytes;
    private final WordTableFile file;
    private final DictionaryBuild build;

    WordListStore(String url, String archiveName, long maxArchiveBytes,
                  String tableName, String magic, int slotCount,
                  String threadName, String failureMessage) {
        this.url = url;
        this.archiveName = archiveName;
        this.maxArchiveBytes = maxArchiveBytes;
        this.magic = magic.getBytes(StandardCharsets.US_ASCII);
        file = new WordTableFile(tableName, this.magic, slotCount);
        build = new DictionaryBuild(threadName, failureMessage);
    }

    /**
     * @return How many words were added.
     */
    abstract int addLine(String line, WordReadingTable.Builder builder);

    public boolean isReady() {
        return table() != null;
    }

    /**
     * @return The table, or null if it was not downloaded.
     */
    @Nullable
    public WordReadingTable table() {
        return file.open();
    }

    public void delete() {
        file.delete();
    }

    /**
     * Downloads the list if it is missing.
     */
    public void ensure(RomanizationDictionary.Listener listener) {
        if (isReady()) {
            listener.onReady(0);
            return;
        }
        build.start(listener, this::build);
    }

    private void build() throws IOException {
        File directory = RomanizationDictionary.requireDirectory();

        file.build(directory, url, archiveName, this::addWords, build.channel, maxArchiveBytes, () -> true);
        WordReadingTable table = table();
        build.channel.onReady(table == null ? 0 : table.size());
    }

    void addWords(File archive, WordReadingTable.Builder builder,
                  RomanizationDictionary.Listener listener) throws IOException {
        int added = 0;
        int nextReport = WordTableFile.PROGRESS_EVERY;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(archive), StandardCharsets.UTF_8), 1 << 16)) {
            String line;
            while ((line = reader.readLine()) != null) {
                added += addLine(line, builder);
                if (added >= nextReport) {
                    listener.onBuilding(Math.min(99, added / WordTableFile.PROGRESS_EVERY));
                    nextReport += WordTableFile.PROGRESS_EVERY;
                }
            }
        }
        listener.onBuilding(100);
    }
}
