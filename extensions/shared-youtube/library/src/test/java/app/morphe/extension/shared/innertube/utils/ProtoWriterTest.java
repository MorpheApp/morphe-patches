/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.innertube.utils;

import static org.junit.Assert.assertArrayEquals;

import com.google.protobuf.CodedOutputStream;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

public class ProtoWriterTest {

    @Test
    public void messageIsTheSameAsOfTheProtobufLibrary() throws IOException {
        // Longer than the largest length of one byte.
        String text = "é".repeat(100);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CodedOutputStream output = CodedOutputStream.newInstance(bytes);
        output.writeInt64(1, -1);
        output.writeInt64(48687757, 5_000_000_000L);
        output.writeString(50, text);
        output.writeByteArray(3, new byte[]{0x08, 0x07});
        output.writeInt64(4, 0);
        output.flush();

        assertArrayEquals(bytes.toByteArray(), new ProtoWriter()
                .writeVarint(1, -1)
                .writeVarint(48687757, 5_000_000_000L)
                .writeString(50, text)
                .writeMessage(3, new ProtoWriter().writeVarint(1, 7))
                .writeTag(4, 0).writeRaw(new byte[]{0})
                .toByteArray());
    }
}
