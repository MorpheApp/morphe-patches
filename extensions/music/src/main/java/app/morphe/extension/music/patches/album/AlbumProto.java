/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5141
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.album;

import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads and rewrites the few protobuf fields of InnerTube messages this patch changes.
 * Every other field is copied byte for byte, so nothing the app reads is lost.
 */
final class AlbumProto {

    private static final int WIRE_VARINT = 0;
    private static final int WIRE_FIXED64 = 1;
    private static final int WIRE_LENGTH_DELIMITED = 2;
    private static final int WIRE_FIXED32 = 5;

    private static final int FIXED64_LENGTH = 8;
    private static final int FIXED32_LENGTH = 4;
    private static final int MAX_VARINT_SHIFT = 64;
    /**
     * A tag and a varint value of 10 bytes each at most.
     */
    private static final int MAX_VARINT_FIELD_LENGTH = 20;
    private static final int VARINT_BITS = 7;
    private static final int VARINT_MASK = 0x7F;
    private static final int VARINT_CONTINUE = 0x80;
    private static final int WIRE_TYPE_BITS = 3;
    private static final int WIRE_TYPE_MASK = 0x7;

    /**
     * Rewrites a message, or returns null to leave it unchanged.
     */
    interface Transform {
        @Nullable
        byte[] apply(byte[] message);
    }

    /**
     * One field of a message, as positions in the bytes of the message.
     */
    static final class Field {
        final int number;
        final int wireType;
        /** Start of the tag of the field. */
        final int start;
        /** Start of the value, after the length for a length delimited field. */
        final int valueStart;
        final int end;
        final long varint;

        private Field(int number, int wireType, int start, int valueStart, int end, long varint) {
            this.number = number;
            this.wireType = wireType;
            this.start = start;
            this.valueStart = valueStart;
            this.end = end;
            this.varint = varint;
        }

        boolean isMessage() {
            return wireType == WIRE_LENGTH_DELIMITED;
        }
    }

    private AlbumProto() {
    }

    /**
     * @throws IllegalArgumentException If the bytes are not a protobuf message.
     */
    static List<Field> parse(byte[] data) {
        return parse(data, 0, data.length);
    }

    /**
     * Parses the value of a message field in place. The fields have positions in the same bytes.
     */
    static List<Field> parse(byte[] data, Field message) {
        return parse(data, message.valueStart, message.end);
    }

    private static List<Field> parse(byte[] data, int start, int end) {
        List<Field> fields = new ArrayList<>();
        int[] position = {start};
        while (position[0] < end) {
            final int fieldStart = position[0];
            final long key = readVarint(data, position, end);
            final int number = (int) (key >>> WIRE_TYPE_BITS);
            final int wireType = (int) (key & WIRE_TYPE_MASK);
            if (number <= 0) throw new IllegalArgumentException("Invalid field number");

            switch (wireType) {
                case WIRE_VARINT -> {
                    final int valueStart = position[0];
                    final long value = readVarint(data, position, end);
                    fields.add(new Field(number, wireType, fieldStart, valueStart, position[0], value));
                }
                case WIRE_FIXED64 -> fields.add(skip(position, end, number, wireType, fieldStart, FIXED64_LENGTH));
                case WIRE_FIXED32 -> fields.add(skip(position, end, number, wireType, fieldStart, FIXED32_LENGTH));
                case WIRE_LENGTH_DELIMITED -> {
                    final long length = readVarint(data, position, end);
                    if (length < 0 || length > end - position[0]) {
                        throw new IllegalArgumentException("Truncated field");
                    }
                    fields.add(skip(position, end, number, wireType, fieldStart, (int) length));
                }
                default -> throw new IllegalArgumentException("Unsupported wire type: " + wireType);
            }
        }
        return fields;
    }

    private static Field skip(int[] position, int end, int number, int wireType, int start, int length) {
        final int valueStart = position[0];
        if (length > end - valueStart) throw new IllegalArgumentException("Truncated field");
        position[0] = valueStart + length;
        return new Field(number, wireType, start, valueStart, position[0], 0);
    }

    private static long readVarint(byte[] data, int[] position, int end) {
        long result = 0;
        for (int shift = 0; shift < MAX_VARINT_SHIFT; shift += VARINT_BITS) {
            if (position[0] >= end) throw new IllegalArgumentException("Truncated varint");
            final int b = data[position[0]++];
            result |= (long) (b & VARINT_MASK) << shift;
            if ((b & VARINT_CONTINUE) == 0) return result;
        }
        throw new IllegalArgumentException("Malformed varint");
    }

    static byte[] value(byte[] data, Field field) {
        byte[] value = new byte[field.end - field.valueStart];
        System.arraycopy(data, field.valueStart, value, 0, value.length);
        return value;
    }

    /**
     * @return The first length delimited field with the number, or null if there is none.
     */
    @Nullable
    static byte[] bytesField(@Nullable byte[] message, int number) {
        if (message == null) return null;
        for (Field field : parse(message)) {
            if (field.number == number && field.isMessage()) return value(message, field);
        }
        return null;
    }

    /**
     * @return The field as text, or an empty string if there is none.
     */
    static String stringField(@Nullable byte[] message, int number) {
        byte[] value = bytesField(message, number);
        return value == null ? "" : new String(value, StandardCharsets.UTF_8);
    }

    /**
     * @return The first varint field with the number, or the default value if there is none.
     */
    static long varintField(@Nullable byte[] message, int number) {
        if (message == null) return 0;
        for (Field field : parse(message)) {
            if (field.number == number && field.wireType == WIRE_VARINT) return field.varint;
        }
        return 0;
    }

    /**
     * Rewrites every message found at the path, and returns null if none was rewritten.
     * Each element of the path is a field number, and repeated fields are all followed.
     */
    @Nullable
    static byte[] rewritePath(byte[] message, int[] path, Transform transform) {
        return rewritePaths(message, new int[][]{path}, new Transform[]{transform});
    }

    /**
     * Rewrites every message found at each path, and returns null if none was rewritten.
     * The paths start with different field numbers, and are rewritten in the order given.
     * <p>
     * The messages around the rewritten ones are copied only once, into the result.
     */
    @Nullable
    static byte[] rewritePaths(byte[] message, int[][] paths, Transform[] transforms) {
        Rewritten rewritten = null;
        List<Field> fields = parse(message);
        for (int i = 0; i < paths.length; i++) {
            for (Field field : fields) {
                if (field.number != paths[i][0] || !field.isMessage()) continue;

                Rewritten value = rewriteValue(message, field, paths[i], 1, transforms[i]);
                if (value == null) continue;

                if (rewritten == null) rewritten = new Rewritten(message, 0, message.length);
                rewritten.replace(field, value);
            }
        }
        if (rewritten == null) return null;

        byte[] out = new byte[rewritten.length];
        rewritten.writeTo(out, 0);
        return out;
    }

    @Nullable
    private static Rewritten rewriteValue(byte[] data, Field message, int[] path, int depth, Transform transform) {
        if (depth == path.length) {
            byte[] value = transform.apply(value(data, message));
            return value == null ? null : new Rewritten(value, 0, value.length);
        }

        Rewritten rewritten = null;
        for (Field field : parse(data, message)) {
            if (field.number != path[depth] || !field.isMessage()) continue;

            Rewritten value = rewriteValue(data, field, path, depth + 1, transform);
            if (value == null) continue;

            if (rewritten == null) rewritten = new Rewritten(data, message.valueStart, message.end);
            rewritten.replace(field, value);
        }
        return rewritten;
    }

    /**
     * A range of a message with some of its length delimited fields replaced by new values.
     */
    private static final class Rewritten {
        private final byte[] data;
        private final int start;
        private final int end;
        /** The replaced fields, in the order of the message. */
        private final List<Field> fields = new ArrayList<>();
        private final List<Rewritten> values = new ArrayList<>();
        int length;

        Rewritten(byte[] data, int start, int end) {
            this.data = data;
            this.start = start;
            this.end = end;
            this.length = end - start;
        }

        void replace(Field field, Rewritten value) {
            int i = fields.size();
            while (i > 0 && fields.get(i - 1).start > field.start) i--;
            fields.add(i, field);
            values.add(i, value);
            length += varintLength(((long) field.number << WIRE_TYPE_BITS) | WIRE_LENGTH_DELIMITED)
                    + varintLength(value.length) + value.length - (field.end - field.start);
        }

        int writeTo(byte[] out, int position) {
            int copied = start;
            for (int i = 0; i < fields.size(); i++) {
                Field field = fields.get(i);
                Rewritten value = values.get(i);
                System.arraycopy(data, copied, out, position, field.start - copied);
                position += field.start - copied;
                position = writeVarint(out, position,
                        ((long) field.number << WIRE_TYPE_BITS) | WIRE_LENGTH_DELIMITED);
                position = writeVarint(out, position, value.length);
                position = value.writeTo(out, position);
                copied = field.end;
            }
            System.arraycopy(data, copied, out, position, end - copied);
            return position + end - copied;
        }
    }

    static void writeRaw(ByteArrayOutputStream out, byte[] message, Field field) {
        out.write(message, field.start, field.end - field.start);
    }

    static void writeBytes(ByteArrayOutputStream out, int number, byte[] value) {
        writeVarint(out, ((long) number << WIRE_TYPE_BITS) | WIRE_LENGTH_DELIMITED);
        writeVarint(out, value.length);
        out.write(value, 0, value.length);
    }

    static void writeString(ByteArrayOutputStream out, int number, String value) {
        writeBytes(out, number, value.getBytes(StandardCharsets.UTF_8));
    }

    static void writeVarintField(ByteArrayOutputStream out, int number, long value) {
        writeVarint(out, ((long) number << WIRE_TYPE_BITS) | WIRE_VARINT);
        writeVarint(out, value);
    }

    /**
     * @return The message with the varint field set to the value, in place of any it had.
     */
    static byte[] withVarintField(byte[] message, int number, long value) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(message.length + MAX_VARINT_FIELD_LENGTH);
        for (Field field : parse(message)) {
            if (field.number != number) writeRaw(out, message, field);
        }
        writeVarintField(out, number, value);
        return out.toByteArray();
    }

    private static void writeVarint(ByteArrayOutputStream out, long value) {
        while ((value & ~VARINT_MASK) != 0) {
            out.write((int) ((value & VARINT_MASK) | VARINT_CONTINUE));
            value >>>= VARINT_BITS;
        }
        out.write((int) value);
    }

    private static int writeVarint(byte[] out, int position, long value) {
        while ((value & ~VARINT_MASK) != 0) {
            out[position++] = (byte) ((value & VARINT_MASK) | VARINT_CONTINUE);
            value >>>= VARINT_BITS;
        }
        out[position++] = (byte) value;
        return position;
    }

    private static int varintLength(long value) {
        int length = 1;
        while ((value & ~VARINT_MASK) != 0) {
            length++;
            value >>>= VARINT_BITS;
        }
        return length;
    }
}
