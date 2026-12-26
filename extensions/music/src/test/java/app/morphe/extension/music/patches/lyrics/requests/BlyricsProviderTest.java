/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.requests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.net.HttpURLConnection;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.shared.requests.FakeHttpConnection;
import app.morphe.extension.shared.requests.Requester;

public class BlyricsProviderTest {

    private static final TrackInfo TRACK = new TrackInfo("Blue Sky", "Some Artist", "Album", 200);
    private final BlyricsProvider provider = new BlyricsProvider();

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
    }

    @After
    public void tearDown() {
        Requester.setConnectionProvider(null);
    }

    @Test
    public void unauthorizedLookupFailsAndLaterLookupCanSucceed() throws Exception {
        respond(HttpURLConnection.HTTP_UNAUTHORIZED, "{}");
        assertThrows(IOException.class, () -> provider.fetch(TRACK));

        String ttml = "<tt xmlns=\"http://www.w3.org/ns/ttml\"><body><div>"
                + "<p begin=\"00:01.000\" end=\"00:02.000\">Hello</p></div></body></tt>";
        respond(Requester.HTTP_STATUS_CODE_SUCCESS, new JSONObject().put("ttml", ttml).toString());
        LyricsProvider.FetchResult result = provider.fetch(TRACK);
        assertNotNull(result);
        assertEquals("Hello", result.lyrics().lines().get(0).text());
    }

    @Test
    public void missingLyricsReturnNoResult() throws Exception {
        respond(Requester.HTTP_STATUS_CODE_NOT_FOUND, "{}");
        assertNull(provider.fetch(TRACK));
    }

    @Test
    public void temporaryFailuresAreNotMisses() {
        respond(Requester.HTTP_STATUS_CODE_TOO_MANY_REQUESTS, "{}");
        assertThrows(IOException.class, () -> provider.fetch(TRACK));
        respond(HttpURLConnection.HTTP_UNAVAILABLE, "{}");
        assertThrows(IOException.class, () -> provider.fetch(TRACK));
    }

    private static void respond(int code, String body) {
        Requester.setConnectionProvider(url -> new FakeHttpConnection(url, code, body));
    }
}
