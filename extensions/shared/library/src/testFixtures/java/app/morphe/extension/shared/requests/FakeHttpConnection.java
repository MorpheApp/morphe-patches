/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.requests;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * A connection that never opens a socket. It answers with a fixed response, and keeps the body
 * that was sent.
 */
public class FakeHttpConnection extends HttpURLConnection {

    private final byte[] response;
    private final ByteArrayOutputStream sentBody = new ByteArrayOutputStream();
    private boolean disconnected;

    public FakeHttpConnection(URL url, int responseCode, String response) {
        this(url, responseCode, response.getBytes(StandardCharsets.UTF_8));
    }

    public FakeHttpConnection(URL url, int responseCode, byte[] response) {
        super(url);
        this.responseCode = responseCode;
        this.response = response;
    }

    public String getSentBody() {
        return new String(sentBody.toByteArray(), StandardCharsets.UTF_8);
    }

    public boolean isDisconnected() {
        return disconnected;
    }

    @Override
    public void connect() {
    }

    @Override
    public void disconnect() {
        disconnected = true;
    }

    @Override
    public boolean usingProxy() {
        return false;
    }

    @Override
    public int getResponseCode() {
        return responseCode;
    }

    @Override
    public InputStream getInputStream() {
        return new ByteArrayInputStream(response);
    }

    /**
     * @return The response of an error, or null if the response is not an error.
     */
    @Override
    public InputStream getErrorStream() {
        return responseCode >= HTTP_BAD_REQUEST ? getInputStream() : null;
    }

    @Override
    public OutputStream getOutputStream() {
        return sentBody;
    }
}
