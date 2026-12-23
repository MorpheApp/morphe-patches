/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6159
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.cast;

import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;

import androidx.annotation.Nullable;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.utils.DaemonThreads;

/**
 * Minimal HTTP server on the phone that a device on the same network plays media from.
 * Each request gets its own thread, and every response closes the connection.
 */
public final class LocalHttpServer implements Closeable {

    /**
     * @param path  Path below the root of the server, without the query.
     * @param range Value of the Range header, or null if there is none.
     */
    public record Request(String method, String path, @Nullable String range) {
    }

    public interface Handler {
        /**
         * Writes the response. The socket is closed afterward.
         */
        void handle(Request request, Socket socket, OutputStream output) throws IOException;
    }

    public static final String STATUS_OK = "200 OK";
    public static final String STATUS_NOT_FOUND = "404 Not Found";

    private static final int BACKLOG = 50;
    private static final int MAX_CONNECTIONS = 16;
    private static final int CLIENT_TIMEOUT_MILLISECONDS = 60_000;
    private static final int MAX_HEADER_LINES = 100;
    private static final int MAX_LINE_LENGTH = 8192;

    /**
     * Random first path segment, so other devices on the network cannot guess the urls.
     */
    private final String root = "/" + UUID.randomUUID() + "/";
    private final ServerSocket serverSocket;
    private final InetAddress localAddress;
    @Nullable
    private final InetAddress allowedClient;
    private final Handler handler;
    private final ExecutorService requestPool;
    private final AtomicInteger connections = new AtomicInteger();

    /**
     * Serves on the network of the device.
     *
     * @param device        Address of the device that plays the media.
     * @param allowedClient The only address served, or null to serve every device on the network,
     *                      such as speaker apps that load the cover.
     */
    public LocalHttpServer(InetAddress device, @Nullable InetAddress allowedClient, String name, Handler handler)
            throws IOException {
        this.localAddress = getLocalAddress(device);
        this.allowedClient = allowedClient;
        this.handler = handler;
        serverSocket = new ServerSocket(0, BACKLOG, localAddress);
        requestPool = Executors.newCachedThreadPool(DaemonThreads.factory(name + " request"));
        Thread thread = new Thread(this::acceptConnections, name);
        thread.setDaemon(true);
        thread.start();
        Logger.printInfo(() -> name + " started on " + getUrl(""));
    }

    /**
     * @return Address of this phone on the subnet of the device, or on the local network
     *         if a router connects it to the subnet of the device, such as another VLAN.
     */
    private static InetAddress getLocalAddress(InetAddress device) throws IOException {
        // Reads the interfaces only, so it can run on the main thread.
        @Nullable Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
        if (interfaces != null) {
            for (NetworkInterface networkInterface : Collections.list(interfaces)) {
                if (!networkInterface.isUp() || networkInterface.isLoopback()) {
                    continue;
                }
                for (InterfaceAddress interfaceAddress : networkInterface.getInterfaceAddresses()) {
                    InetAddress address = interfaceAddress.getAddress();
                    if (isSameSubnet(address, device, interfaceAddress.getNetworkPrefixLength())) {
                        return address;
                    }
                }
            }
        }
        @Nullable InetAddress address = selectRoutedAddress(device, getLocalNetworkAddresses());
        if (address != null) {
            return address;
        }
        throw new IOException("Not on the network of " + device);
    }

    /**
     * @return Addresses of the network this app uses, or empty if that is not Wi-Fi or Ethernet.
     *         The device cannot be expected to reach the address of a VPN or of mobile data.
     */
    private static List<InetAddress> getLocalNetworkAddresses() {
        List<InetAddress> addresses = new ArrayList<>();
        ConnectivityManager manager = Utils.getContext().getSystemService(ConnectivityManager.class);
        @Nullable Network network = manager.getActiveNetwork();
        @Nullable NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
        @Nullable LinkProperties properties = manager.getLinkProperties(network);
        if (capabilities == null || properties == null
                // A VPN also has the transports of the network below it.
                || capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                || !(capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                || capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) {
            return addresses;
        }
        for (LinkAddress linkAddress : properties.getLinkAddresses()) {
            addresses.add(linkAddress.getAddress());
        }
        return addresses;
    }

    /**
     * @param addresses Addresses of this phone on the local network.
     * @return The private IPv4 address to serve a device of another subnet on, or null if there is none.
     */
    @Nullable
    static InetAddress selectRoutedAddress(InetAddress device, List<InetAddress> addresses) {
        if (isPrivateIPv4(device)) {
            for (InetAddress address : addresses) {
                if (isPrivateIPv4(address)) {
                    return address;
                }
            }
        }
        return null;
    }

    private static boolean isPrivateIPv4(InetAddress address) {
        return address instanceof Inet4Address && address.isSiteLocalAddress();
    }

    private static boolean isSameSubnet(InetAddress address, InetAddress device, int prefixLength) {
        byte[] a = address.getAddress();
        byte[] b = device.getAddress();
        if (a.length != b.length || prefixLength <= 0) {
            return false;
        }
        for (int bit = 0; bit < prefixLength; bit++) {
            final int mask = 0x80 >> (bit % Byte.SIZE);
            if ((a[bit / Byte.SIZE] & mask) != (b[bit / Byte.SIZE] & mask)) {
                return false;
            }
        }
        return true;
    }

    public String getUrl(String path) {
        String host = localAddress.getHostAddress();
        if (localAddress instanceof Inet6Address) {
            host = "[" + host + "]";
        }
        return "http://" + host + ":" + serverSocket.getLocalPort() + root + path;
    }

    private void acceptConnections() {
        while (!serverSocket.isClosed()) {
            Socket socket;
            try {
                socket = serverSocket.accept();
            } catch (IOException ex) {
                if (!serverSocket.isClosed()) {
                    Logger.printException(() -> "Accept failure", ex);
                }
                return;
            }

            if (allowedClient != null && !allowedClient.equals(socket.getInetAddress())) {
                Logger.printDebug(() -> "Refusing request from " + socket.getInetAddress());
                closeQuietly(socket);
                continue;
            }
            if (connections.incrementAndGet() > MAX_CONNECTIONS) {
                connections.decrementAndGet();
                closeQuietly(socket);
                continue;
            }

            requestPool.execute(() -> {
                try {
                    // A device that stops sending its request does not keep the thread.
                    socket.setSoTimeout(CLIENT_TIMEOUT_MILLISECONDS);
                    serve(socket);
                } catch (IOException ex) {
                    Logger.printDebug(() -> "Request failed: " + ex.getMessage());
                } finally {
                    connections.decrementAndGet();
                    closeQuietly(socket);
                }
            });
        }
    }

    private void serve(Socket socket) {
        try {
            InputStream input = socket.getInputStream();
            OutputStream output = socket.getOutputStream();
            @Nullable String requestLine = readLine(input);
            if (requestLine == null) {
                return;
            }
            String range = null;
            for (int i = 0; i < MAX_HEADER_LINES; i++) {
                @Nullable String line = readLine(input);
                if (line == null || line.isEmpty()) {
                    break;
                }
                if (line.toLowerCase(Locale.US).startsWith("range:")) {
                    range = line.substring(line.indexOf(':') + 1).trim();
                }
            }

            String[] parts = requestLine.split(" ");
            if (parts.length < 2) {
                return;
            }
            final int queryStart = parts[1].indexOf('?');
            String target = queryStart < 0 ? parts[1] : parts[1].substring(0, queryStart);
            if (!target.startsWith(root)) {
                writeHead(output, STATUS_NOT_FOUND);
                output.flush();
                return;
            }
            handler.handle(new Request(parts[0], target.substring(root.length()), range), socket, output);
            output.flush();
        } catch (IOException ex) {
            // Devices close connections they no longer need, such as after seeking.
            Logger.printDebug(() -> "Request ended: " + ex.getMessage());
        }
    }

    /**
     * Writes the status line and the headers of a response that closes the connection.
     *
     * @param headers Header lines, such as "Content-Type: audio/wav".
     */
    public static void writeHead(OutputStream output, String status, String... headers) throws IOException {
        StringBuilder head = new StringBuilder("HTTP/1.1 ").append(status).append("\r\n");
        for (String header : headers) {
            head.append(header).append("\r\n");
        }
        head.append("Connection: close\r\n\r\n");
        output.write(head.toString().getBytes(StandardCharsets.US_ASCII));
    }

    @Nullable
    private static String readLine(InputStream input) throws IOException {
        StringBuilder line = new StringBuilder();
        while (line.length() < MAX_LINE_LENGTH) {
            final int b = input.read();
            if (b == -1) {
                return Utils.isEmpty(line) ? null : line.toString();
            }
            if (b == '\n') {
                final int end = line.length() - 1;
                return (end >= 0 && line.charAt(end) == '\r') ? line.substring(0, end) : line.toString();
            }
            line.append((char) b);
        }
        return line.toString();
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException ex) {
            Logger.printDebug(() -> "Could not close socket", ex);
        }
    }

    /**
     * Stops accepting requests. Requests that already started end normally.
     */
    @Override
    public void close() throws IOException {
        serverSocket.close();
        requestPool.shutdown();
    }
}
