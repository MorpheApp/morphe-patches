/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.innertube.utils;

import androidx.annotation.Nullable;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.WireFormat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Reads one field of a protobuf message. If the message has the field more than once, the first is used,
 * and a field of another type is ignored.
 */
public final class ProtoFields {

    private ProtoFields() {
    }

    /**
     * @return The value of a bytes, string or message field, or null if the message does not have the field.
     */
    @Nullable
    public static byte[] readBytes(byte[] message, int field) throws IOException {
        CodedInputStream input = find(message, field, WireFormat.WIRETYPE_LENGTH_DELIMITED);
        return input == null ? null : input.readByteArray();
    }

    @Nullable
    public static String readString(byte[] message, int field) throws IOException {
        byte[] bytes = readBytes(message, field);
        return bytes == null ? null : new String(bytes, StandardCharsets.UTF_8);
    }

    public static long readVarint(byte[] message, int field, long defaultValue) throws IOException {
        CodedInputStream input = find(message, field, WireFormat.WIRETYPE_VARINT);
        return input == null ? defaultValue : input.readInt64();
    }

    /**
     * @return The message at the value of the field, or null if the message does not have the field.
     */
    @Nullable
    private static CodedInputStream find(byte[] message, int field, int wireType) throws IOException {
        CodedInputStream input = CodedInputStream.newInstance(message);
        for (int tag; (tag = input.readTag()) != 0; ) {
            if (WireFormat.getTagFieldNumber(tag) == field && WireFormat.getTagWireType(tag) == wireType) {
                return input;
            }
            input.skipField(tag);
        }
        return null;
    }
}
