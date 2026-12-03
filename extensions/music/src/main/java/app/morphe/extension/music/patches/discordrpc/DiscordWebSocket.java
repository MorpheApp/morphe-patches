/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.discordrpc;

import androidx.annotation.Nullable;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Locale;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

import app.morphe.extension.shared.Logger;

/**
 * Minimal RFC 6455 WebSocket client for text messages over TLS.
 * Android has no WebSocket client of its own, and the app has none that can be used.
 * <p>
 * Each connection reads on its own thread. Listener callbacks run on that thread.
 */
final class DiscordWebSocket {

    interface Listener {
        void onOpen(DiscordWebSocket socket);

        void onMessage(DiscordWebSocket socket, String text);

        /**
         * Called once when the connection ends for any reason, including a failed connect,
         * but not after {@link #close(int)}.
         *
         * @param code Close code of the server, or {@link #CLOSE_ABNORMAL} if there was none.
         */
        void onClose(DiscordWebSocket socket, int code);
    }

    static final int CLOSE_NORMAL = 1000;
    static final int CLOSE_ABNORMAL = 1006;

    private static final String ACCEPT_KEY_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final int TLS_PORT = 443;
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int MAX_MESSAGE_BYTES = 16 * 1024 * 1024;

    private static final int OPCODE_CONTINUATION = 0x0;
    private static final int OPCODE_TEXT = 0x1;
    private static final int OPCODE_CLOSE = 0x8;
    private static final int OPCODE_PING = 0x9;
    private static final int OPCODE_PONG = 0xA;

    private static final int FIN_BIT = 0x80;
    private static final int MASK_BIT = 0x80;
    private static final int OPCODE_BITS = 0x0F;
    private static final int LENGTH_BITS = 0x7F;
    private static final int LENGTH_16_BIT = 126;
    private static final int LENGTH_64_BIT = 127;
    private static final int MAX_7_BIT_LENGTH = 125;
    private static final int MAX_16_BIT_LENGTH = 0xFFFF;

    private static final SecureRandom random = new SecureRandom();

    private final URI uri;
    private final String userAgent;
    private final Listener listener;
    private final Object writeLock = new Object();

    @Nullable
    private volatile Socket socket;
    @Nullable
    private volatile OutputStream output;
    private volatile boolean closedByClient;

    DiscordWebSocket(String url, String userAgent, Listener listener) {
        this.uri = URI.create(url);
        this.userAgent = userAgent;
        this.listener = listener;
    }

    /**
     * Connects and reads on a new thread.
     */
    void start() {
        Thread thread = new Thread(this::run, "Morphe Discord gateway");
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * @return If the text was written. Safe to call from any thread.
     */
    boolean send(String text) {
        return writeFrame(OPCODE_TEXT, text.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Sends a close frame and closes the connection. The listener is not called afterwards.
     * Safe to call from any thread.
     */
    void close(int code) {
        if (closedByClient) return;
        closedByClient = true;
        writeFrame(OPCODE_CLOSE, new byte[]{(byte) (code >> 8), (byte) code});
        closeSocket();
    }

    private void run() {
        int closeCode = CLOSE_ABNORMAL;
        try {
            InputStream input = connect();
            if (closedByClient) return;
            listener.onOpen(this);
            closeCode = readMessages(input);
        } catch (Exception ex) {
            if (!closedByClient) {
                Logger.printDebug(() -> "Discord gateway connection failed", ex);
            }
        } finally {
            closeSocket();
            if (!closedByClient) {
                listener.onClose(this, closeCode);
            }
        }
    }

    private InputStream connect() throws IOException, NoSuchAlgorithmException {
        String host = uri.getHost();
        int port = uri.getPort() == -1 ? TLS_PORT : uri.getPort();

        Socket plain = new Socket();
        socket = plain;
        plain.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
        // Layering on a connected socket with the host name sends the name for SNI.
        SSLSocket tls = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                .createSocket(plain, host, port, true);
        socket = tls;
        tls.setSoTimeout(CONNECT_TIMEOUT_MS);
        tls.startHandshake();
        // Plain SSL sockets check the certificate chain but not the host name.
        if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, tls.getSession())) {
            throw new SSLPeerUnverifiedException("Certificate does not match " + host);
        }

        InputStream input = new BufferedInputStream(tls.getInputStream());
        OutputStream out = tls.getOutputStream();

        byte[] keyBytes = new byte[16];
        random.nextBytes(keyBytes);
        String key = Base64.getEncoder().encodeToString(keyBytes);

        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        if (uri.getRawQuery() != null) {
            path += "?" + uri.getRawQuery();
        }
        String request = "GET " + path + " HTTP/1.1\r\n"
                + "Host: " + host + "\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + key + "\r\n"
                + "Sec-WebSocket-Version: 13\r\n"
                + "User-Agent: " + userAgent + "\r\n"
                + "\r\n";
        out.write(request.getBytes(StandardCharsets.US_ASCII));
        out.flush();

        String statusLine = readHeaderLine(input);
        if (!statusLine.startsWith("HTTP/1.1 101")) {
            throw new IOException("Unexpected handshake response: " + statusLine);
        }

        String accept = null;
        String line;
        while (!(line = readHeaderLine(input)).isEmpty()) {
            int colon = line.indexOf(':');
            if (colon > 0 && line.substring(0, colon).trim().toLowerCase(Locale.ROOT)
                    .equals("sec-websocket-accept")) {
                accept = line.substring(colon + 1).trim();
            }
        }

        byte[] digest = MessageDigest.getInstance("SHA-1").digest(
                (key + ACCEPT_KEY_GUID).getBytes(StandardCharsets.US_ASCII));
        if (!Base64.getEncoder().encodeToString(digest).equals(accept)) {
            throw new IOException("Invalid Sec-WebSocket-Accept: " + accept);
        }

        // Discord heartbeats detect a dead connection, so reads may block without a limit.
        tls.setSoTimeout(0);
        output = out;
        return input;
    }

    /**
     * @return Close code of the server.
     */
    private int readMessages(InputStream input) throws IOException {
        ByteArrayOutputStream fragments = new ByteArrayOutputStream();

        while (!closedByClient) {
            int first = readByte(input);
            int second = readByte(input);
            boolean fin = (first & FIN_BIT) != 0;
            int opcode = first & OPCODE_BITS;

            long length = second & LENGTH_BITS;
            if (length == LENGTH_16_BIT) {
                length = (readByte(input) << 8) | readByte(input);
            } else if (length == LENGTH_64_BIT) {
                length = 0;
                for (int i = 0; i < 8; i++) {
                    length = (length << 8) | readByte(input);
                }
            }
            if (length < 0 || fragments.size() + length > MAX_MESSAGE_BYTES) {
                throw new IOException("Message too large: " + length);
            }

            byte[] mask = (second & MASK_BIT) != 0 ? readFully(input, 4) : null;
            byte[] payload = readFully(input, (int) length);
            if (mask != null) {
                for (int i = 0; i < payload.length; i++) {
                    payload[i] ^= mask[i % 4];
                }
            }

            switch (opcode) {
                case OPCODE_TEXT:
                case OPCODE_CONTINUATION:
                    fragments.write(payload);
                    if (fin) {
                        String text = fragments.toString(StandardCharsets.UTF_8.name());
                        fragments.reset();
                        listener.onMessage(this, text);
                    }
                    break;
                case OPCODE_PING:
                    writeFrame(OPCODE_PONG, payload);
                    break;
                case OPCODE_CLOSE:
                    return payload.length >= 2
                            ? ((payload[0] & 0xFF) << 8) | (payload[1] & 0xFF)
                            : CLOSE_NORMAL;
                default:
                    // Pong, or binary which Discord does not send with JSON encoding.
                    break;
            }
        }

        return CLOSE_NORMAL;
    }

    private boolean writeFrame(int opcode, byte[] payload) {
        OutputStream out = output;
        if (out == null) return false;

        int length = payload.length;
        ByteArrayOutputStream frame = new ByteArrayOutputStream(length + 14);
        frame.write(FIN_BIT | opcode);
        // Client frames must be masked.
        if (length <= MAX_7_BIT_LENGTH) {
            frame.write(MASK_BIT | length);
        } else if (length <= MAX_16_BIT_LENGTH) {
            frame.write(MASK_BIT | LENGTH_16_BIT);
            frame.write(length >> 8);
            frame.write(length);
        } else {
            frame.write(MASK_BIT | LENGTH_64_BIT);
            for (int shift = 56; shift >= 0; shift -= 8) {
                frame.write((int) ((long) length >> shift));
            }
        }

        byte[] mask = new byte[4];
        random.nextBytes(mask);
        frame.write(mask, 0, mask.length);
        for (int i = 0; i < length; i++) {
            frame.write(payload[i] ^ mask[i % 4]);
        }

        synchronized (writeLock) {
            try {
                out.write(frame.toByteArray());
                out.flush();
                return true;
            } catch (IOException ex) {
                Logger.printDebug(() -> "Discord gateway write failed", ex);
                return false;
            }
        }
    }

    private void closeSocket() {
        output = null;
        Socket current = socket;
        if (current == null) return;
        try {
            current.close();
        } catch (IOException ex) {
            Logger.printDebug(() -> "Discord gateway socket close failed", ex);
        }
    }

    private static int readByte(InputStream input) throws IOException {
        int value = input.read();
        if (value < 0) throw new EOFException();
        return value;
    }

    private static byte[] readFully(InputStream input, int length) throws IOException {
        byte[] data = new byte[length];
        int offset = 0;
        while (offset < length) {
            int read = input.read(data, offset, length - offset);
            if (read < 0) throw new EOFException();
            offset += read;
        }
        return data;
    }

    private static String readHeaderLine(InputStream input) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        int value;
        while ((value = readByte(input)) != '\n') {
            if (value != '\r') line.write(value);
        }
        return line.toString(StandardCharsets.US_ASCII.name());
    }
}
