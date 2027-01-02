/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7438
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.requests;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.Socket;
import java.net.URI;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocketFactory;

/**
 * Moves an HTTPS connection from IPv6 to IPv4, for servers that answer differently over IPv6.
 * If IPv4 does not work then the IPv6 connection is used.
 * <p>
 * {@link HttpsURLConnection} cannot choose the kind of address. It first connects a socket and then
 * gives it to this factory to add TLS, which is the only place where the socket can be replaced.
 * TLS itself, with the server name and the check of it, is still done by the original factory
 * and the connection.
 */
public class PreferIpv4SocketFactory extends SSLSocketFactory {

    private static final int IPV4_CONNECT_TIMEOUT_MS = 1_500;

    private final SSLSocketFactory original;

    PreferIpv4SocketFactory(SSLSocketFactory original) {
        this.original = original;
    }

    /**
     * Must be called before the connection is connected. Does nothing if a proxy is used.
     */
    public static void apply(HttpURLConnection connection) {
        if (connection instanceof HttpsURLConnection https && isDirect(https)) {
            https.setSSLSocketFactory(new PreferIpv4SocketFactory(https.getSSLSocketFactory()));
        }
    }

    private static boolean isDirect(HttpsURLConnection connection) {
        ProxySelector selector = ProxySelector.getDefault();
        if (selector == null) {
            return true;
        }
        for (Proxy proxy : selector.select(URI.create(connection.getURL().toString()))) {
            if (proxy.type() != Proxy.Type.DIRECT) {
                return false;
            }
        }
        return true;
    }

    InetAddress[] resolve(String host) throws IOException {
        return InetAddress.getAllByName(host);
    }

    @Override
    public Socket createSocket(Socket socket, String host, int port, boolean autoClose) throws IOException {
        if (autoClose && socket.getInetAddress() instanceof Inet6Address) {
            Socket ipv4Socket = connectIpv4(host, port, socket.getSoTimeout());
            if (ipv4Socket != null) {
                socket.close();
                socket = ipv4Socket;
            }
        }
        return original.createSocket(socket, host, port, autoClose);
    }

    /**
     * @return The connected socket, or null if the host or the network has no working IPv4.
     */
    @Nullable
    private Socket connectIpv4(String host, int port, int readTimeoutMs) throws IOException {
        Socket socket = new Socket();
        try {
            for (InetAddress address : resolve(host)) {
                if (address instanceof Inet4Address) {
                    socket.connect(new InetSocketAddress(address, port), IPV4_CONNECT_TIMEOUT_MS);
                    socket.setSoTimeout(readTimeoutMs);
                    return socket;
                }
            }
        } catch (IOException ex) {
            RequestErrors.log("IPv4 connection to " + host, ex);
        }
        socket.close();
        return null;
    }

    /**
     * Connections are only reused for requests with an equal factory.
     */
    @Override
    public boolean equals(Object other) {
        return other instanceof PreferIpv4SocketFactory factory && original.equals(factory.original);
    }

    @Override
    public int hashCode() {
        return original.hashCode();
    }

    @Override
    public String[] getDefaultCipherSuites() {
        return original.getDefaultCipherSuites();
    }

    @Override
    public String[] getSupportedCipherSuites() {
        return original.getSupportedCipherSuites();
    }

    @Override
    public Socket createSocket() throws IOException {
        return original.createSocket();
    }

    @Override
    public Socket createSocket(String host, int port) throws IOException {
        return original.createSocket(host, port);
    }

    @Override
    public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException {
        return original.createSocket(host, port, localHost, localPort);
    }

    @Override
    public Socket createSocket(InetAddress host, int port) throws IOException {
        return original.createSocket(host, port);
    }

    @Override
    public Socket createSocket(InetAddress host, int port, InetAddress localHost, int localPort) throws IOException {
        return original.createSocket(host, port, localHost, localPort);
    }
}
