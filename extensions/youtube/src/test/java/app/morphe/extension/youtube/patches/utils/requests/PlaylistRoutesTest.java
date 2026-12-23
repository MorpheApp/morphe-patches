/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils.requests;

import static org.junit.Assert.assertThrows;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.After;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import app.morphe.extension.shared.TestEnvironment;
import app.morphe.extension.shared.requests.FakeHttpConnection;
import app.morphe.extension.shared.requests.Requester;

public class PlaylistRoutesTest {

    private static final byte[] BODY = "{\"a\":1}".getBytes(StandardCharsets.UTF_8);

    private FakeHttpConnection connection;

    @BeforeClass
    public static void setUpContext() {
        TestEnvironment.bootstrap();
    }

    @After
    public void resetConnectionProvider() {
        Requester.setConnectionProvider(null);
    }

    private void respondWith(int code, String response) {
        Requester.setConnectionProvider(url -> connection = new FakeHttpConnection(url, code, response));
    }

    private static JSONObject send() throws IOException, JSONException {
        return PlaylistRoutes.sendOrThrow(PlaylistRoutes.EDIT_PLAYLIST, BODY, Map.of("Authorization", "token"), "Test");
    }

    @Test
    public void networkErrorIsThrown() {
        Requester.setConnectionProvider(url -> {
            throw new SocketTimeoutException("test");
        });

        assertThrows(SocketTimeoutException.class, PlaylistRoutesTest::send);
    }

    @Test
    public void invalidResponseIsThrown() {
        respondWith(200, "not json");

        assertThrows(JSONException.class, PlaylistRoutesTest::send);
    }
}
