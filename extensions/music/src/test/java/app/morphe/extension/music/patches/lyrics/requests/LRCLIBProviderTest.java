/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.requests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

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
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.shared.requests.FakeHttpConnection;
import app.morphe.extension.shared.requests.Requester;

public class LRCLIBProviderTest {

    private record Answer(int code, String body) {
    }

    private static final TrackInfo TRACK = new TrackInfo("Blue Sky", "Some Artist", "", 200);
    private static final String EXACT = "/api/get";
    private static final String SEARCH = "/api/search";
    private static final Answer RATE_LIMITED =
            new Answer(Requester.HTTP_STATUS_CODE_TOO_MANY_REQUESTS, "{\"statusCode\":429}");
    private static final Answer NOT_FOUND =
            new Answer(Requester.HTTP_STATUS_CODE_NOT_FOUND, "{\"statusCode\":404}");
    private static final Answer SERVER_ERROR = new Answer(500, "");
    private static final Answer NO_RESULTS = new Answer(Requester.HTTP_STATUS_CODE_SUCCESS, "[]");
    private static final String ENTRY = "{\"id\":1,\"trackName\":\"Blue Sky\","
            + "\"artistName\":\"Some Artist\",\"duration\":200,";
    private static final Answer PLAIN_ENTRY =
            new Answer(Requester.HTTP_STATUS_CODE_SUCCESS, ENTRY + "\"plainLyrics\":\"Look up\"}");
    private static final Answer SYNCED_RESULTS = new Answer(Requester.HTTP_STATUS_CODE_SUCCESS,
            "[" + ENTRY + "\"syncedLyrics\":\"[00:01.00]Look up\"}]");

    /** What the server answers each path with. */
    private final Map<String, Answer> answers = new HashMap<>();
    private final List<String> requests = new ArrayList<>();
    private String retryAfter;

    @Before
    public void setUp() throws Exception {
        LyricsTestEnv.bootstrap();
        nextRequestTime().set(null, 0L);
        Requester.setConnectionProvider(this::openConnection);
    }

    @After
    public void tearDown() throws Exception {
        Requester.setConnectionProvider(null);
        nextRequestTime().set(null, 0L);
    }

    @Test
    public void missingExactMatchIsSearched() throws Exception {
        answers.put(EXACT, NOT_FOUND);
        answers.put(SEARCH, SYNCED_RESULTS);
        assertLookUp(new LRCLIBProvider().fetch(TRACK));
        assertEquals(List.of(EXACT, SEARCH), requests);
    }

    /** No result would be saved as a track without lyrics, so the lookup has to fail. */
    @Test
    public void rateLimitedLookupFailsWithoutASearch() {
        answers.put(EXACT, RATE_LIMITED);
        answers.put(SEARCH, SYNCED_RESULTS);
        assertThrows(IOException.class, () -> new LRCLIBProvider().fetch(TRACK));
        assertEquals(List.of(EXACT), requests);
    }

    @Test
    public void rateLimitedSearchFailsTheLookup() {
        answers.put(EXACT, NOT_FOUND);
        answers.put(SEARCH, RATE_LIMITED);
        assertThrows(IOException.class, () -> new LRCLIBProvider().fetch(TRACK));
    }

    @Test
    public void plainExactMatchIsKeptIfTheSearchIsRateLimited() throws Exception {
        answers.put(EXACT, PLAIN_ENTRY);
        answers.put(SEARCH, RATE_LIMITED);
        assertLookUp(new LRCLIBProvider().fetch(TRACK));
    }

    @Test
    public void exactCandidateIsKeptIfTheSearchIsRateLimited() throws Exception {
        answers.put(EXACT, PLAIN_ENTRY);
        answers.put(SEARCH, RATE_LIMITED);
        List<Lyrics.ScoredLyrics> candidates = new LRCLIBProvider().fetchCandidates(TRACK);
        assertEquals(1, candidates.size());
    }

    @Test
    public void failedExactLookupIsSearched() throws Exception {
        answers.put(EXACT, SERVER_ERROR);
        answers.put(SEARCH, SYNCED_RESULTS);
        assertLookUp(new LRCLIBProvider().fetch(TRACK));

        answers.put(SEARCH, NO_RESULTS);
        assertThrows(IOException.class, () -> new LRCLIBProvider().fetch(TRACK));
    }

    @Test
    public void plainExactMatchIsKeptIfTheSearchFails() throws Exception {
        answers.put(EXACT, PLAIN_ENTRY);
        answers.put(SEARCH, SERVER_ERROR);
        assertLookUp(new LRCLIBProvider().fetch(TRACK));
        assertEquals(1, new LRCLIBProvider().fetchCandidates(TRACK).size());
    }

    @Test
    public void nothingIsRequestedWhileRateLimited() {
        answers.put(EXACT, RATE_LIMITED);
        assertThrows(IOException.class, () -> new LRCLIBProvider().fetch(TRACK));
        requests.clear();

        // The lookup, the prefetch and the candidates each use their own provider.
        assertThrows(IOException.class, () -> new LRCLIBProvider().fetch(TRACK));
        assertThrows(IOException.class, () -> new LRCLIBProvider().fetchBySearch(TRACK));
        assertThrows(IOException.class, () -> new LRCLIBProvider().fetchCandidates(TRACK));
        assertEquals(List.of(), requests);
    }

    @Test
    public void requestsResumeAfterTheWait() throws Exception {
        answers.put(EXACT, RATE_LIMITED);
        assertThrows(IOException.class, () -> new LRCLIBProvider().fetch(TRACK));

        // The clock of unit tests is always 0.
        nextRequestTime().set(null, 0L);
        answers.put(EXACT, NOT_FOUND);
        answers.put(SEARCH, SYNCED_RESULTS);
        assertLookUp(new LRCLIBProvider().fetch(TRACK));
    }

    @Test
    public void waitIsNeverShorterThanTheServerAsksFor() throws Exception {
        assertWaitIsAtLeast("5", 5_000);
        assertWaitIsAtLeast(" 7200 ", 7_200_000);
        assertWaitIsAtLeast(String.valueOf(Integer.MAX_VALUE), Integer.MAX_VALUE * 1000L);
    }

    @Test
    public void unusableRetryAfterUsesTheDefaultWait() throws Exception {
        assertWaitIsAtLeast(null, 60_000);
        assertWaitIsAtLeast("Wed, 23 Dec 2026 12:00:00 GMT", 60_000);
        assertWaitIsAtLeast("0", 60_000);
        assertWaitIsAtLeast("-1", 60_000);
    }

    /** Up to 30% is added to the wait. */
    private void assertWaitIsAtLeast(String retryAfter, long expectedMs) throws Exception {
        this.retryAfter = retryAfter;
        answers.put(EXACT, RATE_LIMITED);
        nextRequestTime().set(null, 0L);
        assertThrows(IOException.class, () -> new LRCLIBProvider().fetch(TRACK));

        final long waitMs = nextRequestTime().getLong(null);
        assertTrue(retryAfter + " waits " + waitMs,
                waitMs >= expectedMs && waitMs <= expectedMs + expectedMs * 3 / 10);
    }

    /** The wait is shared by all lookups. */
    private static Field nextRequestTime() throws Exception {
        Field field = LRCLIBProvider.class.getDeclaredField("nextRequestTime");
        field.setAccessible(true);
        return field;
    }

    private static void assertLookUp(LyricsProvider.FetchResult result) {
        assertNotNull(result);
        assertEquals("Look up", result.lyrics().lines().get(0).text());
    }

    private HttpURLConnection openConnection(URL url) throws IOException {
        requests.add(url.getPath());
        Answer answer = answers.get(url.getPath());
        if (answer == null) {
            throw new IOException("offline");
        }
        return new FakeHttpConnection(url, answer.code, answer.body) {
            @Override
            public String getHeaderField(String name) {
                return "Retry-After".equals(name) ? retryAfter : null;
            }
        };
    }
}
