/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2510
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.requests.proxy;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Prevents a platform HTTP connection from following redirects into HTTPS.
 */
public final class PlaintextHttpURLConnection extends DelegatingHttpURLConnection {
    public PlaintextHttpURLConnection(HttpURLConnection delegate) {
        super(requireHttp(delegate));
        super.setInstanceFollowRedirects(false);
    }

    /**
     * @return A direct connection to a plaintext HTTP url, without a proxy.
     * @throws IOException If the url is not plaintext HTTP.
     */
    public static HttpURLConnection openDirect(URL url) throws IOException {
        if (!"http".equalsIgnoreCase(url.getProtocol())) {
            throw new IOException("Platform connection is restricted to plaintext HTTP");
        }

        return new PlaintextHttpURLConnection((HttpURLConnection) url.openConnection());
    }

    private static HttpURLConnection requireHttp(HttpURLConnection connection) {
        if (connection == null
                || !"http".equalsIgnoreCase(connection.getURL().getProtocol())) {
            throw new IllegalArgumentException(
                    "Platform connection is restricted to plaintext HTTP"
            );
        }
        return connection;
    }

    @Override
    public void setInstanceFollowRedirects(boolean followRedirects) {
        super.setInstanceFollowRedirects(false);
    }

    @Override
    public boolean getInstanceFollowRedirects() {
        return false;
    }
}