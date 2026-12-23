/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.innertube.utils;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Writes the fields of a protobuf message that has no message class.
 */
public final class ProtoWriter {
    private static final int WIRE_TYPE_VARINT = 0;
    private static final int WIRE_TYPE_LENGTH_DELIMITED = 2;

    private final ByteArrayOutputStream stream;

    public ProtoWriter() {
        stream = new ByteArrayOutputStream();
    }

    /**
     * @param size The expected number of bytes.
     */
    public ProtoWriter(int size) {
        stream = new ByteArrayOutputStream(size);
    }

    public ProtoWriter writeVarint(int field, long value) {
        writeTag(field, WIRE_TYPE_VARINT);
        writeVarint(value);
        return this;
    }

    public ProtoWriter writeBytes(int field, byte[] value) {
        writeTag(field, WIRE_TYPE_LENGTH_DELIMITED);
        writeVarint(value.length);
        return writeRaw(value);
    }

    public ProtoWriter writeString(int field, String value) {
        return writeBytes(field, value.getBytes(StandardCharsets.UTF_8));
    }

    public ProtoWriter writeMessage(int field, ProtoWriter message) {
        return writeBytes(field, message.toByteArray());
    }

    /**
     * Starts a field. The value must be added after it with {@link #writeRaw(byte[])}.
     */
    public ProtoWriter writeTag(int field, int wireType) {
        writeVarint(((long) field << 3) | wireType);
        return this;
    }

    /**
     * Adds bytes that are already encoded, such as fields of another message.
     */
    public ProtoWriter writeRaw(byte[] data) {
        return writeRaw(data, 0, data.length);
    }

    public ProtoWriter writeRaw(byte[] data, int offset, int length) {
        stream.write(data, offset, length);
        return this;
    }

    private void writeVarint(long value) {
        while ((value & ~0x7FL) != 0) {
            stream.write((int) ((value & 0x7F) | 0x80));
            value >>>= 7;
        }
        stream.write((int) value);
    }

    public boolean isEmpty() {
        return stream.size() == 0;
    }

    public byte[] toByteArray() {
        return stream.toByteArray();
    }
}
