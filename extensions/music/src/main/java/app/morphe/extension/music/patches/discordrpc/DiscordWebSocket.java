/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5609
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.discordrpc;

import android.util.Base64;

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
import java.security.SecureRandom;
import java.util.Locale;

import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

import app.morphe.extension.shared.Logger;

/**
 * Minimal RFC 6455 WebSocket client over TLS/TCP with zero external dependencies.
 */
public final class DiscordWebSocket {
    private static final String WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final int OP_CONTINUATION = 0x0;
    private static final int OP_TEXT = 0x1;
    private static final int OP_CLOSE = 0x8;
    private static final int OP_PING = 0x9;
    private static final int OP_PONG = 0xA;

    public interface Listener {
        void onOpen();
        void onTextMessage(String text);
        void onClose(int code, String reason);
        void onError(Throwable error);
    }

    private final URI uri;
    private final String userAgent;
    private final Listener listener;
    private final SecureRandom random = new SecureRandom();
    private final Object writeLock = new Object();

    private volatile Socket socket;
    private volatile OutputStream out;
    private volatile boolean open;
    private volatile boolean closedByClient;

    public DiscordWebSocket(String url, String userAgent, Listener listener) {
        this.uri = URI.create(url);
        this.userAgent = userAgent;
        this.listener = listener;
    }

    public boolean isOpen() {
        return open && !closedByClient;
    }

    public void connectAndListen() {
        try {
            String host = uri.getHost();
            boolean tls = "wss".equalsIgnoreCase(uri.getScheme());
            int port = uri.getPort() != -1 ? uri.getPort() : (tls ? 443 : 80);
            String path = (uri.getRawPath() == null || uri.getRawPath().isEmpty()) ? "/" : uri.getRawPath();
            if (uri.getRawQuery() != null) {
                path += "?" + uri.getRawQuery();
            }

            Socket rawSocket;
            if (tls) {
                SSLSocket sslSocket = (SSLSocket) SSLSocketFactory.getDefault().createSocket();
                sslSocket.connect(new InetSocketAddress(host, port), 15000);
                sslSocket.startHandshake();
                rawSocket = sslSocket;
            } else {
                rawSocket = new Socket();
                rawSocket.connect(new InetSocketAddress(host, port), 15000);
            }
            rawSocket.setSoTimeout(0);
            this.socket = rawSocket;

            InputStream in = new BufferedInputStream(rawSocket.getInputStream());
            OutputStream os = rawSocket.getOutputStream();
            this.out = os;

            byte[] keyBytes = new byte[16];
            random.nextBytes(keyBytes);
            String secKey = Base64.encodeToString(keyBytes, Base64.NO_WRAP);

            StringBuilder req = new StringBuilder();
            req.append("GET ").append(path).append(" HTTP/1.1\r\n");
            req.append("Host: ").append(host).append("\r\n");
            req.append("Upgrade: websocket\r\n");
            req.append("Connection: Upgrade\r\n");
            req.append("Sec-WebSocket-Key: ").append(secKey).append("\r\n");
            req.append("Sec-WebSocket-Version: 13\r\n");
            if (userAgent != null && !userAgent.isEmpty()) {
                req.append("User-Agent: ").append(userAgent).append("\r\n");
            }
            req.append("\r\n");

            os.write(req.toString().getBytes(StandardCharsets.US_ASCII));
            os.flush();

            String statusLine = readHttpLine(in);
            if (statusLine == null || !statusLine.contains("101")) {
                throw new IOException("WebSocket handshake failed: " + statusLine);
            }

            String acceptHeader = null;
            String line;
            while ((line = readHttpLine(in)) != null && !line.isEmpty()) {
                int colon = line.indexOf(':');
                if (colon > 0) {
                    String name = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                    if ("sec-websocket-accept".equals(name)) {
                        acceptHeader = line.substring(colon + 1).trim();
                    }
                }
            }

            String expectedAccept = computeAccept(secKey);
            if (!expectedAccept.equals(acceptHeader)) {
                throw new IOException("Invalid Sec-WebSocket-Accept header");
            }

            open = true;
            listener.onOpen();
            readLoop(in);
        } catch (Throwable t) {
            if (!closedByClient) {
                listener.onError(t);
            }
            notifyCloseOnce(4000, t.getMessage());
        } finally {
            closeQuietly();
        }
    }

    private void readLoop(InputStream in) throws IOException {
        ByteArrayOutputStream fragmentedBuffer = new ByteArrayOutputStream();
        int fragmentedOpcode = -1;

        while (!closedByClient) {
            int b1 = in.read();
            if (b1 < 0) {
                notifyCloseOnce(1006, "EOF");
                return;
            }
            int b2 = in.read();
            if (b2 < 0) {
                notifyCloseOnce(1006, "EOF");
                return;
            }

            boolean fin = (b1 & 0x80) != 0;
            int opcode = b1 & 0x0F;
            boolean masked = (b2 & 0x80) != 0;
            long payloadLen = b2 & 0x7F;

            if (payloadLen == 126) {
                payloadLen = ((in.read() & 0xFFL) << 8) | (in.read() & 0xFFL);
            } else if (payloadLen == 127) {
                payloadLen = 0;
                for (int i = 0; i < 8; i++) {
                    int b = in.read();
                    if (b < 0) throw new EOFException("Unexpected EOF in 64-bit length");
                    payloadLen = (payloadLen << 8) | (b & 0xFFL);
                }
            }

            if (payloadLen > 16 * 1024 * 1024) {
                throw new IOException("WebSocket frame too large: " + payloadLen);
            }

            byte[] maskKey = null;
            if (masked) {
                maskKey = readExact(in, 4);
            }

            byte[] payload = readExact(in, (int) payloadLen);
            if (masked && maskKey != null) {
                for (int i = 0; i < payload.length; i++) {
                    payload[i] ^= maskKey[i % 4];
                }
            }

            switch (opcode) {
                case OP_TEXT:
                    if (fin) {
                        listener.onTextMessage(new String(payload, StandardCharsets.UTF_8));
                    } else {
                        fragmentedOpcode = OP_TEXT;
                        fragmentedBuffer.reset();
                        fragmentedBuffer.write(payload);
                    }
                    break;
                case OP_CONTINUATION:
                    if (fragmentedOpcode == OP_TEXT) {
                        fragmentedBuffer.write(payload);
                        if (fin) {
                            String msg = fragmentedBuffer.toString(StandardCharsets.UTF_8.name());
                            fragmentedOpcode = -1;
                            fragmentedBuffer.reset();
                            listener.onTextMessage(msg);
                        }
                    }
                    break;
                case OP_PING:
                    sendFrame(OP_PONG, payload);
                    break;
                case OP_PONG:
                    break;
                case OP_CLOSE:
                    int closeCode = 1000;
                    String closeReason = "";
                    if (payload.length >= 2) {
                        closeCode = ((payload[0] & 0xFF) << 8) | (payload[1] & 0xFF);
                        if (payload.length > 2) {
                            closeReason = new String(payload, 2, payload.length - 2, StandardCharsets.UTF_8);
                        }
                    }
                    notifyCloseOnce(closeCode, closeReason);
                    return;
                default:
                    break;
            }
        }
    }

    public boolean sendText(String text) {
        if (!isOpen()) return false;
        return sendFrame(OP_TEXT, text.getBytes(StandardCharsets.UTF_8));
    }

    public void close(int code, String reason) {
        if (closedByClient) return;
        closedByClient = true;
        try {
            byte[] reasonBytes = reason != null ? reason.getBytes(StandardCharsets.UTF_8) : new byte[0];
            byte[] payload = new byte[2 + reasonBytes.length];
            payload[0] = (byte) ((code >> 8) & 0xFF);
            payload[1] = (byte) (code & 0xFF);
            System.arraycopy(reasonBytes, 0, payload, 2, reasonBytes.length);
            sendFrame(OP_CLOSE, payload);
        } catch (Throwable ignored) {
        }
        closeQuietly();
    }

    private boolean sendFrame(int opcode, byte[] payload) {
        OutputStream os = this.out;
        if (os == null) return false;
        synchronized (writeLock) {
            try {
                ByteArrayOutputStream frame = new ByteArrayOutputStream(payload.length + 14);
                frame.write(0x80 | (opcode & 0x0F));

                int len = payload.length;
                if (len <= 125) {
                    frame.write(0x80 | len);
                } else if (len <= 65535) {
                    frame.write(0x80 | 126);
                    frame.write((len >> 8) & 0xFF);
                    frame.write(len & 0xFF);
                } else {
                    frame.write(0x80 | 127);
                    for (int i = 7; i >= 0; i--) {
                        frame.write((int) (((long) len >> (i * 8)) & 0xFF));
                    }
                }

                byte[] mask = new byte[4];
                random.nextBytes(mask);
                frame.write(mask);

                byte[] masked = new byte[len];
                for (int i = 0; i < len; i++) {
                    masked[i] = (byte) (payload[i] ^ mask[i % 4]);
                }
                frame.write(masked);

                os.write(frame.toByteArray());
                os.flush();
                return true;
            } catch (IOException ex) {
                Logger.printDebug(() -> "DiscordWebSocket sendFrame failed: " + ex.getMessage());
                return false;
            }
        }
    }

    private void notifyCloseOnce(int code, String reason) {
        if (open) {
            open = false;
            listener.onClose(code, reason != null ? reason : "");
        }
    }

    private void closeQuietly() {
        open = false;
        Socket s = this.socket;
        this.socket = null;
        this.out = null;
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static String readHttpLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r') buf.write(b);
        }
        if (b == -1 && buf.size() == 0) return null;
        return buf.toString(StandardCharsets.US_ASCII.name());
    }

    private static byte[] readExact(InputStream in, int length) throws IOException {
        byte[] data = new byte[length];
        int offset = 0;
        while (offset < length) {
            int read = in.read(data, offset, length - offset);
            if (read < 0) throw new EOFException("Unexpected EOF reading WebSocket frame");
            offset += read;
        }
        return data;
    }

    private static String computeAccept(String key) throws Exception {
        MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
        byte[] digest = sha1.digest((key + WS_GUID).getBytes(StandardCharsets.US_ASCII));
        return Base64.encodeToString(digest, Base64.NO_WRAP);
    }
}
