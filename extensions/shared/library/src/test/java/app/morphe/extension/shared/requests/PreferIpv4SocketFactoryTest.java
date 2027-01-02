/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7438
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.requests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.URI;
import java.net.URL;
import java.util.List;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocketFactory;

import app.morphe.extension.shared.TestEnvironment;

public class PreferIpv4SocketFactoryTest {

    private static final String HOST = "host.invalid";

    private static InetAddress ipv4;
    private static InetAddress ipv6;

    @BeforeClass
    public static void setUp() throws Exception {
        TestEnvironment.bootstrap();
        ipv4 = InetAddress.getByName("127.0.0.1");
        ipv6 = InetAddress.getByName("::1");
    }

    private static PreferIpv4SocketFactory factory(InetAddress... addresses) {
        return new PreferIpv4SocketFactory((SSLSocketFactory) SSLSocketFactory.getDefault()) {
            @Override
            InetAddress[] resolve(String host) {
                assertEquals(HOST, host);
                return addresses;
            }
        };
    }

    /**
     * A connected socket that claims to use IPv6, since the computer that runs the tests may not have it.
     */
    private static Socket ipv6Socket(ServerSocket server) throws IOException {
        return new Socket(ipv4, server.getLocalPort()) {
            @Override
            public InetAddress getInetAddress() {
                return ipv6;
            }
        };
    }

    @Test
    public void ipv6ConnectionIsReplacedWithIpv4() throws Exception {
        try (ServerSocket ipv6Server = new ServerSocket(0, 1, ipv4);
             ServerSocket ipv4Server = new ServerSocket(0, 1, ipv4);
             Socket original = ipv6Socket(ipv6Server)) {
            original.setSoTimeout(3_456);
            try (Socket tls = factory(ipv6, ipv4).createSocket(original, HOST, ipv4Server.getLocalPort(), true)) {
                assertTrue(original.isClosed());
                assertEquals(ipv4Server.getLocalPort(), tls.getPort());
                assertEquals(3_456, tls.getSoTimeout());
            }
        }
    }

    @Test
    public void originalConnectionIsKeptIfIpv4DoesNotWork() throws Exception {
        final int closedPort;
        try (ServerSocket closed = new ServerSocket(0, 1, ipv4)) {
            closedPort = closed.getLocalPort();
        }
        for (InetAddress[] addresses : new InetAddress[][]{{ipv6}, {ipv6, ipv4}}) {
            try (ServerSocket ipv6Server = new ServerSocket(0, 1, ipv4);
                 Socket original = ipv6Socket(ipv6Server);
                 Socket tls = factory(addresses).createSocket(original, HOST, closedPort, true)) {
                assertFalse(original.isClosed());
                assertEquals(original.getLocalPort(), tls.getLocalPort());
            }
        }
    }

    @Test
    public void onlyDirectConnectionsAreChanged() throws Exception {
        ProxySelector previous = ProxySelector.getDefault();
        try {
            Proxy proxy = new Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("proxy.invalid", 8080));
            setProxies(proxy, Proxy.NO_PROXY);
            HttpsURLConnection proxied = connection();
            SSLSocketFactory original = proxied.getSSLSocketFactory();
            PreferIpv4SocketFactory.apply(proxied);
            assertSame(original, proxied.getSSLSocketFactory());

            setProxies(Proxy.NO_PROXY);
            HttpsURLConnection first = connection();
            HttpsURLConnection second = connection();
            PreferIpv4SocketFactory.apply(first);
            PreferIpv4SocketFactory.apply(second);
            // Open connections are shared between these requests, but not with other requests.
            assertEquals(first.getSSLSocketFactory(), second.getSSLSocketFactory());
            assertNotEquals(original, first.getSSLSocketFactory());
        } finally {
            ProxySelector.setDefault(previous);
        }
    }

    private static HttpsURLConnection connection() throws IOException {
        return (HttpsURLConnection) new URL("https://" + HOST).openConnection();
    }

    private static void setProxies(Proxy... proxies) {
        ProxySelector.setDefault(new ProxySelector() {
            @Override
            public List<Proxy> select(URI uri) {
                return List.of(proxies);
            }

            @Override
            public void connectFailed(URI uri, SocketAddress address, IOException ex) {
                throw new AssertionError(ex);
            }
        });
    }
}
