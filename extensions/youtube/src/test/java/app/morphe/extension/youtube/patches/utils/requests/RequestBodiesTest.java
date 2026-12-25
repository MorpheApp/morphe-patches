/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils.requests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

public class RequestBodiesTest {

    private Locale defaultLocale;

    @Before
    public void setUp() {
        defaultLocale = Locale.getDefault();
        Locale.setDefault(Locale.CANADA_FRENCH);
    }

    @After
    public void tearDown() {
        Locale.setDefault(defaultLocale);
    }

    /**
     * @return The value with sorted keys, as the order of the keys of a JSON object is not defined.
     */
    private static Object sorted(Object value) throws JSONException {
        if (value instanceof JSONObject object) {
            Map<String, Object> result = new TreeMap<>();
            for (Iterator<String> keys = object.keys(); keys.hasNext(); ) {
                String key = keys.next();
                result.put(key, sorted(object.get(key)));
            }
            return result;
        }
        if (value instanceof JSONArray array) {
            List<Object> result = new ArrayList<>();
            for (int i = 0, length = array.length(); i < length; i++) {
                result.add(sorted(array.get(i)));
            }
            return result;
        }
        return value;
    }

    /**
     * Checks everything of the body but the context.
     */
    private static JSONObject assertBody(String expected, byte[] actual) throws JSONException {
        JSONObject body = new JSONObject(new String(actual, StandardCharsets.UTF_8));
        JSONObject client = body.getJSONObject("context").getJSONObject("client");
        body.remove("context");
        assertEquals(sorted(new JSONObject(expected)), sorted(body));
        return client;
    }

    private static void assertAndroidClient(JSONObject client) throws JSONException {
        assertEquals("ANDROID", client.getString("clientName"));
        assertEquals("20.26.46", client.getString("clientVersion"));
        assertEquals("Android", client.getString("osName"));
        assertEquals("fr", client.getString("hl"));
        assertEquals("CA", client.getString("gl"));
        assertTrue(client.has("androidSdkVersion"));
    }

    private static void assertWebClient(String name, String language, String country, JSONObject client) throws JSONException {
        assertEquals(sorted(new JSONObject()
                .put("clientName", name)
                .put("clientVersion", "2.20250101.00.00")
                .put("hl", language)
                .put("gl", country)), sorted(client));
    }

    @Test
    public void browsePlaylistHasNoContentChecks() throws JSONException {
        assertAndroidClient(assertBody("{\"browseId\":\"VLlist\"}", PlaylistRoutes.browsePlaylistBody("list")));
        assertAndroidClient(assertBody("{\"continuation\":\"token\"}", PlaylistRoutes.browseContinuationBody("token")));
    }

    @Test
    public void emptyLocaleUsesTheDefaults() throws JSONException {
        assertWebClient("MWEB", "en", "US", assertBody("{\"browseId\":\"UCid\"}",
                ChannelSearchRoutes.createChannelBody("UCid", Locale.ROOT)));
    }

    /**
     * The country is part of the language, and the country of the request is always the default.
     */
    @Test
    public void videoBodiesUseTheRegionalLanguage() throws JSONException {
        assertWebClient("MWEB", "fr-CA", "US", assertBody("{\"videoId\":\"video\"}",
                ChannelSearchRoutes.createVideoBody("video", Locale.CANADA_FRENCH)));
        assertWebClient("MWEB", "de", "US", assertBody("{\"query\":\"words\"}",
                ChannelSearchRoutes.createVideoSearchBody("words", Locale.GERMAN)));
        assertFalse(new String(ChannelSearchRoutes.createVideoBody("video", Locale.GERMAN),
                StandardCharsets.UTF_8).contains("contentCheckOk"));
    }
}
