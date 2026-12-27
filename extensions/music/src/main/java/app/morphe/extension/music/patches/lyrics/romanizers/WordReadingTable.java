/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3750
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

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
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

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
 *   32  slots: one int per slot, the offset of a record plus one, or zero when the slot is empty
 *       records: surface length, surface bytes, reading length, reading bytes
 *
 * <p>Version 2 records append weight, flags (bit 0: percent, bit 1: weighted) and a
 * next-record offset, chaining several readings per surface form; version 1 is unchanged.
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
    static final int HEADER_BYTES = 32;
    // Clearing what the largest table asks for, since passing either ceiling drops the entries
    // that no longer fit rather than failing, and they would only be missed later.
    static final int MAX_FILE_BYTES = 128 << 20;
    private static final int MAX_SLOT_COUNT = 1 << 23;
    /** Header version marking a multi-candidate record chain (see the class note). */
    static final int VERSION_MULTI = 2;
    private static final int FLAG_PERCENT = 1;
    private static final int FLAG_HAS_WEIGHT = 2;
    /** Bytes a version 2 record carries past its reading: float weight, flags, next offset. */
    private static final int V2_EXTRA_BYTES = 9;
    /** Bound on the readings one surface form may carry, against a hostile or broken source. */
    static final int MAX_CANDIDATES_PER_SURFACE = 128;
    /** librime drops encodings below 5% of a surface form's total weight; readings keep them. */
    private static final double MIN_SIGNIFICANT_RATIO = 0.05;
    private final MappedByteBuffer buffer;
    private final int recordsOffset;
    private final int entryCount;
    private final int slotMask;
    private final boolean multiCandidate;

    private WordReadingTable(MappedByteBuffer buffer, int slotCount) {
        this.buffer = buffer;
        this.recordsOffset = buffer.getInt(RECORDS_OFFSET_FIELD);
        this.entryCount = buffer.getInt(ENTRY_COUNT_OFFSET);
        this.slotMask = slotCount - 1;
        this.multiCandidate = buffer.getInt(VERSION_OFFSET) == VERSION_MULTI;
    }

    /** One reading of a surface form. {@code weight} is a percentage when {@code percent} is set. */
    public record Candidate(String reading, float weight, boolean hasWeight, boolean percent) {
    }

    /** Null when the file is missing, oversized, or is not a table this build can read. */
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
                MappedByteBuffer mapped = channel.map(FileChannel.MapMode.READ_ONLY, 0, size);
                mapped.order(ByteOrder.LITTLE_ENDIAN);
                for (int i = 0; i < magic.length; i++) {
                    if (mapped.get(MAGIC_OFFSET + i) != magic[i]) {
                        Logger.printDebug(() -> "Reading table has invalid magic: " + file);
                        return null;
                    }
                }
                int slots = mapped.getInt(SLOT_COUNT_OFFSET);
                if (slots <= 0 || slots > MAX_SLOT_COUNT || Integer.bitCount(slots) != 1) {
                    Logger.printDebug(() -> "Reading table has invalid slot count " + slots + ": " + file);
                    return null;
                }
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

    /** The first record of {@code query}, or -1 when the surface form is not in the table. */
    private int findRecord(byte[] query) {
        int slot = hash(query) & slotMask;

        for (int probe = 0; probe <= slotMask; probe++) {
            int offset = buffer.getInt(HEADER_BYTES + (slot << 2));
            if (offset == 0) return -1;

            int record = recordsOffset + offset - 1;
            int surfaceLength = buffer.get(record) & 0xFF;
            if (surfaceLength == query.length && matches(record + 1, query, query.length)) {
                return record;
            }
            slot = (slot + 1) & slotMask;
        }
        return -1;
    }

    /** The heaviest reading, empty for a kana-listed word, or null when absent. */
    public String reading(String surface) {
        List<Candidate> candidates = readings(surface);
        return candidates.isEmpty() ? null : candidates.get(0).reading();
    }

    /** Every reading, heaviest first; weighted ones below {@link #MIN_SIGNIFICANT_RATIO} of the
     * total are dropped, unweighted ones never are. Empty when absent. */
    public List<Candidate> readings(String surface) {
        int record = findRecord(surface.getBytes(StandardCharsets.UTF_8));
        if (record < 0) return List.of();

        List<Candidate> out = new ArrayList<>();
        int current = record;
        // A chain longer than the cap can only be a corrupt table; stop instead of circling.
        for (int hops = 0; current >= 0 && hops <= MAX_CANDIDATES_PER_SURFACE; hops++) {
            int surfaceLength = buffer.get(current) & 0xFF;
            int readingStart = current + 2 + surfaceLength;
            int readingLength = buffer.get(current + 1 + surfaceLength) & 0xFF;
            String reading = decode(readingStart, readingLength);
            if (!multiCandidate) {
                out.add(new Candidate(reading, 0f, false, false));
                break;
            }
            int extra = readingStart + readingLength;
            float weight = buffer.getFloat(extra);
            int flags = buffer.get(extra + 4) & 0xFF;
            out.add(new Candidate(reading, weight,
                    (flags & FLAG_HAS_WEIGHT) != 0, (flags & FLAG_PERCENT) != 0));
            int next = buffer.getInt(extra + 5);
            current = next == 0 ? -1 : recordsOffset + next - 1;
        }

        if (out.size() > 1) {
            out.sort((a, b) -> Float.compare(score(b), score(a)));
            double total = 0;
            for (Candidate candidate : out) {
                if (candidate.hasWeight()) total += candidate.weight();
            }
            if (total > 0) {
                List<Candidate> kept = new ArrayList<>(out.size());
                for (Candidate candidate : out) {
                    if (!candidate.hasWeight() || candidate.weight() >= total * MIN_SIGNIFICANT_RATIO) {
                        kept.add(candidate);
                    }
                }
                if (!kept.isEmpty()) out = kept;
            }
        }
        return Collections.unmodifiableList(out);
    }

    private static float score(Candidate candidate) {
        return candidate.hasWeight() ? candidate.weight() : 0f;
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
        private final int slotMask;
        private final boolean multiCandidate;
        private int recordsLength;
        private int entryCount;

        public Builder(Path file, byte[] magic, int slotCount) throws IOException {
            this(file, magic, slotCount, false);
        }

        /** @param multiCandidate allow several readings per surface form (version 2 chains);
         *                       otherwise the first reading wins. */
        public Builder(Path file, byte[] magic, int slotCount, boolean multiCandidate)
                throws IOException {
            this.multiCandidate = multiCandidate;
            this.file = file;
            // Room to spare, since streaming the source does not say how many entries there will be.
            this.maxFileBytes = Math.min(MAX_FILE_BYTES,
                    WordReadingTable.HEADER_BYTES + (slotCount << 2) + (96 << 20));
            buffer = ByteBuffer.allocateDirect(maxFileBytes);
            buffer.order(ByteOrder.LITTLE_ENDIAN);
            slotMask = slotCount - 1;
            recordsOffset = HEADER_BYTES + (slotCount << 2);
            for (int i = 0; i < magic.length; i++) {
                buffer.put(MAGIC_OFFSET + i, magic[i]);
            }
            buffer.putInt(SLOT_COUNT_OFFSET, slotCount);
            buffer.putInt(RECORDS_OFFSET_FIELD, recordsOffset);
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

        /** Adds an unweighted reading; multi-candidate builders chain it instead of replacing. */
        public void put(String surface, String reading) {
            putWeighted(surface, reading, 0f, false, false);
        }

        /** Adds a weighted reading. A {@code percent} weight ranks only within one surface form;
         * re-adding a known reading merges weights instead of duplicating it. */
        public void putWeighted(String surface, String reading, float weight,
                                boolean hasWeight, boolean percent) {
            if (surface.isEmpty()) return;
            if (surface.length() > MAX_WORD_LENGTH) return;

            byte[] key = surface.getBytes(StandardCharsets.UTF_8);
            if (key.length == 0 || key.length > 0xFF) return;
            byte[] value = pack(reading);
            if (value.length > 0xFF) return;
            int extra = multiCandidate ? V2_EXTRA_BYTES : 0;
            if (!Float.isFinite(weight) || weight < 0) {
                weight = 0;
                hasWeight = false;
                percent = false;
            }
            if (recordsOffset + recordsLength + 2 + key.length + value.length + extra
                    > maxFileBytes) {
                return;
            }

            int slot = hash(key) & slotMask;
            int emptySlot = -1;
            for (int probe = 0; probe <= slotMask; probe++) {
                int offset = buffer.getInt(HEADER_BYTES + (slot << 2));
                if (offset == 0) {
                    emptySlot = slot;
                    break;
                }
                int record = recordsOffset + offset - 1;
                int surfaceLength = buffer.get(record) & 0xFF;
                if (surfaceLength == key.length && matches(record + 1, key, key.length)) {
                    if (multiCandidate) {
                        appendCandidate(record, key, value, weight, hasWeight, percent);
                    }
                    return;
                }
                slot = (slot + 1) & slotMask;
            }
            // Full table: never write into a wrapped-around probe slot (it would steal
            // another entry's pointer); existing forms still append above.
            if (emptySlot < 0) return;
            slot = emptySlot;

            int recordStart = recordsOffset + recordsLength;
            int end = writeRecord(recordStart, key, value, weight, hasWeight, percent);
            recordsLength = end - recordsOffset;
            buffer.putInt(HEADER_BYTES + (slot << 2), recordStart - recordsOffset + 1);
            entryCount++;
        }

        /** Writes one record at {@code start} and returns the offset just past it. */
        private int writeRecord(int start, byte[] key, byte[] value, float weight,
                                boolean hasWeight, boolean percent) {
            int at = start;
            buffer.put(at++, (byte) key.length);
            for (byte b : key) {
                buffer.put(at++, b);
            }
            buffer.put(at++, (byte) value.length);
            for (byte b : value) {
                buffer.put(at++, b);
            }
            if (multiCandidate) {
                buffer.putFloat(at, weight);
                at += 4;
                buffer.put(at++, (byte) ((percent ? FLAG_PERCENT : 0)
                        | (hasWeight ? FLAG_HAS_WEIGHT : 0)));
                buffer.putInt(at, 0);
                at += 4;
            }
            return at;
        }

        /** Appends a reading to the chain at {@code first}, merging weights if already present. */
        private void appendCandidate(int first, byte[] key, byte[] value, float weight,
                                     boolean hasWeight, boolean percent) {
            int current = first;
            int last = first;
            int candidates = 0;
            while (current >= 0 && candidates <= MAX_CANDIDATES_PER_SURFACE) {
                candidates++;
                last = current;
                int surfaceLength = buffer.get(current) & 0xFF;
                int readingStart = current + 2 + surfaceLength;
                int readingLength = buffer.get(current + 1 + surfaceLength) & 0xFF;
                if (readingLength == value.length
                        && matches(readingStart, value, value.length)) {
                    int extraAt = readingStart + readingLength;
                    float kept = buffer.getFloat(extraAt);
                    int flags = buffer.get(extraAt + 4) & 0xFF;
                    boolean keptHas = (flags & FLAG_HAS_WEIGHT) != 0;
                    float mine = hasWeight ? weight : 0f;
                    float theirs = keptHas ? kept : 0f;
                    if (mine > theirs) {
                        buffer.putFloat(extraAt, weight);
                        buffer.put(extraAt + 4, (byte) ((percent ? FLAG_PERCENT : 0)
                                | (hasWeight ? FLAG_HAS_WEIGHT : 0)));
                    }
                    return;
                }
                int next = buffer.getInt(readingStart + readingLength + 5);
                current = next == 0 ? -1 : recordsOffset + next - 1;
            }
            if (candidates > MAX_CANDIDATES_PER_SURFACE) return;

            int start = recordsOffset + recordsLength;
            int end = writeRecord(start, key, value, weight, hasWeight, percent);
            recordsLength = end - recordsOffset;
            int lastSurface = buffer.get(last) & 0xFF;
            int lastReading = buffer.get(last + 1 + lastSurface) & 0xFF;
            buffer.putInt(last + 2 + lastSurface + lastReading + 5, start - recordsOffset + 1);
        }

        private boolean matches(int start, byte[] query, int length) {
            for (int i = 0; i < length; i++) {
                if (buffer.get(start + i) != query[i]) return false;
            }
            return true;
        }

        /** Whether the surface form is already in the table being built, candidates included. */
        boolean contains(String surface) {
            byte[] key = surface.getBytes(StandardCharsets.UTF_8);
            int slot = hash(key) & slotMask;
            for (int probe = 0; probe <= slotMask; probe++) {
                int offset = buffer.getInt(HEADER_BYTES + (slot << 2));
                if (offset == 0) return false;
                int record = recordsOffset + offset - 1;
                int surfaceLength = buffer.get(record) & 0xFF;
                if (surfaceLength == key.length && matches(record + 1, key, key.length)) {
                    return true;
                }
                slot = (slot + 1) & slotMask;
            }
            return false;
        }

        public int size() {
            return entryCount;
        }

        /** Writes the header and writes the table to disk at its exact size. */
        public void finish(int version) throws IOException {
            buffer.putInt(VERSION_OFFSET, multiCandidate ? VERSION_MULTI : version);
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
