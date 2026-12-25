/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.discordrpc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.TestEnvironment;

public class DiscordWebSocketTest {

    private static final int FIN = 0x80;

    private final List<String> messages = new ArrayList<>();
    private final DiscordWebSocket socket = new DiscordWebSocket("wss://example.com", "Test", new DiscordWebSocket.Listener() {
        @Override
        public void onOpen(DiscordWebSocket socket) {
        }

        @Override
        public void onMessage(DiscordWebSocket socket, String text) {
            messages.add(text);
        }

        @Override
        public void onClose(DiscordWebSocket socket, int code) {
        }
    });

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    private static byte[] frame(int first, String payload) {
        byte[] content = payload.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream frame = new ByteArrayOutputStream();
        frame.write(first);
        if (content.length < 126) {
            frame.write(content.length);
        } else {
            frame.write(126);
            frame.write(content.length >> 8);
            frame.write(content.length);
        }
        frame.write(content, 0, content.length);
        return frame.toByteArray();
    }

    private int read(byte[]... frames) throws IOException {
        ByteArrayOutputStream input = new ByteArrayOutputStream();
        for (byte[] frame : frames) {
            input.write(frame);
        }
        return socket.readMessages(new ByteArrayInputStream(input.toByteArray()));
    }

    @Test
    public void messagesAreReadUntilTheServerCloses() throws IOException {
        final int code = read(
                frame(FIN | 1, "first"),
                frame(1, "sec"), frame(0, "o"), frame(FIN, "nd é"),
                frame(FIN | 1, "x".repeat(300)),
                new byte[]{(byte) (FIN | 8), 2, 0x0F, (byte) 0xA4});
        assertEquals(List.of("first", "second é", "x".repeat(300)), messages);
        assertEquals(4004, code);
        assertEquals("Close without a code", DiscordWebSocket.CLOSE_NORMAL, read(new byte[]{(byte) (FIN | 8), 0}));
    }

    @Test
    public void sentFramesAreMaskedAndCanBeRead() throws IOException {
        for (int length : new int[]{0, 125, 126, 0xFFFF, 0x10000}) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            socket.output = output;
            String text = "é".repeat(length / 2) + "x".repeat(length % 2);
            assertTrue(socket.send(text));

            byte[] frame = output.toByteArray();
            assertTrue("Masked", (frame[1] & 0x80) != 0);
            messages.clear();
            read(frame, new byte[]{(byte) (FIN | 8), 0});
            assertEquals("Length " + length, List.of(text), messages);
        }
    }

    @Test
    public void pingIsAnswered() throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        socket.output = output;
        read(frame(FIN | 9, "ping"), new byte[]{(byte) (FIN | 8), 0});
        byte[] pong = output.toByteArray();
        assertEquals(FIN | 0xA, pong[0] & 0xFF);
        assertEquals("Header, mask and payload", 2 + 4 + 4, pong.length);
        assertEquals(List.of(), messages);
    }

    @Test(expected = EOFException.class)
    public void lostConnection() throws IOException {
        read(frame(FIN | 1, "first"));
    }

    @Test(expected = IOException.class)
    public void messagesHaveALimit() throws IOException {
        read(new byte[]{(byte) (FIN | 1), 127, 0, 0, 0, 0, 0x7F, 0, 0, 0});
    }
}
