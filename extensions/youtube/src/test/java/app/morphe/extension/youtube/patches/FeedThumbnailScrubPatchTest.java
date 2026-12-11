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
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.shared.requests.Requester;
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

    @Before
    public void setUp() {
        FeedThumbnailStoryboard.clearCachesForTesting();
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

            ByteArrayOutputStream capturedBody = new ByteArrayOutputStream();
            String jsonReply = new JSONObject()
                    .put("playabilityStatus", new JSONObject().put("status", "OK"))
                    .put("videoDetails", new JSONObject()
                            .put("videoId", "dQw4w9WgXcQ")
                            .put("lengthSeconds", "213")
                            .put("title", "Test"))
                    .put("storyboards", new JSONObject()
                            .put("playerStoryboardSpecRenderer", new JSONObject().put("spec", SAMPLE_HIRES_L3_SPEC)))
                    .toString();

            HttpURLConnection mockConnection = new HttpURLConnection(new URL(FeedThumbnailStoryboard.PLAYER_STORYBOARD_URL)) {
                @Override public void connect() {}
                @Override public void disconnect() {}
                @Override public boolean usingProxy() { return false; }
                @Override public ByteArrayOutputStream getOutputStream() { return capturedBody; }
                @Override public int getResponseCode() { return HTTP_OK; }
                @Override public ByteArrayInputStream getInputStream() {
                    return new ByteArrayInputStream(jsonReply.getBytes(StandardCharsets.UTF_8));
                }
            };

            Requester.setConnectionProvider(url -> {
                assertEquals(FeedThumbnailStoryboard.PLAYER_STORYBOARD_URL, url.toString());
                return mockConnection;
            });

            SpecResult result = FeedThumbnailStoryboard.fetchSpecNetwork("dQw4w9WgXcQ", 1_000L);
            assertFalse(mockConnection.getInstanceFollowRedirects());
            assertNull(mockConnection.getRequestProperty("Authorization"));
            assertNull(mockConnection.getRequestProperty("X-Goog-Visitor-Id"));
            assertNull(mockConnection.getRequestProperty("X-Goog-PageId"));

            JSONObject sent = new JSONObject(new String(capturedBody.toByteArray(), StandardCharsets.UTF_8));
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
            AtomicInteger callCount = new AtomicInteger();
            ByteArrayOutputStream fallbackBody = new ByteArrayOutputStream();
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
                final int call = callCount.incrementAndGet();
                String reply = call == 1 ? unplayableReply : androidReply;
                return new HttpURLConnection(url) {
                    @Override public void connect() {}
                    @Override public void disconnect() {}
                    @Override public boolean usingProxy() { return false; }
                    @Override public ByteArrayOutputStream getOutputStream() {
                        return call == 2 ? fallbackBody : new ByteArrayOutputStream();
                    }
                    @Override public int getResponseCode() { return HTTP_OK; }
                    @Override public ByteArrayInputStream getInputStream() {
                        return new ByteArrayInputStream(reply.getBytes(StandardCharsets.UTF_8));
                    }
                };
            });

            SpecResult fallbackResult = FeedThumbnailStoryboard.fetchSpecNetwork("dQw4w9WgXcQ", 2_000L);
            assertEquals(2, callCount.get());
            JSONObject androidSent = new JSONObject(new String(fallbackBody.toByteArray(), StandardCharsets.UTF_8));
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

        // Release behavior respects the "Scrubbing opens video" setting and cancel zone.
        assertTrue(FeedThumbnailStoryboard.shouldOpenVideoOnRelease(true, true, false));
        assertFalse(FeedThumbnailStoryboard.shouldOpenVideoOnRelease(true, true, true));
        assertFalse(FeedThumbnailStoryboard.shouldOpenVideoOnRelease(true, false, false));
        assertFalse(FeedThumbnailStoryboard.shouldOpenVideoOnRelease(false, true, false));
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
