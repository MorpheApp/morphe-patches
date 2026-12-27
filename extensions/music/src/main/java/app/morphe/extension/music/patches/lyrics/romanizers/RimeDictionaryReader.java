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

        /** Null when there is no such file. */
        @Nullable
        InputStream open(String fileName) throws IOException;
    }

    private static final String[] IMPORT_SUFFIXES = {".dict.yaml", ".yaml", ""};
    private static final int MAX_IMPORTS = 32;
    /**
     * A word list of a few hundred thousand lines is already far past a useful size, and the
     * largest real one seen is about twenty million characters. A tiny archive could otherwise
     * unpack to something that takes minutes to read.
     */
    private static final long MAX_CHARS = 64L << 20;
    /** Words listed without a reading are kept in memory until everything else is read. */
    private static final int MAX_WORDS_WITHOUT_READING = 1 << 18;
    private static final int MAX_LINE_LENGTH = 1 << 12;
    private static final char BYTE_ORDER_MARK = 0xFEFF;
    private static final Pattern HEADER_KEY = Pattern.compile("[A-Za-z_][A-Za-z0-9_-]*\\s*:.*");
    private static final Pattern WEIGHT =
            Pattern.compile("([0-9]+\\.?[0-9]*|\\.[0-9]+)([eE][-+]?[0-9]+)?%?");

    private record Word(String text, float weight) {
    }

    private final WordReadingTable.Builder builder;
    private final int maxWords;
    private final RomanizationDictionary.Listener listener;
    private final Queue<String> imports = new ArrayDeque<>();
    private final List<Word> wordsWithoutReading = new ArrayList<>();
    /** What a character is read as inside of words without a reading, where that differs. */
    private final Map<String, String> stems = new HashMap<>();
    private long charsRead;
    private int linesRead;

    /** @param maxWords When to stop, as a table that is almost full takes very long to add to. */
    RimeDictionaryReader(WordReadingTable.Builder builder, int maxWords,
                         RomanizationDictionary.Listener listener) {
        this.builder = builder;
        this.maxWords = maxWords;
        this.listener = listener;
    }

    void read(InputStream dictionary, Imports importedFiles) throws IOException {
        read(dictionary);

        Set<String> known = new HashSet<>();
        String name;
        while ((name = imports.poll()) != null && !isFull()) {
            if (known.size() < MAX_IMPORTS && known.add(name)) {
                readImport(name, importedFiles);
            }
        }

        addWordsWithoutReading();
        if (isFull()) Logger.printDebug(() -> "Rime dictionary is too large to read all of it");
        listener.onBuilding(100);
    }

    private void readImport(String name, Imports importedFiles) throws IOException {
        for (String suffix : IMPORT_SUFFIXES) {
            InputStream dictionary = importedFiles.open(name + suffix);
            if (dictionary != null) {
                read(dictionary);
                return;
            }
        }
        Logger.printDebug(() -> "Rime dictionary imports a file that does not exist: " + name);
    }

    private boolean isFull() {
        return charsRead > MAX_CHARS || builder.size() >= maxWords;
    }

    private void read(InputStream dictionary) throws IOException {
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
                    inHeader = !isEnd && !isWord(line);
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
        imports.addAll(header.imports);
    }

    private static boolean isWord(String headerLine) {
        String text = headerLine.trim();
        return text.indexOf('\t') > 0 && !text.startsWith("#") && !text.startsWith("-")
                && !HEADER_KEY.matcher(text).matches();
    }

    private void readWord(String[] fields, Header header) {
        String text = header.field(fields, "text");
        if (text.isEmpty() || text.length() > WordReadingTable.MAX_WORD_LENGTH) return;

        String stem = header.field(fields, "stem");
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

    /** A share of the usual weight, such as 5%, or an absolute weight. */
    static float parseWeight(String text) {
        // Some lists have notes in this column.
        if (!WEIGHT.matcher(text).matches()) return WordReadingTable.DEFAULT_WEIGHT;

        return text.endsWith("%")
                ? Float.parseFloat(text.substring(0, text.length() - 1)) / 100
                        * WordReadingTable.DEFAULT_WEIGHT
                : Float.parseFloat(text);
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
            if (reading != null) builder.put(word.text, reading, word.weight);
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

        LineReader(InputStream in) {
            reader = new InputStreamReader(in, StandardCharsets.UTF_8);
        }

        /** Null at the end. The rest of a line that is too long is left out. */
        @Nullable
        String readLine() throws IOException {
            StringBuilder line = new StringBuilder();
            while (true) {
                if (position == length) {
                    position = 0;
                    length = isFull() ? 0 : Math.max(0, reader.read(buffer));
                    if (length == 0) return Utils.isEmpty(line) ? null : line.toString();
                    charsRead += length;
                }

                final char c = buffer[position++];
                if (c == '\n' || c == '\r') return line.toString();
                if (c != BYTE_ORDER_MARK && line.length() < MAX_LINE_LENGTH) line.append(c);
            }
        }

        @Override
        public void close() throws IOException {
            reader.close();
        }
    }
}
