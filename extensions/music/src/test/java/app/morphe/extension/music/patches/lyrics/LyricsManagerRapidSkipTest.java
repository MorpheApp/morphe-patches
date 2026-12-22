/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6902
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.net.Uri;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;

/** The tracks passed over by rapid skips must not hold back the lookup of the playing track. */
public class LyricsManagerRapidSkipTest {

    private static final int SKIPS = 40;
    private static final String FAILING_VIDEO_ID = "failing";
    /** Well below the time a lookup waits for the segments of its track. */
    private static final long RELEASE_TIMEOUT_MS = 2_000;

    /** Video ids SponsorBlock was asked about, in order. */
    private final List<String> requests = new CopyOnWriteArrayList<>();
    /** Holds the first request, like a slow server does. */
    private final CountDownLatch firstAnswer = new CountDownLatch(1);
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
        Requester.setConnectionProvider(url -> new SegmentsConnection(url));
    }

    @After
    public void tearDown() {
        SkipSegments.setPlayingVideo("");
        firstAnswer.countDown();
        Requester.setConnectionProvider(null);
        Settings.LYRICS_SB_MATCHING.save(sbMatching);
        Settings.LYRICS_ENABLED.save(lyricsEnabled);
    }

    @Test
    public void skippedTracksAreNotRequestedAndFreeTheirLookupThreads() throws Exception {
        LyricsManager manager = LyricsManager.getInstance();
        for (int i = 0; i <= SKIPS; i++) {
            skipTo(manager, "rapidSkip" + i);
        }

        // Only the playing track may still wait.
        ThreadPoolExecutor lookups = lookupExecutor(manager);
        assertTrue("Lookups running: " + lookups.getActiveCount() + ", queued: " + lookups.getQueue().size(),
                waitUntil(() -> lookups.getQueue().isEmpty() && lookups.getActiveCount() <= 1));

        // The request that was running, then the one of the playing track.
        firstAnswer.countDown();
        final String playing = "rapidSkip" + SKIPS;
        assertTrue("Requests: " + requests, waitUntil(() -> requests.contains(playing)));
        assertTrue("Requests: " + requests, requests.size() <= 2);
    }

    @Test
    public void returningToASkippedTrackReusesItsRunningRequest() throws Exception {
        SkipSegments.prefetch("skipBackA");
        assertTrue(waitUntil(() -> requests.contains("skipBackA")));
        SkipSegments.prefetch("skipBackB");
        SkipSegments.setPlayingVideo("skipBackB");
        SkipSegments.prefetch("skipBackA");
        SkipSegments.setPlayingVideo("skipBackA");

        firstAnswer.countDown();
        assertEquals(List.of(), SkipSegments.await("skipBackA", 0));
        // Runs after everything queued before it.
        SkipSegments.setPlayingVideo("skipBackC");
        SkipSegments.await("skipBackC", 0);
        assertEquals(List.of("skipBackA", "skipBackC"), requests);
    }

    @Test
    public void returningToASkippedTrackKeepsTheCooldownOfItsFailedRequest() throws Exception {
        SkipSegments.prefetch(FAILING_VIDEO_ID);
        assertTrue(waitUntil(() -> requests.contains(FAILING_VIDEO_ID)));
        SkipSegments.setPlayingVideo("");
        SkipSegments.prefetch(FAILING_VIDEO_ID);
        // Runs after everything queued before it.
        SkipSegments.prefetch("afterFailing");

        firstAnswer.countDown();
        assertTrue("Requests: " + requests, waitUntil(() -> requests.contains("afterFailing")));
        assertEquals(List.of(FAILING_VIDEO_ID, "afterFailing"), requests);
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

    private static ThreadPoolExecutor lookupExecutor(LyricsManager manager) throws Exception {
        Field field = LyricsManager.class.getDeclaredField("lookupExecutor");
        field.setAccessible(true);
        return (ThreadPoolExecutor) field.get(manager);
    }

    private static boolean waitUntil(BooleanSupplier condition) throws InterruptedException {
        final long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(RELEASE_TIMEOUT_MS);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) return false;
            Thread.sleep(10);
        }
        return true;
    }

    /** Answers that the video has no segments, or fails for {@link #FAILING_VIDEO_ID}. */
    private final class SegmentsConnection extends HttpURLConnection {

        SegmentsConnection(URL url) {
            super(url);
        }

        @Override
        public int getResponseCode() {
            final String query = url.getQuery();
            final String videoId = query.substring("videoID=".length(), query.indexOf('&'));
            requests.add(videoId);
            try {
                firstAnswer.await();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            return videoId.equals(FAILING_VIDEO_ID) ? HTTP_UNAVAILABLE : HTTP_NOT_FOUND;
        }

        @Override
        public void connect() {
        }

        @Override
        public void disconnect() {
        }

        @Override
        public boolean usingProxy() {
            return false;
        }
    }
}
