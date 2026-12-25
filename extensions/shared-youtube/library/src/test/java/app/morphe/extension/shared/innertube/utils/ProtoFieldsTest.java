/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.innertube.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.google.protobuf.CodedOutputStream;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

public class ProtoFieldsTest {

    @Test
    public void firstFieldOfTheTypeIsUsed() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CodedOutputStream output = CodedOutputStream.newInstance(bytes);
        output.writeInt64(2, 5_000_000_000L);
        output.writeString(2, "first");
        output.writeInt64(2, 7);
        output.writeString(2, "second");
        output.writeString(3, "text");
        output.flush();
        byte[] message = bytes.toByteArray();

        assertEquals("first", ProtoFields.readString(message, 2));
        assertEquals(5_000_000_000L, ProtoFields.readVarint(message, 2, -1));
        assertEquals(-1, ProtoFields.readVarint(message, 3, -1));
        assertNull(ProtoFields.readBytes(message, 4));
    }
}
