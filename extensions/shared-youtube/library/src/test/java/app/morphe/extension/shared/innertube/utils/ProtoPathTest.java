/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.innertube.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import com.google.protobuf.CodedOutputStream;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;

public class ProtoPathTest {

    private interface Writer {
        void write(CodedOutputStream output) throws IOException;
    }

    private static byte[] message(Writer writer) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CodedOutputStream output = CodedOutputStream.newInstance(bytes);
        writer.write(output);
        output.flush();
        return bytes.toByteArray();
    }

    @Test
    public void findsNestedVarint() throws IOException {
        byte[] nested = message(output -> {
            output.writeString(1, "text");
            output.writeFixed64(2, 5);
            output.writeInt32(168777401, 7);
        });
        byte[] message = message(output -> {
            output.writeInt32(1, 300);
            output.writeByteArray(3, nested);
            output.writeInt32(4, 9);
        });

        final int index = ProtoPath.findVarint(message, 3, 168777401);

        assertEquals(7, message[index]);
        // It is the position in the whole message, so the value can be changed in place.
        message[index] = 6;
        assertEquals(index, ProtoPath.findVarint(message, 3, 168777401));
        assertEquals(9, message[ProtoPath.findVarint(message, 4)]);
    }

    @Test
    public void indexIsTheFirstByteOfALongVarint() throws IOException {
        byte[] message = message(output -> output.writeInt32(1, 300));

        assertEquals(1, ProtoPath.findVarint(message, 1));
        assertEquals((byte) 0xAC, message[1]);
    }

    @Test
    public void fieldThatIsMissingOrOfAnotherTypeIsNotFound() throws IOException {
        byte[] nested = message(output -> output.writeString(1, "text"));
        byte[] message = message(output -> {
            output.writeInt32(1, 5);
            output.writeByteArray(3, nested);
        });

        assertEquals(-1, ProtoPath.findVarint(message, 2));
        assertEquals(-1, ProtoPath.findVarint(message, 3));
        assertEquals(-1, ProtoPath.findVarint(message, 1, 1));
        assertEquals(-1, ProtoPath.findVarint(message, 3, 1));
        assertEquals(-1, ProtoPath.findVarint(message, 3, 2));
        assertEquals(-1, ProtoPath.findVarint(new byte[0], 1));
    }

    @Test
    public void onlyTheFirstNestedMessageIsSearched() throws IOException {
        byte[] first = message(output -> output.writeInt32(1, 5));
        byte[] second = message(output -> output.writeInt32(2, 6));
        byte[] message = message(output -> {
            output.writeByteArray(3, first);
            output.writeByteArray(3, second);
        });

        assertEquals(5, message[ProtoPath.findVarint(message, 3, 1)]);
        assertEquals(-1, ProtoPath.findVarint(message, 3, 2));
    }

    @Test
    public void truncatedMessageThrows() throws IOException {
        byte[] nested = message(output -> output.writeInt32(2, 300));
        byte[] message = message(output -> output.writeByteArray(3, nested));

        for (int length = 1; length < message.length; length++) {
            byte[] truncated = Arrays.copyOf(message, length);
            assertThrows(IOException.class, () -> ProtoPath.findVarint(truncated, 3, 2));
        }
    }
}
