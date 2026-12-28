/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7173
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import androidx.annotation.Nullable;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Reads a Rime dictionary into a {@link WordReadingTable}, together with the dictionaries it imports.
 *
 * <p>A dictionary starts with a YAML header, which ends with a line of three dots and can name the
 * columns and the dictionaries to import. After it comes one word per line, with tabs between the
 * columns: the word, its reading, and how common that reading is. Only the word is required.
 */
final class RimeDictionaryReader {

    /** Opens the files a dictionary imports. */
    interface Imports {

        /**
         * Null when there is no such file.
         *
         * @param context  The list that imports it: its address for a fetched list, its entry
         *                 name for one inside an archive. Imports resolve beside the list
         *                 that names them, not beside the main list.
         * @param fileName The imported list's name, with one candidate suffix already added.
         */
        @Nullable
        InputStream open(String context, String fileName) throws IOException;
    }

    private static final String[] IMPORT_SUFFIXES = {".dict.yaml", ".dict.yml", ".yaml", ".yml", ""};
    private static final int MAX_IMPORTS = 32;
    /** How long one whole list, its imports included, may take to read. */
    private static final long READ_DEADLINE_NANOS =
            java.util.concurrent.TimeUnit.SECONDS.toNanos(120);
    /**
     * A word list of a few hundred thousand lines is already far past a useful size, and the
     * largest real one seen is about twenty million characters. A tiny archive could otherwise
     * unpack to something that takes minutes to read.
     */
    private static final long MAX_CHARS = 64L << 20;
    /** Words listed without a reading are kept in memory until everything else is read. */
    private static final int MAX_WORDS_WITHOUT_READING = 1 << 18;
    private static final int MAX_LINE_LENGTH = 1 << 12;
    /** Characters of composed reading a word without one may reach before it is left out. */
    private static final int MAX_COMPOSED_READING_CHARS = 512;
    private static final char BYTE_ORDER_MARK = 0xFEFF;
    private static final Pattern HEADER_KEY = Pattern.compile("[A-Za-z_][A-Za-z0-9_-]*\\s*:.*");
    private static final Pattern WEIGHT =
            Pattern.compile("([0-9]+\\.?[0-9]*|\\.[0-9]+)([eE][-+]?[0-9]+)?%?");

    private record Word(String text, float weight) {
    }

    private final WordReadingTable.Builder builder;
    private final int maxWords;
    private final RomanizationDictionary.Listener listener;
    private final long deadlineNanos = System.nanoTime() + READ_DEADLINE_NANOS;
    private final Queue<ImportRef> imports = new ArrayDeque<>();
    private final List<Word> wordsWithoutReading = new ArrayList<>();
    /** What a character is read as inside of words without a reading, where that differs. */
    private final Map<String, String> stems = new HashMap<>();
    private long charsRead;
    private int linesRead;

    /** One imported list and the list that imported it, whose folder it resolves beside. */
    private record ImportRef(String context, String name) {
    }

    /** @param maxWords When to stop, as a table that is almost full takes very long to add to. */
    RimeDictionaryReader(WordReadingTable.Builder builder, int maxWords,
                         RomanizationDictionary.Listener listener) {
        this.builder = builder;
        this.maxWords = maxWords;
        this.listener = listener;
    }

    void read(InputStream dictionary, Imports importedFiles) throws IOException {
        read(dictionary, importedFiles, "");
    }

    void read(InputStream dictionary, Imports importedFiles, String context) throws IOException {
        readList(dictionary, importedFiles, context);

        Set<String> known = new HashSet<>();
        // The main list itself, so a list importing it by name is not read a second time
        // under its name in its own folder.
        if (!context.isEmpty()) known.add(stripSuffix(context));
        ImportRef ref;
        while ((ref = imports.poll()) != null && !isFull()) {
            if (known.size() < MAX_IMPORTS && known.add(importKey(ref))) {
                readImport(ref, importedFiles);
            }
        }

        addWordsWithoutReading();
        if (isFull()) Logger.printDebug(() -> "Rime dictionary is too large to read all of it");
        listener.onBuilding(100);
    }

    /**
     * The identity an imported file is read once under: where it resolves beside its importer,
     * without a suffix or leading ./, so {@code foo}, {@code foo.dict.yaml} and {@code ./foo}
     * imported from two lists in one folder are the same file.
     */
    private static String importKey(ImportRef ref) {
        String name = ref.name().trim();
        while (name.startsWith("./")) name = name.substring(2);
        return stripSuffix(childContext(ref.context(), name));
    }

    private static String stripSuffix(String name) {
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        for (String suffix : IMPORT_SUFFIXES) {
            if (!suffix.isEmpty() && lower.endsWith(suffix)) {
                return name.substring(0, name.length() - suffix.length());
            }
        }
        return name;
    }

    private void readImport(ImportRef ref, Imports importedFiles) throws IOException {
        IOException failure = null;
        for (String suffix : IMPORT_SUFFIXES) {
            String candidate = ref.name() + suffix;
            InputStream dictionary;
            try {
                dictionary = importedFiles.open(ref.context(), candidate);
            } catch (java.io.FileNotFoundException ex) {
                continue;
            } catch (IOException ex) {
                // Another spelling may still exist; only a list nobody could open fails.
                if (failure == null) failure = ex;
                continue;
            }
            if (dictionary != null) {
                readList(dictionary, importedFiles, childContext(ref.context(), candidate));
                return;
            }
        }
        if (failure != null) throw failure;
        Logger.printDebug(() -> "Rime dictionary imports a file that does not exist: " + ref.name());
    }

    /** The address or entry name of an imported file, from its importer's and its file name. */
    private static String childContext(String context, String fileName) {
        int slash = context.lastIndexOf('/');
        return slash < 0 ? fileName : context.substring(0, slash + 1) + fileName;
    }

    private boolean isFull() {
        return charsRead > MAX_CHARS || builder.size() >= maxWords
                || System.nanoTime() > deadlineNanos;
    }

    private void readList(InputStream dictionary, Imports importedFiles, String context)
            throws IOException {
        Header header = new Header();
        boolean inHeader = true;
        boolean hasComments = true;

        try (LineReader reader = new LineReader(dictionary)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (++linesRead % WordTableFile.PROGRESS_EVERY == 0) {
                    listener.onBuilding(Math.min(99, linesRead / WordTableFile.PROGRESS_EVERY));
                }

                if (inHeader) {
                    final boolean isEnd = line.trim().equals("...");
                    // Some lists have no header, or one without an end.
                    inHeader = !isEnd && !isWord(line, header);
                    if (inHeader) header.read(line);
                    if (inHeader || isEnd) continue;
                }

                if (hasComments && line.startsWith("#")) {
                    hasComments = !line.trim().equals("# no comment");
                    continue;
                }
                readWord(line.split("\t"), header);
            }
        }
        for (String name : header.imports) imports.add(new ImportRef(context, name));
    }

    private static boolean isWord(String headerLine, Header header) {
        String text = headerLine.trim();
        if (text.isEmpty() || text.startsWith("#") || text.startsWith("-")
                || text.equals("---") || HEADER_KEY.matcher(text).matches()) {
            return false;
        }
        // Inside a block or flow list only a tabbed row opens the data; a continuation line
        // has no tab. Outside a list any other line opens it, tab or not: a headerless list
        // may start with a word that carries no reading.
        return !header.hasOpenList() || text.indexOf('\t') > 0;
    }

    private void readWord(String[] fields, Header header) {
        String text = header.field(fields, "text");
        if (text.isEmpty() || text.length() > WordReadingTable.MAX_WORD_LENGTH) return;

        String stem = header.field(fields, "stem");
        final int stemCut = stem.indexOf('[');
        if (stemCut >= 0) stem = stem.substring(0, stemCut).trim();
        if (!stem.isEmpty() && stems.size() < MAX_WORDS_WITHOUT_READING) stems.put(text, stem);

        final float weight = parseWeight(header.field(fields, "weight"));
        String reading = header.field(fields, "code");
        // A word may list the readings it shares with others in brackets after its own.
        final int cut = reading.indexOf('[');
        if (cut >= 0) reading = reading.substring(0, cut).trim();

        if (!reading.isEmpty()) {
            builder.put(text, reading, weight);
        } else if (wordsWithoutReading.size() < MAX_WORDS_WITHOUT_READING) {
            wordsWithoutReading.add(new Word(text, weight));
        }
    }

    /**
     * A share of the usual weight, such as 5%, or an absolute weight. An empty column is the
     * usual weight itself — the main reading. A percentage keeps its own number (98% weighs
     * 98), so it outranks an unweighted duplicate the way the list's author meant it to,
     * instead of losing to the usual weight at 0.98. A column holding something else, such
     * as a note, is not a weight at all and weighs nothing, so it never becomes the main
     * reading by default.
     */
    static float parseWeight(String text) {
        String value = text.trim();
        if (value.isEmpty()) return WordReadingTable.DEFAULT_WEIGHT;
        if (!WEIGHT.matcher(value).matches()) return 0f;

        final float parsed;
        try {
            parsed = Float.parseFloat(
                    value.endsWith("%") ? value.substring(0, value.length() - 1) : value);
        } catch (NumberFormatException ex) {
            return 0f;
        }
        return Float.isFinite(parsed) && parsed >= 0 ? parsed : 0f;
    }

    /** Reads the words listed without a reading the way the words they consist of are read. */
    private void addWordsWithoutReading() {
        HanRomanizer.Readings readings = new HanRomanizer.Readings() {
            @Nullable
            @Override
            public String word(String word) {
                String stem = stems.get(word);
                return stem != null ? stem : builder.words.reading(word);
            }

            @Override
            public float weight(String word) {
                return builder.words.weight(word);
            }

            @Nullable
            @Override
            public String character(char c) {
                return null;
            }
        };

        for (Word word : wordsWithoutReading) {
            if (isFull()) return;
            if (builder.words.reading(word.text) != null) continue;

            String reading = HanRomanizer.romanizeWord(word.text, readings);
            if (reading != null && reading.length() <= MAX_COMPOSED_READING_CHARS) {
                builder.put(word.text, reading, word.weight);
            }
        }
    }

    /** What the header of a dictionary says about its words. */
    private static final class Header {
        private static final List<String> DEFAULT_COLUMNS = List.of("text", "code", "weight");

        final List<String> columns = new ArrayList<>();
        final List<String> imports = new ArrayList<>();
        /** The list the next lines belong to. */
        @Nullable
        private List<String> openList;

        /** Lists are written in brackets, or with a dash and one item per line. */
        void read(String line) {
            final int comment = line.indexOf('#');
            String text = (comment < 0 ? line : line.substring(0, comment)).trim();

            if (HEADER_KEY.matcher(text).matches()) {
                final int colon = text.indexOf(':');
                openList = switch (text.substring(0, colon).trim()) {
                    case "columns" -> columns;
                    case "import_tables" -> imports;
                    default -> null;
                };
                text = text.substring(colon + 1).trim();
            } else if (text.startsWith("-")) {
                text = text.substring(1);
            }
            if (openList == null) return;

            for (String part : text.split("[\\[\\],]")) {
                String item = part.replace("\"", "").replace("'", "").trim();
                // Neither list is this long in a real dictionary.
                if (!item.isEmpty() && openList.size() < MAX_IMPORTS) openList.add(item);
            }
        }

        boolean hasOpenList() {
            return openList != null;
        }

        /** Empty if a line does not have the column. */
        String field(String[] fields, String column) {
            final int index = (columns.isEmpty() ? DEFAULT_COLUMNS : columns).indexOf(column);
            return index >= 0 && index < fields.length ? fields[index].trim() : "";
        }
    }

    /** Unlike a {@link java.io.BufferedReader}, this does not keep a line of any length in memory. */
    private final class LineReader implements Closeable {
        private final Reader reader;
        private final char[] buffer = new char[1 << 13];
        private int position;
        private int length;
        private boolean finished;

        LineReader(InputStream in) {
            reader = new InputStreamReader(in, StandardCharsets.UTF_8);
        }

        /** Null at the end. A line longer than the limit is dropped whole, never truncated into a word. */
        @Nullable
        String readLine() throws IOException {
            if (finished) return null;
            StringBuilder line = new StringBuilder();
            boolean overflow = false;
            while (true) {
                if (position == length) {
                    position = 0;
                    length = isFull() ? 0 : Math.max(0, reader.read(buffer));
                    if (length == 0) {
                        finished = true;
                        return overflow ? "" : (Utils.isEmpty(line) ? null : line.toString());
                    }
                    charsRead += length;
                }

                final char c = buffer[position++];
                if (c == '\n' || c == '\r') return overflow ? "" : line.toString();
                if (c == BYTE_ORDER_MARK) continue;
                if (line.length() < MAX_LINE_LENGTH && !overflow) {
                    line.append(c);
                } else {
                    overflow = true;
                }
            }
        }

        @Override
        public void close() throws IOException {
            reader.close();
        }
    }
}
