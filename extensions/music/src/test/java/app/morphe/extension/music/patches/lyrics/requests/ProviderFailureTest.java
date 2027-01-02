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

/** The providers that ask more than one server, or that repeat a request. */
public class ProviderFailureTest {

    private record Answer(int code, String body) {
    }

    private static final TrackInfo TRACK = new TrackInfo("Blue Sky", "Some Artist", "", 200);
    private static final Answer SERVER_ERROR = new Answer(500, "");

    /** What each host answers with. A connection to any other host fails. */
    private final Map<String, Answer> answers = new HashMap<>();
    private final List<String> requests = new ArrayList<>();
    /** How many requests fail before any is answered. */
    private int failingRequests;

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
        Requester.setConnectionProvider(this::openConnection);
    }

    @After
    public void tearDown() {
        Requester.setConnectionProvider(null);
    }

    @Test
    public void qqSearchIsAMissIfOneHostAnswers() throws Exception {
        answers.put("c.y.qq.com", SERVER_ERROR);
        assertThrows(IOException.class, () -> new QQProvider().fetch(TRACK));

        answers.put("u.y.qq.com", new Answer(200, "{\"code\":0}"));
        assertNull(new QQProvider().fetch(TRACK));
    }

    @Test
    public void lyricsPlusIgnoresTheNotFoundPageOfARemovedMirror() throws Exception {
        answers.put("lyricsplus.prjktla.workers.dev", new Answer(404, "<!DOCTYPE html><html></html>"));
        assertThrows(Exception.class, () -> new LyricsPlusProvider().fetch(TRACK));

        answers.put("lyricsplus.binimum.org", new Answer(404, "{\"error\":\"not found\"}"));
        assertNull(new LyricsPlusProvider().fetch(TRACK));
    }

    @Test
    public void petitLyricsIsAMissOnlyIfAllRequestsAreAnswered() throws Exception {
        answers.put("p0.petitlyrics.com", new Answer(200, "<response><status>00000000</status></response>"));
        assertNull(new PetitLyricsProvider().fetch(TRACK));

        requests.clear();
        failingRequests = 1;
        assertThrows(IOException.class, () -> new PetitLyricsProvider().fetch(TRACK));
        assertEquals(3, requests.size());
    }

    @Test
    public void geniusErrorIsNotRequestedAgain() {
        answers.put("genius.com", SERVER_ERROR);
        assertThrows(IOException.class, () -> GeniusProvider.get("https://genius.com/song", false, 1000,
                LyricsRequests::parseGzipString));
        assertEquals(List.of("genius.com"), requests);
    }

    private HttpURLConnection openConnection(URL url) throws IOException {
        requests.add(url.getHost());
        Answer answer = answers.get(url.getHost());
        if (answer == null || requests.size() <= failingRequests) {
            throw new IOException("offline");
        }
        return new FakeHttpConnection(url, answer.code, answer.body);
    }
}
