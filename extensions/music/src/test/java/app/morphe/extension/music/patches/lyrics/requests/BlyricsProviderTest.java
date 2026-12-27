/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7173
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
import java.net.URL;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.shared.requests.FakeHttpConnection;
import app.morphe.extension.shared.requests.Requester;

public class BlyricsProviderTest {

    private static final TrackInfo TRACK = new TrackInfo("Blue Sky", "Some Artist", "Some Album", 200);
    private static final String TTML = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
            + "<tt xmlns=\"http://www.w3.org/ns/ttml\">"
            + "<head></head><body><div><p begin=\"00:01.000\" end=\"00:03.000\">"
            + "<span begin=\"00:01.000\" end=\"00:02.000\">Look</span> "
            + "<span begin=\"00:02.000\" end=\"00:03.000\">up</span>"
            + "</p></div></body></tt>";

    private int answerCode = Requester.HTTP_STATUS_CODE_SUCCESS;
    private String answerBody = "";

    @Before
    public void setUp() throws Exception {
        LyricsTestEnv.bootstrap();
        Requester.setConnectionProvider(this::openConnection);
    }

    @After
    public void tearDown() {
        Requester.setConnectionProvider(null);
    }

    @Test
    public void successParsesTtml() throws Exception {
        answerBody = new JSONObject().put("ttml", TTML).toString();
        LyricsProvider.FetchResult result = new BlyricsProvider().fetch(TRACK);
        assertNotNull(result);
        assertNotNull(result.lyrics());
        assertEquals(1, result.lyrics().lines().size());
        assertEquals("Look up", result.lyrics().lines().get(0).text());
    }

    /** 404 is the only definitive miss (cacheable as NOT_FOUND). */
    @Test
    public void notFoundReturnsNull() throws Exception {
        answerCode = Requester.HTTP_STATUS_CODE_NOT_FOUND;
        answerBody = "{}";
        assertNull(new BlyricsProvider().fetch(TRACK));
    }

    /** 401/429/503 are transient: failing (not null) keeps NOT_FOUND from being cached. */
    @Test
    public void transientErrorsFailTheLookup() {
        answerBody = "{}";
        for (int code : new int[]{401, 429, 503}) {
            answerCode = code;
            assertThrows("HTTP " + code, IOException.class,
                    () -> new BlyricsProvider().fetch(TRACK));
        }
    }

    @Test
    public void recoversAfterUnauthorized() throws Exception {
        answerCode = 401;
        answerBody = "{}";
        assertThrows(IOException.class, () -> new BlyricsProvider().fetch(TRACK));

        answerCode = Requester.HTTP_STATUS_CODE_SUCCESS;
        answerBody = new JSONObject().put("ttml", TTML).toString();
        LyricsProvider.FetchResult result = new BlyricsProvider().fetch(TRACK);
        assertNotNull(result);
        assertEquals("Look up", result.lyrics().lines().get(0).text());
    }

    private HttpURLConnection openConnection(URL url) throws IOException {
        return new FakeHttpConnection(url, answerCode, answerBody);
    }
}
