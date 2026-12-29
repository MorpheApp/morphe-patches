/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3851
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.IOException;
import java.util.function.BooleanSupplier;

import app.morphe.extension.shared.Utils;

/** A {@link WordReadingTable} in the dictionary directory, opened on first use and kept open. */
final class WordTableFile {

    /** How many entries a source reads between two progress reports. */
    static final int PROGRESS_EVERY = 20000;
    private final String name;
    private final byte[] magic;
    private final int slotCount;
    private final boolean weighted;
    @Nullable
    private volatile WordReadingTable table;

    /**
     * @param name      File name, which carries the source version so a new one is rebuilt.
     * @param magic     Says which dictionary wrote the file.
     * @param slotCount Room to spare, since streaming a source does not say how many entries
     *                  there will be.
     */
    WordTableFile(String name, byte[] magic, int slotCount) {
        this(name, magic, slotCount, false);
    }

    /** @param weighted Whether the source says how common each reading of a word is. */
    WordTableFile(String name, byte[] magic, int slotCount, boolean weighted) {
        this.name = name;
        this.magic = magic;
        this.slotCount = slotCount;
        this.weighted = weighted;
    }

    @Nullable
    File file() {
        File directory = RomanizationDictionary.directory();
        return directory == null ? null : new File(directory, name);
    }

    /** Null when the table has not been built. */
    @Nullable
    WordReadingTable open() {
        WordReadingTable open = table;
        if (open != null) return open;

        File file = file();
        // Not built yet, such as when the dictionary was never downloaded.
        if (file == null || !file.isFile()) return null;

        open = WordReadingTable.open(file.toPath(), magic);
        // Earlier versions kept an empty table for a list that only imports others.
        if (open == null || open.size() == 0) return null;

        table = open;
        return open;
    }

    /** Drops the cached table so a later open re-reads from disk, or finds nothing. */
    void clear() {
        table = null;
    }

    /** Removes the table. */
    void delete() {
        clear();
        File file = file();
        if (file != null && file.exists()) {
            Utils.deleteQuietly(file);
        }
    }

    WordReadingTable.Builder newBuilder(File built) throws IOException {
        return new WordReadingTable.Builder(built.toPath(), magic, slotCount, weighted);
    }

    /** Downloads the source unless an earlier attempt left it behind, and builds the table. */
    void build(File directory, String url, String archiveName, Source source,
               RomanizationDictionary.Listener listener) throws IOException {
        build(directory, url, archiveName, source, listener, Long.MAX_VALUE, () -> true);
    }

    /**
     * As {@link #build(File, String, String, Source, RomanizationDictionary.Listener)}, refusing a
     * source larger than {@code maxBytes}.
     *
     * @param isWanted Whether a failed download is still worth another try.
     */
    void build(File directory, String url, String archiveName, Source source,
               RomanizationDictionary.Listener listener, long maxBytes,
               BooleanSupplier isWanted) throws IOException {
        if (open() != null) return;
        File target = new File(directory, name);

        File archive = new File(directory, archiveName);
        if (!archive.isFile()) {
            RomanizationDictionary.download(url, archive, archiveName, listener, maxBytes, isWanted);
        }

        File built = RomanizationDictionary.buildingFile(target);
        WordReadingTable.Builder builder = newBuilder(built);
        try {
            source.addTo(archive, builder, listener);
            builder.finish(0);
        } catch (IOException | RuntimeException ex) {
            // A source that cannot be read must not leave a partial table behind that the next
            // open would take for a finished one.
            Utils.deleteQuietly(built);
            throw ex;
        } finally {
            // Not kept after a failure either, as the archive can be what is wrong.
            Utils.deleteQuietly(archive);
        }

        RomanizationDictionary.commit(built, target);
        table = null;
    }

    /** Reads a downloaded source into the table being built. */
    interface Source {
        void addTo(File archive, WordReadingTable.Builder builder,
                   RomanizationDictionary.Listener listener) throws IOException;
    }
}
