/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.requests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.shared.requests.FakeHttpConnection;
import app.morphe.extension.shared.requests.Requester;

public class LRCLIBProviderTest {

    private static final TrackInfo TRACK = new TrackInfo("Blue Sky", "Some Artist", "", 200);
    private static final String EXACT = "/api/get";
    private static final String SEARCH = "/api/search";
    private static final String ENTRY = "{\"trackName\":\"Blue Sky\",\"artistName\":\"Some Artist\","
            + "\"duration\":200,\"%s\":\"%s\"}";
    private static final String PLAIN = String.format(ENTRY, "plainLyrics", "Look up");
    private static final String SYNCED = "[" + String.format(ENTRY, "syncedLyrics", "[00:01.00]Look up") + "]";

    private record Answer(int code, String body) {
    }

    private static final Answer NOT_FOUND = new Answer(404, "{}");
    private static final Answer RATE_LIMITED = new Answer(429, "");

    private final Map<String, Answer> answers = new HashMap<>();
    private final List<String> requests = new ArrayList<>();

    @Before
    public void setUp() throws Exception {
        LyricsTestEnv.bootstrap();
        endRateLimit();
        Requester.setConnectionProvider(this::openConnection);
    }

    @After
    public void tearDown() throws Exception {
        Requester.setConnectionProvider(null);
        endRateLimit();
    }

    @Test
    public void rateLimitIsNotAMissAndStopsRequests() throws Exception {
        answers.put(EXACT, RATE_LIMITED);
        answers.put(SEARCH, new Answer(200, SYNCED));

        assertThrows(IOException.class, () -> new LRCLIBProvider().fetch(TRACK));
        assertThrows(IOException.class, () -> new LRCLIBProvider().fetch(TRACK));
        assertThrows(IOException.class, () -> new LRCLIBProvider().fetchCandidates(TRACK));
        assertEquals(List.of(EXACT), requests);
    }

    @Test
    public void requestsAreSentAgainAfterTheRateLimit() throws Exception {
        answers.put(EXACT, RATE_LIMITED);
        assertThrows(IOException.class, () -> new LRCLIBProvider().fetch(TRACK));

        endRateLimit();
        answers.put(EXACT, NOT_FOUND);
        answers.put(SEARCH, new Answer(200, SYNCED));
        assertEquals("Look up", fetchFirstLine());
        assertEquals(List.of(EXACT, EXACT, SEARCH), requests);
    }

    @Test
    public void exactLyricsAreKeptIfTheSearchIsRateLimited() throws Exception {
        answers.put(EXACT, new Answer(200, PLAIN));
        answers.put(SEARCH, RATE_LIMITED);
        assertEquals("Look up", fetchFirstLine());

        endRateLimit();
        assertEquals(1, new LRCLIBProvider().fetchCandidates(TRACK).size());
    }

    @Test
    public void rateLimitedSearchIsNotAMiss() {
        answers.put(EXACT, NOT_FOUND);
        answers.put(SEARCH, RATE_LIMITED);
        assertThrows(IOException.class, () -> new LRCLIBProvider().fetch(TRACK));
    }

    @Test
    public void trackThatIsNotFoundIsAMiss() throws Exception {
        answers.put(EXACT, NOT_FOUND);
        answers.put(SEARCH, new Answer(200, "[]"));
        assertNull(new LRCLIBProvider().fetch(TRACK));
        assertEquals(List.of(EXACT, SEARCH), requests);
    }

    @Test
    public void retryDelay() {
        assertEquals(5_000, LRCLIBProvider.retryDelay(" 5 "));
        assertEquals(600_000, LRCLIBProvider.retryDelay("9223372036854775807"));
        for (String unusable : new String[]{null, "", "0", "-5", "Wed, 23 Dec 2026 12:00:00 GMT"}) {
            assertEquals(60_000, LRCLIBProvider.retryDelay(unusable));
        }
    }

    private static String fetchFirstLine() throws Exception {
        return new LRCLIBProvider().fetch(TRACK).lyrics().lines().get(0).text();
    }

    /** The rate limit is shared by all lookups. */
    private static void endRateLimit() throws Exception {
        Field field = LRCLIBProvider.class.getDeclaredField("nextRequestTime");
        field.setAccessible(true);
        field.set(null, 0L);
    }

    private HttpURLConnection openConnection(URL url) {
        requests.add(url.getPath());
        Answer answer = answers.get(url.getPath());
        return new FakeHttpConnection(url, answer.code(), answer.body());
    }
}
