/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6902
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics;

import static org.junit.Assert.assertEquals;

import android.net.Uri;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.FakeHttpConnection;
import app.morphe.extension.shared.requests.Requester;

/** The tracks passed over by rapid skips must not hold back the lookup of the playing track. */
public class LyricsManagerRapidSkipTest {

    /** More than the lookup threads. */
    private static final int SKIPS = 20;
    /** Below the time a lookup waits for the segments of its track. */
    private static final int RELEASE_TIMEOUT_SECONDS = 3;
    private static final int TEST_TIMEOUT_MS = 60_000;

    /** Videos that SponsorBlock was asked about, in order. */
    private final BlockingQueue<String> requests = new LinkedBlockingQueue<>();
    /** Holds the first request, like a slow server does. */
    private final CountDownLatch answer = new CountDownLatch(1);
    private boolean sbMatching;
    private boolean lyricsEnabled;

    @Before
    public void setUp() throws Exception {
        LyricsTestEnv.bootstrap();
        sbMatching = Settings.LYRICS_SB_MATCHING.get();
        Settings.LYRICS_SB_MATCHING.save(true);
        // Keeps out the prefetch of the next track, which needs a network service the fake context lacks.
        lyricsEnabled = Settings.LYRICS_ENABLED.get();
        Settings.LYRICS_ENABLED.save(false);
        // Requests send the app version, which the fake context has no package manager for.
        Field versionName = Utils.class.getDeclaredField("versionName");
        versionName.setAccessible(true);
        versionName.set(null, "1.0");
        Requester.setConnectionProvider(this::openConnection);
    }

    @After
    public void tearDown() {
        answer.countDown();
        Requester.setConnectionProvider(null);
        Settings.LYRICS_SB_MATCHING.save(sbMatching);
        Settings.LYRICS_ENABLED.save(lyricsEnabled);
    }

    @Test(timeout = TEST_TIMEOUT_MS)
    public void skippedTracksAreNotRequestedAndFreeTheirLookupThreads() throws Exception {
        LyricsManager manager = LyricsManager.getInstance();
        skipTo(manager, "running");
        assertEquals("running", requests.take());
        for (int i = 0; i < SKIPS; i++) {
            skipTo(manager, "skipped" + i);
        }
        // Times out if the lookups of the skipped tracks still hold all threads.
        lookupExecutor(manager).submit(() -> { }).get(RELEASE_TIMEOUT_SECONDS, TimeUnit.SECONDS);

        skipTo(manager, "playing");
        answer.countDown();
        assertEquals("playing", requests.take());
    }

    @Test(timeout = TEST_TIMEOUT_MS)
    public void returningToASkippedTrackUsesItsRunningRequest() throws Exception {
        SkipSegments.prefetch("returned");
        assertEquals("returned", requests.take());
        SkipSegments.prefetch("skipped");
        SkipSegments.cancelQueuedExcept("skipped");
        SkipSegments.prefetch("returned");
        SkipSegments.cancelQueuedExcept("returned");

        answer.countDown();
        assertEquals(List.of(), SkipSegments.await("returned", 0));
        // Runs after everything that was queued before it.
        SkipSegments.prefetch("next");
        assertEquals("next", requests.take());
    }

    /** What the metadata of a new track does. */
    private static void skipTo(LyricsManager manager, String videoId) throws Exception {
        SkipSegments.prefetch(videoId);
        Method method = LyricsManager.class.getDeclaredMethod("commitTrackChange", TrackInfo.class,
                String.class, String.class, Uri.class, String.class, boolean.class);
        method.setAccessible(true);
        method.invoke(manager, new TrackInfo(videoId, "Artist", "Album", 200),
                videoId, "Artist", null, videoId, false);
    }

    private static ExecutorService lookupExecutor(LyricsManager manager) throws Exception {
        Field field = LyricsManager.class.getDeclaredField("lookupExecutor");
        field.setAccessible(true);
        return (ExecutorService) field.get(manager);
    }

    /** Answers that the video has no segments. */
    private HttpURLConnection openConnection(URL url) {
        String query = url.getQuery();
        // The lyrics manager can also have other requests running.
        if (query != null && query.startsWith("videoID=")) {
            requests.add(query.substring("videoID=".length(), query.indexOf('&')));
            try {
                answer.await();
            } catch (InterruptedException ex) {
                throw new IllegalStateException(ex);
            }
        }
        return new FakeHttpConnection(url, Requester.HTTP_STATUS_CODE_NOT_FOUND, "");
    }
}
