/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */


package app.morphe.extension.music.patches.lyrics.requests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.net.HttpURLConnection;
import java.net.URL;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.shared.requests.FakeHttpConnection;
import app.morphe.extension.shared.requests.Requester;

public class ITunesSearchTest {
    private static final TrackInfo TRACK = new TrackInfo("Clair de Lune", "Debussy", "", 300);

    private static JSONObject song(long id, String title, String artist, int seconds) throws JSONException {
        return new JSONObject()
                .put("trackId", id)
                .put("trackName", title)
                .put("artistName", artist)
                .put("trackTimeMillis", seconds * 1000L);
    }

    private static List<Long> rankedIds(JSONObject... songs) {
        List<Long> ids = new ArrayList<>();
        for (JSONObject song : ITunesSearch.rank(new JSONArray(List.of(songs)), TRACK)) {
            ids.add(song.optLong("trackId"));
        }
        return ids;
    }

    @Test
    public void songsOfOtherArtistsAndSongsWithoutIdAreLeftOut() throws JSONException {
        assertEquals(List.of(2L), rankedIds(
                song(1, "Another Song", "Someone Else", 120),
                song(2, "Clair de Lune", "Debussy", 300),
                song(0, "Clair de Lune", "Debussy", 300)));
    }

    @Test
    public void theRecordingWithTheSameLengthComesFirst() throws JSONException {
        assertEquals(2L, (long) rankedIds(
                song(1, "Clair de Lune", "Debussy", 306),
                song(2, "Clair de Lune", "Debussy", 300)).get(0));
    }

    // -- Lyrically fallback (AppleMusicProvider.fetchViaLyrically, after the iTunes search) --

    private static final String ITUNES_BODY = "{\"results\":[{\"trackId\":1440829137,"
            + "\"trackName\":\"Clair de Lune\",\"artistName\":\"Debussy\","
            + "\"trackTimeMillis\":300000}]}";
    private static final String TTML = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
            + "<tt xmlns=\"http://www.w3.org/ns/ttml\">"
            + "<head></head><body><div><p begin=\"00:01.000\" end=\"00:03.000\">"
            + "<span begin=\"00:01.000\" end=\"00:02.000\">Look</span> "
            + "<span begin=\"00:02.000\" end=\"00:03.000\">up</span>"
            + "</p></div></body></tt>";
    private static final String ELRC = "[by:Generated using Lyrically API]\n"
            + "[00:01.000]<00:01.000>Look <00:02.000>up<00:03.000>\n"
            + "[00:04.000]Next line\n";
    private static final String BUSY = "{\"error\":true,\"message\":\"Lyrics service busy; retry later\"}";

    private record FakeResponse(int code, String body, String retryAfter) {
        FakeResponse(int code, String body) {
            this(code, body, null);
        }
    }

    private final Deque<FakeResponse> lyricallyQueue = new ArrayDeque<>();
    private final List<String> lyricallyUrls = new CopyOnWriteArrayList<>();
    private final List<HttpURLConnection> lyricallyConnections = new CopyOnWriteArrayList<>();

    @Before
    public void setUp() throws Exception {
        LyricsTestEnv.bootstrap();
        Requester.setConnectionProvider(this::openConnection);
        resetThrottle();
    }

    @After
    public void tearDown() {
        Requester.setConnectionProvider(null);
    }

    @Test
    public void lyricallyParsesTtmlWithoutCacheBusting() throws Exception {
        lyricallyQueue.add(new FakeResponse(200,
                new JSONObject().put("ttmlContent", TTML).toString()));

        LyricsProvider.FetchResult result = new AppleMusicProvider().fetch(TRACK);

        assertNotNull(result);
        assertNotNull(result.lyrics());
        assertEquals(1, result.lyrics().lines().size());
        assertEquals("Look up", result.lyrics().lines().get(0).text());
        assertEquals("Apple (via Lyrically)", result.lyrics().providerName());
        assertEquals(1, lyricallyUrls.size());
        assertTrue(lyricallyUrls.get(0).contains("id=1440829137"));
        assertFalse(lyricallyUrls.get(0).contains("skip_cache"));
        String userAgent = lyricallyConnections.get(0).getRequestProperty("User-Agent");
        assertNotNull(userAgent);
        assertTrue(userAgent, userAgent.startsWith("Morphe/"));
    }

    @Test
    public void lyricallyParsesElrcWhenTtmlMissing() throws Exception {
        lyricallyQueue.add(new FakeResponse(200, new JSONObject()
                .put("ttmlContent", "")
                .put("elrcMultiPerson", "")
                .put("elrc", ELRC)
                .toString()));

        LyricsProvider.FetchResult result = new AppleMusicProvider().fetch(TRACK);

        assertNotNull(result);
        assertNotNull(result.lyrics());
        assertTrue(result.lyrics().synced());
        assertEquals(2, result.lyrics().lines().size());
        assertEquals("Look up", result.lyrics().lines().get(0).text());
        assertTrue(result.lyrics().lines().get(0).hasWords());
        assertNotNull(result.lyrics().credits());
        assertTrue(result.lyrics().credits().contains("by:Generated using Lyrically API"));
    }

    @Test
    public void lyricallyNotFoundReturnsNullInOneAttempt() throws Exception {
        lyricallyQueue.add(new FakeResponse(404, "{\"error\":true,\"message\":\"Track not found\"}"));

        assertNull(new AppleMusicProvider().fetch(TRACK));
        assertEquals(1, lyricallyUrls.size());
    }

    @Test
    public void lyricallyRetriesBusyThenSucceedsWithoutCacheBusting() throws Exception {
        lyricallyQueue.add(new FakeResponse(503, BUSY, "0"));
        lyricallyQueue.add(new FakeResponse(200,
                new JSONObject().put("ttmlContent", TTML).toString()));

        LyricsProvider.FetchResult result = new AppleMusicProvider().fetch(TRACK);

        assertNotNull(result);
        assertNotNull(result.lyrics());
        assertEquals(2, lyricallyUrls.size());
        for (String url : lyricallyUrls) {
            assertFalse(url, url.contains("skip_cache"));
        }
    }

    @Test
    public void lyricallyPersistentBusyFailsAfterBoundedRetries() {
        for (int i = 0; i < 3; i++) {
            lyricallyQueue.add(new FakeResponse(503, BUSY, "0"));
        }

        assertThrows(IOException.class, () -> new AppleMusicProvider().fetch(TRACK));
        assertEquals(3, lyricallyUrls.size());
    }

    @Test
    public void lyricallyForbiddenDoesNotRetry() {
        lyricallyQueue.add(new FakeResponse(403,
                "{\"detail\":\"Administrator authorization required\"}"));

        assertThrows(IOException.class, () -> new AppleMusicProvider().fetch(TRACK));
        assertEquals(1, lyricallyUrls.size());
    }

    @Test
    public void lyricallyParseRetryAfterClampsAndDefaults() throws Exception {
        assertEquals(5_000, AppleMusicProvider.parseRetryAfterMs(
                connectionWithRetryAfter("5")));
        assertEquals(30_000, AppleMusicProvider.parseRetryAfterMs(
                connectionWithRetryAfter("3600")));
        assertEquals(3_000, AppleMusicProvider.parseRetryAfterMs(
                connectionWithRetryAfter("garbage")));
        assertEquals(3_000, AppleMusicProvider.parseRetryAfterMs(
                connectionWithRetryAfter(null)));

        String inTwoSeconds = DateTimeFormatter.RFC_1123_DATE_TIME.format(
                ZonedDateTime.now(ZoneOffset.UTC).plusSeconds(2));
        long fromDate = AppleMusicProvider.parseRetryAfterMs(
                connectionWithRetryAfter(inTwoSeconds));
        assertTrue(fromDate > 0 && fromDate <= 2_000);
    }

    private HttpURLConnection connectionWithRetryAfter(String retryAfter) throws Exception {
        return new FakeHttpConnection(new URL("https://example.com/"), 200, "") {
            @Override
            public String getHeaderField(String name) {
                return "Retry-After".equalsIgnoreCase(name)
                        ? retryAfter
                        : super.getHeaderField(name);
            }
        };
    }

    private HttpURLConnection openConnection(URL url) {
        String urlString = url.toString();
        if (urlString.contains("itunes.apple.com")) {
            return new FakeHttpConnection(url, 200, ITUNES_BODY);
        }
        if (urlString.contains("lyrics.paxsenix.org")) {
            lyricallyUrls.add(urlString);
            FakeResponse spec = lyricallyQueue.poll();
            if (spec == null) {
                spec = new FakeResponse(404, "{}");
            }
            final FakeResponse response = spec;
            FakeHttpConnection connection = new FakeHttpConnection(url, response.code(),
                    response.body()) {
                @Override
                public String getHeaderField(String name) {
                    return "Retry-After".equalsIgnoreCase(name)
                            ? response.retryAfter()
                            : super.getHeaderField(name);
                }
            };
            lyricallyConnections.add(connection);
            return connection;
        }
        return new FakeHttpConnection(url, 404, "{}");
    }

    /** The Lyrically throttle is process-wide static state; start each test from a free slot. */
    private static void resetThrottle() throws Exception {
        Field field = AppleMusicProvider.class.getDeclaredField("LYRICALLY_LAST_REQUEST_TIME");
        field.setAccessible(true);
        ((AtomicLong) field.get(null)).set(0);
    }
}
