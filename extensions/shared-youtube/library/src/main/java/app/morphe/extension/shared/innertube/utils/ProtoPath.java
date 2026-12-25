/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.innertube.utils;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.WireFormat;

import java.io.IOException;

/**
 * Finds a field in the bytes of a proto message without parsing or copying the message.
 */
public final class ProtoPath {

    private ProtoPath() {
    }

    /**
     * @param path Field numbers of the nested messages, and last of a varint field.
     *             If a message has the field of a nested message more than once, the first is used.
     * @return Index of the first byte of the varint, or -1 if the message does not have the field.
     */
    public static int findVarint(byte[] message, int... path) throws IOException {
        int start = 0;
        int end = message.length;
        for (int depth = 0; depth < path.length; depth++) {
            final boolean isVarint = depth == path.length - 1;
            final int expectedType = isVarint
                    ? WireFormat.WIRETYPE_VARINT
                    : WireFormat.WIRETYPE_LENGTH_DELIMITED;
            CodedInputStream input = CodedInputStream.newInstance(message, start, end - start);
            int nestedStart = -1;
            while (!input.isAtEnd()) {
                final int tag = input.readTag();
                if (WireFormat.getTagFieldNumber(tag) != path[depth] || WireFormat.getTagWireType(tag) != expectedType) {
                    input.skipField(tag);
                } else if (isVarint) {
                    final int position = start + input.getTotalBytesRead();
                    input.skipField(tag); // Throws if the message ends inside the varint.
                    return position;
                } else {
                    final int length = input.readRawVarint32();
                    nestedStart = start + input.getTotalBytesRead();
                    if (length < 0 || length > end - nestedStart) {
                        throw new InvalidProtocolBufferException("Nested message is longer than its parent");
                    }
                    end = nestedStart + length;
                    break;
                }
            }
            if (nestedStart < 0) {
                return -1;
            }
            start = nestedStart;
        }
        return -1;
    }
}
