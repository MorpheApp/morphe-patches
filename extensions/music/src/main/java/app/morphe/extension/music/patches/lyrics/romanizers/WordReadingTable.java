/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3750
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import app.morphe.extension.shared.Logger;

/**
 * The reading of a word, held in a hash table on disk rather than in the heap: a language has
 * hundreds of thousands of words and a lyric touches a few hundred, so opening maps the file and
 * leaves the paging to the kernel. Readings pack one byte per kana, with an escape outside the
 * katakana block; three bytes per kana would cost twenty megabytes more.
 *
 * <p>The file layout, all integers little endian:
 * <pre>
 *   0   magic, eight bytes, which say what dictionary wrote the file
 *   8   the dictionary release the table was built from
 *   12  slot count
 *   16  entry count
 *   20  the offset the records start at
 *   24  how many bytes of records there are
 *   28  one when every record ends with the weight of its reading, else zero
 *   32  slots: one int per slot, the offset of a record plus one, or zero when the slot is empty
 *       records: surface length, surface bytes, reading length, reading bytes, weight as a float
 * </pre>
 */
public final class WordReadingTable {

    public static final int MAX_WORD_LENGTH = 12;
    static final int MAGIC_OFFSET = 0;
    static final int VERSION_OFFSET = 8;
    static final int SLOT_COUNT_OFFSET = 12;
    static final int ENTRY_COUNT_OFFSET = 16;
    static final int RECORDS_OFFSET_FIELD = 20;
    static final int RECORDS_LENGTH_FIELD = 24;
    static final int WEIGHTED_OFFSET = 28;
    static final int HEADER_BYTES = 32;
    // Clearing what the largest table asks for, since passing either ceiling drops the entries
    // that no longer fit rather than failing, and they would only be missed later.
    static final int MAX_FILE_BYTES = 128 << 20;
    private static final int MAX_SLOT_COUNT = 1 << 23;
    /** What a reading weighs when its dictionary gives no weight. */
    static final float DEFAULT_WEIGHT = 1;
    private final ByteBuffer buffer;
    private final int recordsOffset;
    private final int entryCount;
    private final int slotMask;
    private final boolean weighted;

    private WordReadingTable(ByteBuffer buffer, int slotCount) {
        this.buffer = buffer;
        this.recordsOffset = buffer.getInt(RECORDS_OFFSET_FIELD);
        this.entryCount = buffer.getInt(ENTRY_COUNT_OFFSET);
        this.slotMask = slotCount - 1;
        this.weighted = buffer.getInt(WEIGHTED_OFFSET) != 0;
    }

    /** Null when the file is missing, oversized, empty, or is not a table this build can read. */
    public static WordReadingTable open(Path file, byte[] magic) {
        if (file == null || !Files.isRegularFile(file)) {
            return null;
        }
        try {
            long size = Files.size(file);
            if (size < HEADER_BYTES || size > MAX_FILE_BYTES) {
                Logger.printDebug(() -> "Reading table has invalid size " + size + ": " + file);
                return null;
            }

            try (RandomAccessFile handle = new RandomAccessFile(file.toFile(), "r");
                 FileChannel channel = handle.getChannel()) {
                // Checked before the file is mapped, as Windows cannot replace a mapped file.
                ByteBuffer header = ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN);
                handle.readFully(header.array());
                for (int i = 0; i < magic.length; i++) {
                    if (header.get(MAGIC_OFFSET + i) != magic[i]) {
                        Logger.printDebug(() -> "Reading table has invalid magic: " + file);
                        return null;
                    }
                }
                int slots = header.getInt(SLOT_COUNT_OFFSET);
                if (slots <= 0 || slots > MAX_SLOT_COUNT || Integer.bitCount(slots) != 1) {
                    Logger.printDebug(() -> "Reading table has invalid slot count " + slots + ": " + file);
                    return null;
                }
                // Earlier versions kept an empty table for a list that only imports others.
                if (header.getInt(ENTRY_COUNT_OFFSET) == 0) return null;

                MappedByteBuffer mapped = channel.map(FileChannel.MapMode.READ_ONLY, 0, size);
                mapped.order(ByteOrder.LITTLE_ENDIAN);
                return new WordReadingTable(mapped, slots);
            }
        } catch (IOException ex) {
            Logger.printDebug(() -> "Could not open the reading table " + file, ex);
            return null;
        }
    }

    private static int hash(byte[] bytes) {
        int value = 0x811C9DC5;
        for (byte b : bytes) {
            value ^= b & 0xFF;
            value *= 0x01000193;
        }
        return value & 0x7FFFFFFF;
    }

    /** The slot of a word, the empty one it can be put in, or -1 when absent from a full table. */
    private int findSlot(byte[] word) {
        int slot = hash(word) & slotMask;

        for (int probe = 0; probe <= slotMask; probe++) {
            int record = recordAt(slot);
            if (record < 0) return slot;

            int surfaceLength = buffer.get(record) & 0xFF;
            if (surfaceLength == word.length && matches(record + 1, word, word.length)) {
                return slot;
            }
            slot = (slot + 1) & slotMask;
        }
        return -1;
    }

    /** Where the record of a slot starts, or -1 for an empty slot. */
    private int recordAt(int slot) {
        int offset = buffer.getInt(HEADER_BYTES + (slot << 2));
        return offset == 0 ? -1 : recordsOffset + offset - 1;
    }

    /** Where the record of a word starts, or -1 when absent. */
    private int findRecord(String surface) {
        int slot = findSlot(surface.getBytes(StandardCharsets.UTF_8));
        return slot < 0 ? -1 : recordAt(slot);
    }

    /** The reading in katakana, empty for a word listed in kana, or null when absent. */
    @Nullable
    public String reading(String surface) {
        int record = findRecord(surface);
        if (record < 0) return null;

        int lengthAt = record + 1 + (buffer.get(record) & 0xFF);
        return decode(lengthAt + 1, buffer.get(lengthAt) & 0xFF);
    }

    /** How common the reading of a word is. */
    float weight(String surface) {
        int record = weighted ? findRecord(surface) : -1;
        return record < 0 ? DEFAULT_WEIGHT : weightAt(record);
    }

    private float weightAt(int record) {
        int lengthAt = record + 1 + (buffer.get(record) & 0xFF);
        return buffer.getFloat(lengthAt + 1 + (buffer.get(lengthAt) & 0xFF));
    }

    private boolean matches(int start, byte[] query, int length) {
        for (int i = 0; i < length; i++) {
            if (buffer.get(start + i) != query[i]) return false;
        }
        return true;
    }

    /** Unpacks a reading, where one byte stands for a kana and an escape stands for a character. */
    private String decode(int start, int length) {
        StringBuilder out = new StringBuilder(length);
        int i = 0;
        while (i < length) {
            byte value = buffer.get(start + i);
            if (value == 0) {
                out.append(buffer.getChar(start + i + 1));
                i += 3;
            } else {
                out.append(KanaRomanizer.unpack(value));
                i++;
            }
        }
        return out.toString();
    }

    public int size() {
        return entryCount;
    }

    /**
     * Writes a table. Words go in as they are read, so a dictionary of a few hundred
     * megabytes never has to be held anywhere.
     */
    public static final class Builder {

        private final Path file;
        private final ByteBuffer buffer;
        private final int recordsOffset;
        private final int maxFileBytes;
        private final boolean weighted;
        /** The words added so far. */
        final WordReadingTable words;
        private int recordsLength;
        private int entryCount;

        public Builder(Path file, byte[] magic, int slotCount) throws IOException {
            this(file, magic, slotCount, false);
        }

        /** @param weighted Whether to keep the heaviest reading of a word, instead of the first. */
        Builder(Path file, byte[] magic, int slotCount, boolean weighted) throws IOException {
            this.file = file;
            this.weighted = weighted;
            // Room to spare, since streaming the source does not say how many entries there will be.
            this.maxFileBytes = Math.min(MAX_FILE_BYTES,
                    WordReadingTable.HEADER_BYTES + (slotCount << 2) + (96 << 20));
            buffer = ByteBuffer.allocateDirect(maxFileBytes);
            buffer.order(ByteOrder.LITTLE_ENDIAN);
            recordsOffset = HEADER_BYTES + (slotCount << 2);
            for (int i = 0; i < magic.length; i++) {
                buffer.put(MAGIC_OFFSET + i, magic[i]);
            }
            buffer.putInt(SLOT_COUNT_OFFSET, slotCount);
            buffer.putInt(RECORDS_OFFSET_FIELD, recordsOffset);
            buffer.putInt(WEIGHTED_OFFSET, weighted ? 1 : 0);
            words = new WordReadingTable(buffer, slotCount);
        }

        private static byte[] pack(String reading) {
            byte[] out = new byte[reading.length() * 3];
            int length = 0;
            for (int i = 0; i < reading.length(); i++) {
                char c = reading.charAt(i);
                if (KanaRomanizer.isPackable(c)) {
                    out[length++] = KanaRomanizer.pack(c);
                } else {
                    if (length + 3 > out.length) break;
                    // Low byte first, which is the order a character is read back in.
                    out[length++] = 0;
                    out[length++] = (byte) c;
                    out[length++] = (byte) (c >>> 8);
                }
            }
            byte[] packed = new byte[length];
            System.arraycopy(out, 0, packed, 0, length);
            return packed;
        }

        /** The first reading of a surface form wins: the one a listener is likelier to mean. */
        public void put(String surface, String reading) {
            put(surface, reading, DEFAULT_WEIGHT);
        }

        /** The heaviest reading of a surface form wins, and the first of equally heavy ones. */
        void put(String surface, String reading, float weight) {
            if (surface.isEmpty()) return;
            if (surface.length() > MAX_WORD_LENGTH) return;

            byte[] key = surface.getBytes(StandardCharsets.UTF_8);
            if (key.length == 0 || key.length > 0xFF) return;
            byte[] value = pack(reading);
            if (value.length > 0xFF) return;
            int start = recordsOffset + recordsLength;
            int end = start + 2 + key.length + value.length + (weighted ? Float.BYTES : 0);
            if (end > maxFileBytes) return;

            int slot = words.findSlot(key);
            if (slot < 0) return;
            int record = words.recordAt(slot);
            if (record < 0) {
                entryCount++;
            } else if (!weighted || weight <= words.weightAt(record)) {
                return;
            }

            int at = start;
            buffer.put(at++, (byte) key.length);
            for (byte b : key) {
                buffer.put(at++, b);
            }
            buffer.put(at++, (byte) value.length);
            for (byte b : value) {
                buffer.put(at++, b);
            }
            if (weighted) buffer.putFloat(at, weight);
            recordsLength = end - recordsOffset;
            buffer.putInt(HEADER_BYTES + (slot << 2), start - recordsOffset + 1);
        }

        public int size() {
            return entryCount;
        }

        /** Writes the header and writes the table to disk at its exact size. */
        public void finish(int version) throws IOException {
            buffer.putInt(VERSION_OFFSET, version);
            buffer.putInt(ENTRY_COUNT_OFFSET, entryCount);
            buffer.putInt(RECORDS_LENGTH_FIELD, recordsLength);

            int totalBytes = recordsOffset + recordsLength;
            buffer.position(0);
            buffer.limit(totalBytes);

            Files.deleteIfExists(file);
            try (FileChannel channel = FileChannel.open(file,
                    StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE)) {
                while (buffer.hasRemaining()) {
                    int written = channel.write(buffer);
                    if (written <= 0) {
                        throw new IOException("Failed to write data to " + file);
                    }
                }
            }
        }
    }
}
