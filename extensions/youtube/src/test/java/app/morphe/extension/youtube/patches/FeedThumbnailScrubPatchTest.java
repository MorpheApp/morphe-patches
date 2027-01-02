/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6213
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import app.morphe.extension.shared.TestEnvironment;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.shared.requests.FakeHttpConnection;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.utils.StreamUtils;
import app.morphe.extension.youtube.patches.FeedThumbnailStoryboard.Chapter;
import app.morphe.extension.youtube.patches.FeedThumbnailStoryboard.FrameLocation;
import app.morphe.extension.youtube.patches.FeedThumbnailStoryboard.MoveDecision;
import app.morphe.extension.youtube.patches.FeedThumbnailStoryboard.SpecResult;
import app.morphe.extension.youtube.patches.FeedThumbnailStoryboard.StoryboardLevel;

public class FeedThumbnailScrubPatchTest {

    private static final String SAMPLE_SPEC =
            "https://i.ytimg.com/sb/dQw4w9WgXcQ/storyboard3_L$L/$N.jpg?sqp=-oaymwENSDfyq4qpAwVwAcABBqLzl_8DBgi6kZ2uBg=="
                    + "|48#27#100#10#10#0#default#rs$AOn4CLA111"
                    + "|80#45#108#10#10#2000#M$M#rs$AOn4CLB222"
                    + "|160#90#108#5#5#2000#M$M#rs$AOn4CLC333";

    private static final String SAMPLE_HIRES_L3_SPEC = SAMPLE_SPEC
            + "|320#180#108#3#3#2000#M$M#rs$AOn4CLD444";

    @BeforeClass
    public static void setUpContext() {
        TestEnvironment.bootstrap();
    }

    @Before
    public void setUp() {
        FeedThumbnailStoryboard.clearCachesForTesting();
        Utils.deleteQuietly(FeedThumbnailStoryboard.getSpecCacheFile());
    }

    @After
    public void tearDown() {
        Requester.setConnectionProvider(null);
        FeedThumbnailStoryboard.clearCachesForTesting();
    }

    @Test
    public void parseSpecSelectsHighestResolutionLevelAndMapsSheetsAndGridCells() {
        StoryboardLevel level = FeedThumbnailStoryboard.parseSpec(SAMPLE_SPEC);
        assertNotNull(level);
        assertEquals(2, level.levelIndex());
        assertEquals(160, level.frameWidth());
        assertEquals(90, level.frameHeight());
        assertEquals(108, level.frameCount());
        assertEquals(5, level.columns());
        assertEquals(5, level.rows());
        assertEquals(2000, level.intervalMs());

        FrameLocation start = level.frameAt(0L, 213_000L);
        assertEquals(0, start.frameIndex());
        assertEquals(0, start.sheetIndex());
        assertEquals(0, start.row());
        assertEquals(0, start.column());
        assertEquals(
                "https://i.ytimg.com/sb/dQw4w9WgXcQ/storyboard3_L2/M0.jpg?sqp=-oaymwENSDfyq4qpAwVwAcABBqLzl_8DBgi6kZ2uBg==&sigh=rs%24AOn4CLC333",
                start.sheetUrl()
        );

        // 54,500 ms -> frame 27 -> sheet 1 (25 frames per 5x5 sheet), index 2 -> row 0, col 2.
        FrameLocation mid = level.frameAt(54_500L, 213_000L);
        assertEquals(27, mid.frameIndex());
        assertEquals(1, mid.sheetIndex());
        assertEquals(0, mid.row());
        assertEquals(2, mid.column());
        assertTrue(mid.sheetUrl().contains("/storyboard3_L2/M1.jpg?"));

        // Past end clamps to last frame (107 -> sheet 4, index 7 -> row 1, col 2).
        FrameLocation end = level.frameAt(999_000L, 213_000L);
        assertEquals(107, end.frameIndex());
        assertEquals(4, end.sheetIndex());
        assertEquals(1, end.row());
        assertEquals(2, end.column());

        // High-res L3 (320x180, 3x3 = 9 frames/sheet) is preferred over L2 (160x90) and prefetches neighbor sheets.
        StoryboardLevel hiRes = FeedThumbnailStoryboard.parseSpec(SAMPLE_HIRES_L3_SPEC);
        assertNotNull(hiRes);
        assertEquals(3, hiRes.levelIndex());
        assertEquals(320, hiRes.frameWidth());
        assertEquals(180, hiRes.frameHeight());
        assertEquals(12, hiRes.totalSheetCount());
        assertEquals(-1, hiRes.adjacentPrefetchSheetIndex(0));
        assertEquals(1, hiRes.adjacentPrefetchSheetIndex(5));
        assertEquals(0, hiRes.adjacentPrefetchSheetIndex(10));
        assertEquals(-1, hiRes.adjacentPrefetchSheetIndex(107));
    }

    @Test
    public void zeroIntervalOverviewLevelDistributesFramesAcrossTotalDuration() {
        String overviewOnly = "https://i.ytimg.com/sb/abcdefghijk/storyboard3_L$L/$N.jpg"
                + "|120#90#100#10#10#0#default#rs$AOn4CLOverview";
        StoryboardLevel level = FeedThumbnailStoryboard.parseSpec(overviewOnly);
        assertNotNull(level);
        assertEquals(50, level.frameAt(150_000L, 300_000L).frameIndex());
        assertEquals(99, level.frameAt(300_000L, 300_000L).frameIndex());
        assertTrue(level.frameAt(0L, 300_000L).sheetUrl().endsWith("?sigh=rs%24AOn4CLOverview"));
    }

    @Test
    public void unverifiedOrInsecureStoryboardDestinationsAreRejected() throws Exception {
        assertNull(FeedThumbnailStoryboard.parseSpec(
                "http://i.ytimg.com/sb/id/L$L/$N.jpg|160#90#10#5#5#2000#M$M#sig"));
        assertNull(FeedThumbnailStoryboard.parseSpec(
                "https://evil.example.org/sb/id/L$L/$N.jpg|160#90#10#5#5#2000#M$M#sig"));

        AtomicInteger opens = new AtomicInteger();
        Requester.setConnectionProvider(url -> {
            opens.incrementAndGet();
            throw new IOException("Unexpected network open");
        });

        assertThrows(IOException.class, () ->
                FeedThumbnailStoryboard.fetchSheetNetwork("https://example.com/M0.jpg?sigh=abc"));
        assertThrows(IOException.class, () ->
                FeedThumbnailStoryboard.fetchSheetNetwork("http://i.ytimg.com/M0.jpg?sigh=abc"));
        assertThrows(IOException.class, () ->
                FeedThumbnailStoryboard.fetchSheetNetwork("https://user@i.ytimg.com/M0.jpg?sigh=abc"));
        assertThrows(IOException.class, () ->
                FeedThumbnailStoryboard.fetchSheetNetwork("https://i.ytimg.com/M0.jpg?sigh=abc#frag"));
        assertEquals(0, opens.get());

        assertNotNull(FeedThumbnailStoryboard.verifyStoryboardImageUri("https://i.ytimg.com/sb/x/M0.webp?sigh=1"));
        assertNotNull(FeedThumbnailStoryboard.verifyStoryboardImageUri("https://yt3.ggpht.com/sb/x/M0.webp"));
    }

    @Test
    public void anonymousPlayerStoryboardFetchNeverLeaksAuthHeadersAndDisablesRedirects() throws Exception {
        Map<String, String> previous = AuthUtils.getRequestHeader();
        var authorization = AuthUtils.class.getDeclaredField("authorization");
        var visitor = AuthUtils.class.getDeclaredField("visitorId");
        var incognito = AuthUtils.class.getDeclaredField("incognitoStatus");
        authorization.setAccessible(true);
        visitor.setAccessible(true);
        incognito.setAccessible(true);
        final boolean previousIncognito = incognito.getBoolean(null);

        try {
            AuthUtils.setRequestHeaders("https://www.youtube.com", Map.of(
                    "Authorization", "Bearer secret-token",
                    "X-Goog-Visitor-Id", "visitor-123"));
            AuthUtils.setPageId("page-456");
            AuthUtils.setIncognitoStatus(false);

            String jsonReply = new JSONObject()
                    .put("playabilityStatus", new JSONObject().put("status", "OK"))
                    .put("videoDetails", new JSONObject()
                            .put("videoId", "dQw4w9WgXcQ")
                            .put("lengthSeconds", "213")
                            .put("title", "Test"))
                    .put("storyboards", new JSONObject()
                            .put("playerStoryboardSpecRenderer", new JSONObject().put("spec", SAMPLE_HIRES_L3_SPEC)))
                    .toString();

            FakeHttpConnection mockConnection = new FakeHttpConnection(
                    new URL(FeedThumbnailStoryboard.PLAYER_STORYBOARD_URL),
                    Requester.HTTP_STATUS_CODE_SUCCESS, jsonReply);

            Requester.setConnectionProvider(url -> {
                assertEquals(FeedThumbnailStoryboard.PLAYER_STORYBOARD_URL, url.toString());
                return mockConnection;
            });

            SpecResult result = FeedThumbnailStoryboard.fetchSpecNetwork("dQw4w9WgXcQ", 1_000L, 0f);
            assertFalse(mockConnection.getInstanceFollowRedirects());
            assertNull(mockConnection.getRequestProperty("Authorization"));
            assertNull(mockConnection.getRequestProperty("X-Goog-Visitor-Id"));
            assertNull(mockConnection.getRequestProperty("X-Goog-PageId"));

            JSONObject sent = new JSONObject(mockConnection.getSentBody());
            assertEquals("dQw4w9WgXcQ", sent.getString("videoId"));
            assertEquals("WEB", sent.getJSONObject("context").getJSONObject("client").getString("clientName"));
            assertTrue(sent.getJSONObject("playbackContext")
                    .getJSONObject("contentPlaybackContext")
                    .getInt("signatureTimestamp") >= 20_795);

            assertTrue(result.hasStoryboard());
            assertEquals(213, result.durationSeconds());
            assertEquals(320, result.level().frameWidth());
            assertEquals(180, result.level().frameHeight());

            // Also verify automatic ANDROID fallback when WEB returns UNPLAYABLE without storyboards.
            List<FakeHttpConnection> connections = new ArrayList<>();
            String unplayableReply = new JSONObject()
                    .put("playabilityStatus", new JSONObject().put("status", "UNPLAYABLE"))
                    .toString();
            String androidReply = new JSONObject()
                    .put("playabilityStatus", new JSONObject().put("status", "OK"))
                    .put("videoDetails", new JSONObject().put("videoId", "dQw4w9WgXcQ").put("lengthSeconds", "213"))
                    .put("storyboards", new JSONObject()
                            .put("playerStoryboardSpecRenderer", new JSONObject().put("spec", SAMPLE_SPEC)))
                    .toString();
            Requester.setConnectionProvider(url -> {
                String reply = connections.isEmpty() ? unplayableReply : androidReply;
                FakeHttpConnection connection = new FakeHttpConnection(url, Requester.HTTP_STATUS_CODE_SUCCESS, reply);
                connections.add(connection);
                return connection;
            });

            SpecResult fallbackResult = FeedThumbnailStoryboard.fetchSpecNetwork("dQw4w9WgXcQ", 2_000L, 0f);
            assertEquals(2, connections.size());
            assertNull(connections.get(1).getRequestProperty("Authorization"));
            assertNull(connections.get(1).getRequestProperty("X-Goog-Visitor-Id"));
            JSONObject androidSent = new JSONObject(connections.get(1).getSentBody());
            assertEquals("ANDROID", androidSent.getJSONObject("context").getJSONObject("client").getString("clientName"));
            assertTrue(fallbackResult.hasStoryboard());
            assertEquals(160, fallbackResult.level().frameWidth());
        } finally {
            authorization.set(null, previous.get("Authorization"));
            visitor.set(null, previous.get("X-Goog-Visitor-Id"));
            AuthUtils.setPageId(previous.get("X-Goog-PageId"));
            AuthUtils.setIncognitoStatus(previousIncognito);
        }
    }

    private static final String ID = "dQw4w9WgXcQ";
    private static final String OTHER_ID = "aqz-KE-bpKQ";
    private static final String LOGIN_REQUIRED = "{\"playabilityStatus\":{\"status\":\"LOGIN_REQUIRED\"}}";
    // Has no more frames than the public thumbnails.
    private static final String SPARSE_SPEC = "https://i.ytimg.com/sb/x/$N.jpg|160#90#3#3#1#1000#M$M#sig";

    private static String playerReply(String videoId, String status, int durationSeconds, String spec) throws Exception {
        return new JSONObject()
                .put("playabilityStatus", new JSONObject().put("status", status))
                .put("videoDetails", new JSONObject()
                        .put("videoId", videoId)
                        .put("lengthSeconds", String.valueOf(durationSeconds))
                        .put("shortDescription", "Private description"))
                .put("storyboards", new JSONObject()
                        .put("playerStoryboardSpecRenderer", new JSONObject().put("spec", spec)))
                .toString();
    }

    /**
     * Answers the player requests with each of the replies in order, and repeats the last one.
     * A null reply is a server error. Images are answered with the given status.
     *
     * @return The URLs that were requested.
     */
    private static List<String> answer(int imageStatus, String... playerReplies) {
        List<String> urls = new ArrayList<>();
        AtomicInteger playerRequests = new AtomicInteger();
        Requester.setConnectionProvider(url -> {
            urls.add(url.toString());
            if (!url.toString().equals(FeedThumbnailStoryboard.PLAYER_STORYBOARD_URL)) {
                return new FakeHttpConnection(url, imageStatus, new byte[]{1, 2, 3});
            }
            String reply = playerReplies[Math.min(playerRequests.getAndIncrement(), playerReplies.length - 1)];
            return reply == null ? new FakeHttpConnection(url, 503, "") : new FakeHttpConnection(url, 200, reply);
        });
        return urls;
    }

    private static SpecResult fetch(String videoId, long nowMs) throws Exception {
        return FeedThumbnailStoryboard.fetchSpecNetwork(videoId, nowMs, 0.5f);
    }

    private static JSONArray savedSpecs() throws Exception {
        File file = FeedThumbnailStoryboard.getSpecCacheFile();
        return file.exists() ? new JSONArray(StreamUtils.readText(file)) : new JSONArray();
    }

    @Test
    public void framesAreSpreadEvenlyIfDurationIsNotKnown() {
        StoryboardLevel stills = StoryboardLevel.ofStills(ID);
        StoryboardLevel timed = FeedThumbnailStoryboard.parseSpec(SAMPLE_SPEC);
        for (int duration : new int[]{0, 213}) {
            assertEquals("https://i.ytimg.com/vi/" + ID + "/mq1.jpg", stills.frameAtFraction(0.3f, duration).sheetUrl());
            assertEquals("https://i.ytimg.com/vi/" + ID + "/mq2.jpg", stills.frameAtFraction(0.5f, duration).sheetUrl());
            assertEquals("https://i.ytimg.com/vi/" + ID + "/mq3.jpg", stills.frameAtFraction(1f, duration).sheetUrl());
            assertEquals(0, stills.frameAtFraction(1f, duration).column());
        }
        assertEquals(54, timed.frameAtFraction(0.5f, 0).frameIndex());
        assertEquals(107, timed.frameAtFraction(1f, 0).frameIndex());
        assertEquals(53, timed.frameAtFraction(0.5f, 213).frameIndex());
    }

    @Test
    public void androidIsAskedIfWebHasNoStoryboard() throws Exception {
        String webDetails = playerReply(ID, "OK", 214, "");
        String android = playerReply(ID, "OK", 213, SAMPLE_SPEC);

        for (String web : new String[]{webDetails, LOGIN_REQUIRED, "{", null}) {
            answer(200, web, android);
            SpecResult result = fetch(ID, 1_000L);
            assertEquals(108, result.level().frameCount());
            assertEquals(213, result.durationSeconds());
        }

        // The details of WEB are kept if ANDROID does not help.
        for (String failedAndroid : new String[]{LOGIN_REQUIRED, "{", null}) {
            answer(200, webDetails, failedAndroid);
            SpecResult result = fetch(ID, 1_000L);
            assertFalse(result.hasStoryboard());
            assertEquals(214, result.durationSeconds());
        }

        answer(200, LOGIN_REQUIRED, null);
        assertThrows(IOException.class, () -> fetch(ID, 1_000L));
    }

    @Test
    public void stillsAreUsedOnlyIfBothClientsRequireLogin() throws Exception {
        answer(200, LOGIN_REQUIRED);
        SpecResult stills = fetch(ID, 1_000L);
        assertTrue(stills.hasOnlyStills());

        // They expire soon, so that the next hold asks for the storyboard again.
        FeedThumbnailStoryboard.finishSpecFetch(ID, stills, 1_000L);
        final long expiresMs = 1_000L + FeedThumbnailStoryboard.SPEC_FAILURE_COOLDOWN_MS;
        assertEquals(stills, FeedThumbnailStoryboard.getCachedSpec(ID, expiresMs - 1));
        assertNull(FeedThumbnailStoryboard.getCachedSpec(ID, expiresMs));

        answer(200, LOGIN_REQUIRED, "{}");
        assertFalse(fetch(ID, 1_000L).hasStoryboard());
        answer(200, "{}", LOGIN_REQUIRED);
        assertFalse(fetch(ID, 1_000L).hasStoryboard());
    }

    @Test
    public void refreshReplacesStillsOnlyWithMoreFrames() throws Exception {
        answer(200, LOGIN_REQUIRED);
        SpecResult stills = fetch(ID, 1_000L);

        for (String reply : List.of(LOGIN_REQUIRED, "{}", playerReply(ID, "OK", 213, SPARSE_SPEC))) {
            List<String> requests = answer(200, reply);
            assertSame(stills, FeedThumbnailStoryboard.refreshStills(ID, 2_500L, stills));
            assertEquals(1, requests.size());
        }

        answer(200, playerReply(ID, "OK", 213, SAMPLE_SPEC));
        SpecResult refreshed = FeedThumbnailStoryboard.refreshStills(ID, 2_500L, stills);
        assertEquals(108, refreshed.level().frameCount());
        assertEquals(2_500L, refreshed.fetchedAtMs());
        assertEquals(1, savedSpecs().length());
    }

    @Test
    public void savedStoryboardIsUsedWhileItsImagesAreAvailable() throws Exception {
        answer(200, playerReply(ID, "OK", 213, SAMPLE_SPEC));
        SpecResult original = fetch(ID, 1_000L);
        assertFalse(savedSpecs().toString().contains("Private description"));
        String selectedSheet = original.level().frameAtFraction(0.5f, 213).sheetUrl();
        final long expiresMs = 1_000L + FeedThumbnailStoryboard.SPEC_TTL_MS;

        List<String> requests = answer(200, LOGIN_REQUIRED);
        assertEquals(original, fetch(ID, expiresMs - 1));
        assertEquals(selectedSheet, requests.get(2));
        assertArrayEquals(new byte[]{1, 2, 3}, FeedThumbnailStoryboard.getCachedSheet(selectedSheet));

        assertTrue("expired", fetch(ID, expiresMs).hasOnlyStills());
        assertTrue("clock was set back", fetch(ID, 999L).hasOnlyStills());
        assertTrue("other video", fetch(OTHER_ID, 2_000L).hasOnlyStills());

        FeedThumbnailStoryboard.clearCachesForTesting();
        answer(403, LOGIN_REQUIRED);
        assertTrue("signature expired", fetch(ID, 2_000L).hasOnlyStills());
    }

    @Test
    public void onlyUsableStoryboardsOfRequestedVideoAreSaved() throws Exception {
        for (String reply : List.of(
                playerReply(OTHER_ID, "OK", 213, SAMPLE_SPEC),
                playerReply(ID, "UNPLAYABLE", 213, SAMPLE_SPEC),
                playerReply(ID, "OK", 0, SAMPLE_SPEC),
                playerReply(ID, "OK", 213, SPARSE_SPEC))) {
            answer(200, reply);
            fetch(ID, 1_000L);
            assertEquals(0, savedSpecs().length());
        }
    }

    @Test
    public void savedStoryboardsAreLimitedAndReplaceDamagedFile() throws Exception {
        StreamUtils.writeText(FeedThumbnailStoryboard.getSpecCacheFile(), "damaged");
        answer(200, playerReply(ID, "OK", 213, SAMPLE_SPEC));
        fetch(ID, 2_000L);
        // A request that started earlier can end later.
        answer(200, playerReply(OTHER_ID, "OK", 213, SAMPLE_SPEC));
        fetch(OTHER_ID, 1_000L);
        fetch(OTHER_ID, 1_500L);
        assertEquals(2, savedSpecs().length());

        for (int i = 0; i < 15; i++) {
            String videoId = "abcdefghij" + (char) ('A' + i);
            answer(200, playerReply(videoId, "OK", 213, SAMPLE_SPEC));
            fetch(videoId, 3_000L);
        }
        assertEquals(16, savedSpecs().length());
        assertEquals("first saved video is removed", OTHER_ID, savedSpecs().getJSONObject(15).getString("id"));

        answer(200, playerReply(ID, "OK", 213, SAMPLE_SPEC));
        fetch(ID, 3_000L + FeedThumbnailStoryboard.SPEC_TTL_MS);
        assertEquals("expired are removed", 1, savedSpecs().length());
    }

    @Test
    public void incognitoDoesNotReadOrSaveStoryboards() throws Exception {
        String reply = playerReply(ID, "OK", 213, SAMPLE_SPEC);
        final boolean previousIncognito = AuthUtils.isIncognito();
        try {
            // Also if incognito is turned on or off while the request runs.
            for (boolean incognitoAtStart : new boolean[]{true, false}) {
                AuthUtils.setIncognitoStatus(incognitoAtStart);
                Requester.setConnectionProvider(url -> {
                    AuthUtils.setIncognitoStatus(!incognitoAtStart);
                    return new FakeHttpConnection(url, 200, reply);
                });
                assertEquals(108, fetch(ID, 1_000L).level().frameCount());
                AuthUtils.setIncognitoStatus(false);
                assertEquals(0, savedSpecs().length());
            }

            answer(200, reply);
            fetch(ID, 1_000L);
            assertEquals(1, savedSpecs().length());
            AuthUtils.setIncognitoStatus(true);
            answer(200, LOGIN_REQUIRED);
            assertTrue(fetch(ID, 2_000L).hasOnlyStills());
        } finally {
            AuthUtils.setIncognitoStatus(previousIncognito);
        }
    }

    @Test
    public void videoWithoutStoryboardStillParsesDurationAndCachesGracefully() throws Exception {
        JSONObject noStoryboardResponse = new JSONObject()
                .put("videoDetails", new JSONObject().put("videoId", "jNQXAC9IVRw").put("lengthSeconds", "19"));
        SpecResult parsed = FeedThumbnailStoryboard.parsePlayerStoryboardResponse(noStoryboardResponse, 5_000L);
        assertFalse(parsed.hasStoryboard());
        assertEquals(19, parsed.durationSeconds());

        assertTrue(FeedThumbnailStoryboard.beginSpecFetch("jNQXAC9IVRw", 5_000L));
        assertFalse("duplicate in-flight fetch blocked", FeedThumbnailStoryboard.beginSpecFetch("jNQXAC9IVRw", 5_001L));
        FeedThumbnailStoryboard.finishSpecFetch("jNQXAC9IVRw", parsed, 5_010L);

        SpecResult cached = FeedThumbnailStoryboard.getCachedSpec("jNQXAC9IVRw", 10_000L);
        assertNotNull(cached);
        assertFalse(cached.hasStoryboard());
        assertEquals(19, cached.durationSeconds());
        assertNotNull(FeedThumbnailStoryboard.getCachedSpec("jNQXAC9IVRw", 304_999L));
        assertNull(FeedThumbnailStoryboard.getCachedSpec("jNQXAC9IVRw", 305_000L));
    }

    @Test
    public void transientFailureAppliesCooldownAndByteBoundedSheetCacheEvictsOldest() {
        assertTrue(FeedThumbnailStoryboard.beginSpecFetch("UF8uR6Z6KLc", 1_000L));
        FeedThumbnailStoryboard.finishSpecFetch("UF8uR6Z6KLc", null, 1_100L);

        assertFalse("in cooldown after failure",
                FeedThumbnailStoryboard.beginSpecFetch("UF8uR6Z6KLc", 1_100L + FeedThumbnailStoryboard.SPEC_FAILURE_COOLDOWN_MS - 1));
        assertTrue("retries allowed once cooldown expires",
                FeedThumbnailStoryboard.beginSpecFetch("UF8uR6Z6KLc", 1_100L + FeedThumbnailStoryboard.SPEC_FAILURE_COOLDOWN_MS));

        byte[] sheet800kA = new byte[800 * 1024];
        sheet800kA[0] = 1;
        byte[] sheet800kB = new byte[800 * 1024];
        sheet800kB[0] = 2;
        byte[] sheet800kC = new byte[800 * 1024];
        sheet800kC[0] = 3;

        String urlA = "https://i.ytimg.com/sb/a/M0.webp";
        String urlB = "https://i.ytimg.com/sb/b/M0.webp";
        String urlC = "https://i.ytimg.com/sb/c/M0.webp";

        FeedThumbnailStoryboard.finishSheetFetch(urlA, sheet800kA, 2_000L);
        FeedThumbnailStoryboard.finishSheetFetch(urlB, sheet800kB, 2_001L);
        assertEquals(1600 * 1024, FeedThumbnailStoryboard.getCachedSheetBytesForTesting());

        // Touch A so B becomes eldest, then insert C (total would be 2.4 MB > 2 MB cap -> B evicted).
        assertArrayEquals(sheet800kA, FeedThumbnailStoryboard.getCachedSheet(urlA));
        FeedThumbnailStoryboard.finishSheetFetch(urlC, sheet800kC, 2_002L);

        assertTrue(FeedThumbnailStoryboard.getCachedSheetBytesForTesting() <= FeedThumbnailStoryboard.MAX_CACHED_SHEET_BYTES);
        assertNotNull(FeedThumbnailStoryboard.getCachedSheet(urlA));
        assertNull("eldest sheet evicted to honor 2 MB cap", FeedThumbnailStoryboard.getCachedSheet(urlB));
        assertNotNull(FeedThumbnailStoryboard.getCachedSheet(urlC));
    }

    @Test
    public void twoStageGestureAllowsMicroDriftAndThumbArcWhileSeparatingVerticalScroll() {
        final float slop = 24f;

        // Before 220 ms arming: natural finger tremor (< touchSlop, even > touchSlop/2) stays pending!
        assertEquals(MoveDecision.WAIT,
                FeedThumbnailStoryboard.evaluateMove(false, 16f, 10f, 16f, 10f, slop, false));
        // Immediate swipe (>= touchSlop before 220 ms) disarms and passes straight to RecyclerView/ViewPager.
        assertEquals(MoveDecision.DISARM_PASS_THROUGH,
                FeedThumbnailStoryboard.evaluateMove(false, 25f, 2f, 25f, 2f, slop, false));
        assertEquals(MoveDecision.DISARM_PASS_THROUGH,
                FeedThumbnailStoryboard.evaluateMove(false, 2f, 24f, 2f, 24f, slop, false));
        // Underlying feed fling moving the card disarms immediately.
        assertEquals(MoveDecision.DISARM_PASS_THROUGH,
                FeedThumbnailStoryboard.evaluateMove(true, 0f, 0f, 0f, 0f, slop, true));

        // Armed (>= 220 ms): micro-drift < touchSlop waits (so 500 ms menu or 0:00 tap still work).
        assertEquals(MoveDecision.WAIT,
                FeedThumbnailStoryboard.evaluateMove(true, 18f, 12f, 18f, 12f, slop, false));
        // Armed + horizontal drag including natural thumb arc up to 45 degrees (|dx| >= |dy|) starts scrubbing!
        assertEquals(MoveDecision.START_SCRUB,
                FeedThumbnailStoryboard.evaluateMove(true, 36f, 15f, 36f, 15f, slop, false));
        assertEquals(MoveDecision.START_SCRUB,
                FeedThumbnailStoryboard.evaluateMove(true, 30f, 24f, 30f, 24f, slop, false));
        assertEquals(MoveDecision.START_SCRUB,
                FeedThumbnailStoryboard.evaluateMove(true, -30f, 28f, -30f, 28f, slop, false));
        // Armed + predominantly vertical drag (> 45 degrees, |dy| > |dx|) disarms so RecyclerView scrolls vertically.
        assertEquals(MoveDecision.DISARM_PASS_THROUGH,
                FeedThumbnailStoryboard.evaluateMove(true, 20f, 28f, 20f, 28f, slop, false));
        assertEquals(MoveDecision.DISARM_PASS_THROUGH,
                FeedThumbnailStoryboard.evaluateMove(true, 5f, 28f, 5f, 28f, slop, false));
    }

    @Test
    public void scrubFractionCancelZoneDurationParsingAndOpenTimestampBehaveDeterministically() {
        assertEquals(0f, FeedThumbnailStoryboard.computeScrubFraction(10f, 20f, 320f), 0.0001f);
        assertEquals(0.25f, FeedThumbnailStoryboard.computeScrubFraction(95f, 20f, 320f), 0.0001f);
        assertEquals(0.5f, FeedThumbnailStoryboard.computeScrubFraction(170f, 20f, 320f), 0.0001f);
        assertEquals(1f, FeedThumbnailStoryboard.computeScrubFraction(350f, 20f, 320f), 0.0001f);

        // Cancel zone: starting near bottom progress bar (downY=280 in [100, 300]) and drifting down 150px
        // (touchY=430, 130px below bottom < 192px=96dp@2x) does NOT freeze or cancel scrubbing!
        assertFalse(FeedThumbnailStoryboard.isInVerticalCancelZone(
                430f, 280f, 100, 300, 112, 192, 128, 176, false, 24));
        // Deliberate downward pull past bottom+96dp AND >= 88dp travel enters cancel zone.
        assertTrue(FeedThumbnailStoryboard.isInVerticalCancelZone(
                495f, 280f, 100, 300, 112, 192, 128, 176, false, 24));
        // Hysteresis keeps cancel active against minor finger jitter at 480, and exits once back at 465.
        assertTrue(FeedThumbnailStoryboard.isInVerticalCancelZone(
                480f, 280f, 100, 300, 112, 192, 128, 176, true, 24));
        assertFalse(FeedThumbnailStoryboard.isInVerticalCancelZone(
                465f, 280f, 100, 300, 112, 192, 128, 176, true, 24));
        // Deliberate upward pull past top-56dp AND >= 64dp travel enters cancel zone.
        assertTrue(FeedThumbnailStoryboard.isInVerticalCancelZone(
                -15f, 120f, 100, 300, 112, 192, 128, 176, false, 24));

        // Duration badge parsing & formatting.
        assertEquals(245, FeedThumbnailStoryboard.parseDurationSeconds("4:05"));
        assertEquals(1120, FeedThumbnailStoryboard.parseDurationSeconds("18:40"));
        assertEquals(3753, FeedThumbnailStoryboard.parseDurationSeconds("1:02:33"));
        assertEquals(222, FeedThumbnailStoryboard.parseDurationSeconds("\u266A 3:42"));
        assertEquals(0, FeedThumbnailStoryboard.parseDurationSeconds("LIVE"));
        assertEquals(0, FeedThumbnailStoryboard.parseDurationSeconds("4:75"));

        assertEquals("0:00", FeedThumbnailStoryboard.formatTimestamp(0));
        assertEquals("10:52", FeedThumbnailStoryboard.formatTimestamp(652));
        assertEquals("1:02:05", FeedThumbnailStoryboard.formatTimestamp(3725));

        // End-of-video open clamp prevents landing on end-screen / instant next-video autoplay.
        assertEquals(1119, FeedThumbnailStoryboard.computeOpenStartSeconds(1120, 1120));
        assertEquals(652, FeedThumbnailStoryboard.computeOpenStartSeconds(652, 1120));
        assertEquals(0, FeedThumbnailStoryboard.computeOpenStartSeconds(0, 1120));
    }

    @Test
    public void descriptionChaptersParseJapaneseAndEnglishFormatsAndRejectCasualTimestamps() {
        String jpDesc = """
                今回のレビュー目次：
                【00:00】オープニング
                ・02:15 - 外観と重さチェック
                (05:40) 実機ベンチマーク比較
                09:10 まとめ
                ※前回の動画 03:20 も参考にしてください
                15:00 動画長を超える無効な行
                """;
        List<Chapter> jp = FeedThumbnailStoryboard.parseChapters(jpDesc, 720);
        assertEquals(4, jp.size());
        assertEquals(new Chapter(0, "オープニング"), jp.get(0));
        assertEquals(new Chapter(135, "外観と重さチェック"), jp.get(1));
        assertEquals(new Chapter(340, "実機ベンチマーク比較"), jp.get(2));
        assertEquals(new Chapter(550, "まとめ"), jp.get(3));

        assertEquals(0, FeedThumbnailStoryboard.findChapterIndex(jp, 0));
        assertEquals(0, FeedThumbnailStoryboard.findChapterIndex(jp, 134));
        assertEquals(1, FeedThumbnailStoryboard.findChapterIndex(jp, 135));
        assertEquals(2, FeedThumbnailStoryboard.findChapterIndex(jp, 400));
        assertEquals(3, FeedThumbnailStoryboard.findChapterIndex(jp, 700));

        String trailingDesc = """
                Intro [0:00]
                Camera test (01:30)
                Final verdict - 04:45
                """;
        List<Chapter> trailing = FeedThumbnailStoryboard.parseChapters(trailingDesc, 400);
        assertEquals(3, trailing.size());
        assertEquals(new Chapter(0, "Intro"), trailing.get(0));
        assertEquals(new Chapter(90, "Camera test"), trailing.get(1));
        assertEquals(new Chapter(285, "Final verdict"), trailing.get(2));

        // Descriptions without a 0:00 start or with only 1 timestamp must NOT produce chapters.
        assertTrue(FeedThumbnailStoryboard.parseChapters("See 1:20 and 3:45 for highlights", 600).isEmpty());
        assertTrue(FeedThumbnailStoryboard.parseChapters("0:00 Full video", 600).isEmpty());
        assertEquals(-1, FeedThumbnailStoryboard.findChapterIndex(List.of(), 50));
    }
}
