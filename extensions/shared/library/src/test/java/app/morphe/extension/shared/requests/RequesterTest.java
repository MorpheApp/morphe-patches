/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.requests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.BeforeClass;
import org.junit.Test;

import java.net.URL;

import app.morphe.extension.shared.TestEnvironment;

public class RequesterTest {

    @BeforeClass
    public static void setUpContext() {
        TestEnvironment.bootstrap();
    }

    @After
    public void resetConnectionProvider() {
        Requester.setConnectionProvider(null);
    }

    private static FakeHttpConnection connection(int code, String response) throws Exception {
        return new FakeHttpConnection(new URL("https://test.invalid"), code, response);
    }

    @Test
    public void parseStringKeepsLineBreaksAndCharactersSplitByReadBuffer() throws Exception {
        // Longer than any read buffer, with characters of 3 bytes that do not align with it.
        String response = "a\n" + "漢字\r\n".repeat(20_000);
        FakeHttpConnection connection = connection(200, response);

        assertEquals(response, Requester.parseString(connection));
        assertFalse(connection.isDisconnected());
    }

    @Test
    public void parseAndDisconnectClosesConnection() throws Exception {
        FakeHttpConnection text = connection(200, "text");
        assertEquals("text", Requester.parseStringAndDisconnect(text));
        assertTrue(text.isDisconnected());

        FakeHttpConnection object = connection(200, "{\"a\":1}");
        assertEquals(1, Requester.parseJSONObjectAndDisconnect(object).getInt("a"));
        assertTrue(object.isDisconnected());
    }

    @Test
    public void parseErrorStringIsEmptyWithoutErrorStream() throws Exception {
        assertEquals("", Requester.parseErrorString(connection(200, "a response")));
    }
}
