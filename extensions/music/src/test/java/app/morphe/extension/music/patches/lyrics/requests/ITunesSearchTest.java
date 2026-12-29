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
import static org.junit.Assert.assertTrue;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import app.morphe.extension.music.patches.lyrics.LyricsMatch;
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

    private static final String TTML = "<tt xmlns=\"http://www.w3.org/ns/ttml\"><body><div>"
            + "<p begin=\"00:01.000\" end=\"00:03.000\">"
            + "<span begin=\"00:01.000\" end=\"00:02.000\">Look</span> "
            + "<span begin=\"00:02.000\" end=\"00:03.000\">up</span>"
            + "</p></div></body></tt>";
    /** The format of the real service, with the singer in front of the words. */
    private static final String ELRC = "[by:Generated using Lyrically API]\n"
            + "[00:01.000]v1: <00:01.000>Look <00:02.000>up<00:03.000>\n";

    /** What Lyrically answers, in order. */
    private final Deque<HttpURLConnection> lyrically = new ArrayDeque<>();

    @Before
    public void setUp() throws Exception {
        LyricsTestEnv.bootstrap();
        String songs = new JSONObject().put("results", new JSONArray(List.of(
                song(1, "Clair de Lune", "Debussy", 300)))).toString();
        Requester.setConnectionProvider(url -> url.getHost().equals("itunes.apple.com")
                ? new FakeHttpConnection(url, 200, songs)
                : lyrically.remove());
    }

    @After
    public void tearDown() {
        Requester.setConnectionProvider(null);
    }

    private void lyricallyAnswers(int code, String body, @Nullable String retryAfter) throws IOException {
        lyrically.add(new FakeHttpConnection(new URL("https://example.com"), code, body) {
            @Override
            public String getHeaderField(String name) {
                return name.equals("Retry-After") ? retryAfter : null;
            }
        });
    }

    @Nullable
    private static LyricsProvider.FetchResult fetchViaLyrically() throws Exception {
        // Not held back by the request of the test before.
        AppleMusicProvider.lastLyricallyRequestTime.set(0);
        return new AppleMusicProvider().fetch(TRACK);
    }

    private static void assertWordSynced(@Nullable LyricsProvider.FetchResult result) {
        assertNotNull(result);
        assertNotNull(result.lyrics());
        assertEquals("Look up", result.lyrics().lines().get(0).text());
        assertEquals(2, LyricsRequests.syncRank(result.lyrics()));
        // The provider that the cache saves it for.
        assertEquals("Apple", LyricsMatch.cacheSourceFor(result.lyrics()));
    }

    @Test
    public void lyricallyFormatsKeepTheirWordTimings() throws Exception {
        lyricallyAnswers(200, new JSONObject().put("ttmlContent", TTML).put("elrc", "[00:09.000]Other").toString(), null);
        assertWordSynced(fetchViaLyrically());

        lyricallyAnswers(200, new JSONObject().put("ttmlContent", JSONObject.NULL)
                .put("elrcMultiPerson", ELRC).toString(), null);
        assertWordSynced(fetchViaLyrically());
    }

    @Test
    public void onlyAnAnswerOfLyricallyIsAMiss() throws Exception {
        lyricallyAnswers(404, "{}", null);
        assertNull(fetchViaLyrically());

        lyricallyAnswers(403, "{}", null);
        assertThrows(IOException.class, ITunesSearchTest::fetchViaLyrically);
    }

    @Test
    public void busyLyricallyIsAskedOnceMore() throws Exception {
        lyricallyAnswers(503, "{}", "0");
        lyricallyAnswers(200, new JSONObject().put("ttmlContent", TTML).toString(), null);
        assertWordSynced(fetchViaLyrically());

        lyricallyAnswers(503, "{}", "0");
        lyricallyAnswers(503, "{}", "0");
        assertThrows(IOException.class, ITunesSearchTest::fetchViaLyrically);

        // Fails right away, as the lookup is over before the wait is.
        lyricallyAnswers(429, "{}", "60");
        assertThrows(IOException.class, ITunesSearchTest::fetchViaLyrically);
        assertTrue(lyrically.isEmpty());
    }

    @Test
    public void retryAfterIsReadAsSecondsOrDate() throws Exception {
        assertEquals(60_000L, retryAfterOf("60"));
        assertEquals(0L, retryAfterOf("-5"));
        assertEquals(Long.MAX_VALUE, retryAfterOf("9999999999999999999"));
        assertEquals(3_000L, retryAfterOf(null));
        assertEquals(3_000L, retryAfterOf("soon"));
        assertEquals(0L, retryAfterOf("Wed, 21 Oct 2015 07:28:00 GMT"));
        final long wait = retryAfterOf(DateTimeFormatter.RFC_1123_DATE_TIME.format(
                ZonedDateTime.now(ZoneOffset.UTC).plusMinutes(1)));
        assertTrue("wait: " + wait, wait > 50_000 && wait <= 60_000);
    }

    private static long retryAfterOf(String header) throws Exception {
        HttpURLConnection connection = new FakeHttpConnection(
                new URL("https://example.com"), 503, "{}") {
            @Override
            public String getHeaderField(String name) {
                return name.equals("Retry-After") ? header : null;
            }
        };
        return LyricsRequests.retryAfterMs(connection);
    }
}
