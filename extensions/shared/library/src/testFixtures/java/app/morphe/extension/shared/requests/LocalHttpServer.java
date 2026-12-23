/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.requests;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;

/**
 * An HTTP server for code that opens its own connection to a URL that can be set.
 * It gives the added responses in order, and keeps the requests.
 */
public final class LocalHttpServer implements AutoCloseable {

    /**
     * @param headers Header names are lower case.
     */
    public record Request(String method, String path, Map<String, String> headers, String body) {
    }

    private record Response(int code, String body) {
    }

    private static final int SOCKET_TIMEOUT_MS = 5000;
    private static final Response NO_RESPONSE_ADDED = new Response(500, "No response was added");

    private final ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
    private final Queue<Response> responses = new ArrayDeque<>();
    private final List<Request> requests = new ArrayList<>();

    public LocalHttpServer() throws IOException {
        Thread thread = new Thread(this::run, "LocalHttpServer");
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * @return The address of the server, without a slash at the end.
     */
    public String getUrl() {
        return "http://127.0.0.1:" + server.getLocalPort();
    }

    public synchronized LocalHttpServer addResponse(int code, String body) {
        responses.add(new Response(code, body));
        return this;
    }

    public synchronized List<Request> getRequests() {
        return new ArrayList<>(requests);
    }

    @Override
    public void close() throws IOException {
        server.close();
    }

    private void run() {
        while (!server.isClosed()) {
            try (Socket socket = server.accept()) {
                socket.setSoTimeout(SOCKET_TIMEOUT_MS);
                Request request = readRequest(socket.getInputStream());
                Response response;
                synchronized (this) {
                    requests.add(request);
                    response = responses.isEmpty() ? NO_RESPONSE_ADDED : responses.remove();
                }
                writeResponse(socket.getOutputStream(), response);
            } catch (IOException ex) {
                // Closing the server ends the wait for the next request.
                if (!server.isClosed()) {
                    ex.printStackTrace();
                }
            }
        }
    }

    private static Request readRequest(InputStream in) throws IOException {
        String[] requestLine = readLine(in).split(" ");
        Map<String, String> headers = new HashMap<>();
        String line;
        while (!(line = readLine(in)).isEmpty()) {
            final int colon = line.indexOf(':');
            headers.put(line.substring(0, colon).toLowerCase(Locale.ROOT), line.substring(colon + 1).trim());
        }

        byte[] body = new byte[Integer.parseInt(headers.getOrDefault("content-length", "0"))];
        int length = 0;
        while (length < body.length) {
            final int read = in.read(body, length, body.length - length);
            if (read < 0) throw new IOException("Request ended before its body");
            length += read;
        }
        return new Request(requestLine[0], requestLine[1], headers, new String(body, StandardCharsets.UTF_8));
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        int next;
        while ((next = in.read()) != '\n') {
            if (next < 0) throw new IOException("Request ended before its headers");
            if (next != '\r') line.write(next);
        }
        return new String(line.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void writeResponse(OutputStream out, Response response) throws IOException {
        byte[] body = response.body.getBytes(StandardCharsets.UTF_8);
        String head = "HTTP/1.1 " + response.code + " Response\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.UTF_8));
        out.write(body);
        out.flush();
    }
}
