/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.requests;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.requests.FakeHttpConnection;

/**
 * No result is saved as a track without lyrics, so a failed request has to be an exception.
 */
public class FailedRequestTest {

    private static final String MISS = "miss";
    private static final String FAILURE = "failure";

    private final List<String> asked = new ArrayList<>();

    @Test
    public void onlyNotFoundIsAMiss() throws Exception {
        assertFalse(LyricsRequests.hasFailed("Test", connection(200)));
        assertTrue(LyricsRequests.hasFailed("Test", connection(404)));
        for (int code : new int[]{204, 400, 401, 403, 429, 500, 503}) {
            FakeHttpConnection connection = connection(code);
            assertThrows("HTTP " + code, IOException.class,
                    () -> LyricsRequests.hasFailed("Test", connection));
            assertTrue(connection.isDisconnected());
        }
    }

    @Test
    public void notFoundIsAnErrorForARequiredRequest() {
        assertThrows(IOException.class, () -> LyricsRequests.requireSuccess("Test", connection(404)));
    }

    @Test
    public void failedSourceMattersOnlyWithoutAResult() throws Exception {
        assertEquals("lyrics", LyricsRequests.firstResult("Test", List.of(FAILURE, MISS, "lyrics", "unused"), this::ask));
        assertEquals(List.of(FAILURE, MISS, "lyrics"), asked);

        assertNull(LyricsRequests.firstResult("Test", List.of(MISS, MISS), this::ask));
        assertThrows(IOException.class,
                () -> LyricsRequests.firstResult("Test", List.of(FAILURE, MISS), this::ask));
        assertThrows(IOException.class,
                () -> LyricsRequests.fetchCandidatesOrThrow("Test", List.of(MISS, FAILURE), this::ask));
    }

    @Test
    public void oneWorkingMirrorIsEnoughForAMiss() throws Exception {
        assertEquals("lyrics", LyricsRequests.firstMirrorResult("Test", List.of(FAILURE, "lyrics"), this::ask));
        assertNull(LyricsRequests.firstMirrorResult("Test", List.of(FAILURE, MISS, FAILURE), this::ask));
        assertThrows(IOException.class,
                () -> LyricsRequests.firstMirrorResult("Test", List.of(FAILURE, FAILURE), this::ask));
    }

    private String ask(String source) throws IOException {
        asked.add(source);
        if (source.equals(FAILURE)) {
            throw new IOException("expected");
        }
        return source.equals(MISS) ? null : source;
    }

    private static FakeHttpConnection connection(int code) throws IOException {
        return new FakeHttpConnection(new URL("https://example.com"), code, "");
    }
}
