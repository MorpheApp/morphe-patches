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

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.security.cert.Certificate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;

import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.shared.requests.FakeHttpConnection;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.youtube.patches.FeedThumbnailStoryboard.Chapter;
import app.morphe.extension.youtube.patches.FeedThumbnailStoryboard.FrameLocation;
import app.morphe.extension.youtube.patches.FeedThumbnailStoryboard.MoveDecision;
import app.morphe.extension.youtube.patches.FeedThumbnailStoryboard.SpecResult;
import app.morphe.extension.youtube.patches.FeedThumbnailStoryboard.StoryboardLevel;
import app.morphe.extension.youtube.patches.FeedThumbnailStoryboard.StoryboardSocketFactory;

public class FeedThumbnailScrubPatchTest {

    private static final String SAMPLE_SPEC =
            "https://i.ytimg.com/sb/dQw4w9WgXcQ/storyboard3_L$L/$N.jpg?sqp=-oaymwENSDfyq4qpAwVwAcABBqLzl_8DBgi6kZ2uBg=="
                    + "|48#27#100#10#10#0#default#rs$AOn4CLA111"
                    + "|80#45#108#10#10#2000#M$M#rs$AOn4CLB222"
                    + "|160#90#108#5#5#2000#M$M#rs$AOn4CLC333";

    private static final String SAMPLE_HIRES_L3_SPEC = SAMPLE_SPEC
            + "|320#180#108#3#3#2000#M$M#rs$AOn4CLD444";

    @Rule
    public final TemporaryFolder cache = new TemporaryFolder();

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

            SpecResult result = FeedThumbnailStoryboard.fetchSpecNetwork("dQw4w9WgXcQ", 1_000L);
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

            SpecResult fallbackResult = FeedThumbnailStoryboard.fetchSpecNetwork("dQw4w9WgXcQ", 2_000L);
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

    @Test
    public void storyboardAddressMustBelongToTheSameDirectDestination() throws Exception {
        InetAddress v6 = InetAddress.getByName("2001:db8::1");
        InetAddress v4 = InetAddress.getByName("192.0.2.1");
        InetAddress second = InetAddress.getByName("192.0.2.2");
        InetAddress[] dualStack = {v4, v6, second};
        assertEquals(v4, StoryboardSocketFactory.alternate(v6, dualStack));
        assertNull(StoryboardSocketFactory.alternate(v6, new InetAddress[]{v6}));
        assertNull(StoryboardSocketFactory.alternate(InetAddress.getByName("2001:db8::2"), dualStack));
        assertTrue(FeedThumbnailStoryboard.isDirect(null));
        assertFalse(FeedThumbnailStoryboard.isDirect(selector(
                List.of(new Proxy(Proxy.Type.HTTP, new InetSocketAddress(v4, 8080)), Proxy.NO_PROXY))));
    }

    private static ProxySelector selector(List<Proxy> proxies) {
        return new ProxySelector() {
            @Override public List<Proxy> select(URI uri) {
                assertEquals(FeedThumbnailStoryboard.PLAYER_STORYBOARD_URL, uri.toString());
                return proxies;
            }

            @Override public void connectFailed(URI uri, SocketAddress address, IOException failure) {
                throw new AssertionError(failure);
            }
        };
    }

    private static final class TestHttpsConnection extends HttpsURLConnection {
        private final boolean proxied;

        TestHttpsConnection(URL url, boolean proxied) {
            super(url);
            this.proxied = proxied;
        }

        @Override public boolean usingProxy() { return proxied; }
        @Override public void connect() {}
        @Override public void disconnect() {}
        @Override public String getCipherSuite() { return null; }
        @Override public Certificate[] getLocalCertificates() { return null; }
        @Override public Certificate[] getServerCertificates() { return null; }
        @Override public int getResponseCode() { return 200; }
        @Override public OutputStream getOutputStream() { return new ByteArrayOutputStream(); }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(new byte[]{'{', '}'}); }
    }

    @Test
    public void bothDirectClientsPreferIpv4WithoutChangingProxies() throws Exception {
        ProxySelector previous = ProxySelector.getDefault();
        SSLSocketFactory normal = HttpsURLConnection.getDefaultSSLSocketFactory();
        List<TestHttpsConnection> connections = new ArrayList<>();
        Requester.setConnectionProvider(url -> {
            TestHttpsConnection connection = new TestHttpsConnection(url, connections.size() == 4 || connections.size() == 5);
            connections.add(connection);
            return connection;
        });
        try {
            ProxySelector.setDefault(selector(List.of(Proxy.NO_PROXY)));
            FeedThumbnailStoryboard.fetchSpecNetwork("aqz-KE-bpKQ", 1000L);
            FeedThumbnailStoryboard.fetchSpecNetwork("YE7VzlLtp-4", 2000L);
            FeedThumbnailStoryboard.fetchSpecNetwork("aqz-KE-bpKQ", 3000L);
            ProxySelector.setDefault(selector(List.of(new Proxy(Proxy.Type.HTTP,
                    InetSocketAddress.createUnresolved("proxy.invalid", 8080)))));
            FeedThumbnailStoryboard.fetchSpecNetwork("aqz-KE-bpKQ", 4000L);
        } finally {
            ProxySelector.setDefault(previous);
        }
        // Empty WEB responses also exercise the ANDROID transport.
        assertEquals(8, connections.size());
        SSLSocketFactory first = connections.get(0).getSSLSocketFactory();
        SSLSocketFactory second = connections.get(2).getSSLSocketFactory();
        assertTrue(first instanceof StoryboardSocketFactory);
        assertEquals(first, second);
        assertEquals(first.hashCode(), second.hashCode());
        assertFalse(first.equals(normal));
        SSLContext separate = SSLContext.getInstance("TLS");
        separate.init(null, null, null);
        assertFalse(first.equals(new StoryboardSocketFactory(separate.getSocketFactory())));
        assertEquals(first, connections.get(1).getSSLSocketFactory());
        assertEquals(first, connections.get(3).getSSLSocketFactory());
        for (int i : new int[]{4, 5, 6, 7}) {
            assertTrue(normal == connections.get(i).getSSLSocketFactory());
        }
    }

    @Test
    public void directDualStackConnectionSwitchesToIpv4BeforeTls() throws Exception {
        InetAddress loopback6 = InetAddress.getByName("::1");
        InetAddress loopback4 = InetAddress.getByName("127.0.0.1");
        StoryboardSocketFactory factory = new StoryboardSocketFactory(
                (SSLSocketFactory) SSLSocketFactory.getDefault()) {
            @Override InetAddress[] resolve(String host) {
                assertEquals("dual.invalid", host);
                return new InetAddress[]{loopback6, loopback4};
            }
        };
        try (ServerSocket listener = new ServerSocket(0, 1, loopback4);
             Socket initial = new Socket() {
                 @Override public InetAddress getInetAddress() { return loopback6; }
                 @Override public int getPort() { return listener.getLocalPort(); }
             }) {
            initial.setSoTimeout(3456);
            try (Socket tls = factory.createSocket(initial, "dual.invalid", listener.getLocalPort(), true)) {
                assertTrue(initial.isClosed());
                assertEquals(loopback4, tls.getInetAddress());
                assertEquals(listener.getLocalPort(), tls.getPort());
                assertEquals(3456, tls.getSoTimeout());
            }
        }

        // Bind without listening to force connection refusal. Use a connected
        // loopback socket as the original transport even on IPv4-only CI.
        try (Socket refused = new Socket();
             ServerSocket listener = new ServerSocket(0, 1, loopback4);
             Socket initial = new Socket(loopback4, listener.getLocalPort()) {
                 @Override public InetAddress getInetAddress() { return loopback6; }
                 @Override public int getPort() { return refused.getLocalPort(); }
             }) {
            refused.bind(new InetSocketAddress(loopback4, 0));
            initial.setSoTimeout(4567);
            try (Socket tls = factory.createSocket(initial, "dual.invalid", refused.getLocalPort(), true)) {
                assertFalse(initial.isClosed());
                assertEquals(initial.getLocalPort(), tls.getLocalPort());
                assertEquals(4567, tls.getSoTimeout());
            }
            assertTrue(initial.isClosed());
        }
    }

    @Test
    public void fiveSecondFramesChangeWithinEachThirdAndAcrossSheets() {
        StoryboardLevel level = FeedThumbnailStoryboard.parseSpec(
                "https://i.ytimg.com/sb/aqz-KE-bpKQ/storyboard3_L$L/$N.jpg|320#180#128#3#3#5000#M$M#sig");
        assertNotNull(level);
        assertFalse(level.isSampled());
        for (int i = 0; i < 128; i++) {
            FrameLocation frame = level.frameAt(i * 5000L, 635_000L);
            assertEquals(i, frame.frameIndex());
            assertEquals(i / 9, frame.sheetIndex());
            assertEquals(i % 3, frame.column());
            assertEquals(i % 9 / 3, frame.row());
        }
        assertEquals(8, level.frameAt(44_999L, 635_000L).frameIndex());
        assertEquals(9, level.frameAt(45_000L, 635_000L).frameIndex());
    }

    @Test
    public void webDurationAloneDoesNotPreventFirstAndroidPreview() throws Exception {
        String web = storyboardReply(ID, "").replace("213", "214");
        String android = storyboardReply(ID, SAMPLE_SPEC);
        AtomicInteger calls = new AtomicInteger();
        Requester.setConnectionProvider(url -> new FakeHttpConnection(url, 200,
                calls.getAndIncrement() == 0 ? web : android));
        SpecResult result = FeedThumbnailStoryboard.fetchSpecNetwork(ID, 1000L);
        assertEquals(2, calls.get());
        assertEquals(108, result.level().frameCount());

        calls.set(0);
        Requester.setConnectionProvider(url -> new FakeHttpConnection(url, 200,
                calls.getAndIncrement() == 0 ? web : LOGIN));
        assertEquals(214, FeedThumbnailStoryboard.fetchSpecNetwork(ID, 2000L).durationSeconds());
        assertEquals(2, calls.get());
        calls.set(0);
        Requester.setConnectionProvider(url -> new FakeHttpConnection(url,
                calls.getAndIncrement() == 0 ? 200 : 503, web));
        assertEquals(214, FeedThumbnailStoryboard.fetchSpecNetwork(ID, 3000L).durationSeconds());

        calls.set(0);
        Requester.setConnectionProvider(url -> new FakeHttpConnection(url, 200,
                calls.getAndIncrement() == 0 ? web.replace("\"OK\"", "\"UNPLAYABLE\"") : LOGIN));
        assertEquals(0, FeedThumbnailStoryboard.fetchSpecNetwork(ID, 4000L).durationSeconds());
    }

    @Test
    public void zeroWebDurationDoesNotMaskAndroidDurationOrFailure() throws Exception {
        String android = storyboardReply(ID, "");
        String web = android.replace("213", "0");
        AtomicInteger calls = new AtomicInteger();
        Requester.setConnectionProvider(url -> new FakeHttpConnection(url, 200,
                calls.getAndIncrement() == 0 ? web : android));
        assertEquals(213, FeedThumbnailStoryboard.fetchSpecNetwork(ID, 1000).durationSeconds());

        calls.set(0);
        Requester.setConnectionProvider(url -> new FakeHttpConnection(url,
                calls.getAndIncrement() == 0 ? 200 : 503, web));
        assertThrows(IOException.class, () -> FeedThumbnailStoryboard.fetchSpecNetwork(ID, 2000));
    }

    @Test
    public void malformedResponsePreservesUsableDataFromOtherClient() throws Exception {
        String android = storyboardReply(ID, SAMPLE_SPEC);
        AtomicInteger calls = new AtomicInteger();
        Requester.setConnectionProvider(url -> new FakeHttpConnection(url, 200,
                calls.getAndIncrement() == 0 ? "{" : android));
        assertEquals(108, FeedThumbnailStoryboard.fetchSpecNetwork(ID, 1000).level().frameCount());

        String web = storyboardReply(ID, "").replace("213", "214");
        calls.set(0);
        Requester.setConnectionProvider(url -> new FakeHttpConnection(url, 200,
                calls.getAndIncrement() == 0 ? web : "{"));
        assertEquals(214, FeedThumbnailStoryboard.fetchSpecNetwork(ID, 2000).durationSeconds());
    }

    @Test
    public void newHoldCanInheritPendingFetchButNotAnEarlierHoldsRetry() {
        assertTrue(FeedThumbnailScrubPatch.acceptsSpec(ID, ID, true));
        assertFalse(FeedThumbnailScrubPatch.acceptsSpec(ID, ID, false));
        assertFalse(FeedThumbnailScrubPatch.acceptsSpec(ID, "anotherVideo", true));
        assertFalse(FeedThumbnailScrubPatch.acceptsSpec(ID, null, false));
        assertFalse(FeedThumbnailScrubPatch.canRefresh(1, 3, false));
        assertTrue(FeedThumbnailScrubPatch.canRefresh(3, 3, false));
        assertFalse(FeedThumbnailScrubPatch.canRefresh(3, 3, true));
    }

    @Test
    public void firstHoldCanUpgradeStillsWithOneMoreAnonymousRequest() throws Exception {
        File dir = cache.getRoot();
        AtomicInteger calls = new AtomicInteger();
        String details = storyboardReply(ID, SAMPLE_HIRES_L3_SPEC);
        Requester.setConnectionProvider(url -> {
            assertEquals(FeedThumbnailStoryboard.PLAYER_STORYBOARD_URL, url.toString());
            return new FakeHttpConnection(url, 200, calls.incrementAndGet() <= 2 ? LOGIN : details);
        });
        SpecResult initial = FeedThumbnailStoryboard.fetchSpecNetwork(ID, 1000, dir, 0);
        assertTrue(initial.level().isSampled());
        assertTrue(initial.shouldRefresh(null));
        assertFalse(initial.shouldRefresh(initial));
        assertFalse(new SpecResult(null, 0, List.of(), 1000).shouldRefresh(null));
        assertEquals(2, calls.get());
        assertEquals(0, dir.list().length);
        SpecResult upgraded = FeedThumbnailStoryboard.fetchSpecNetwork(ID, 2500, dir, 0, initial);
        assertEquals(3, calls.get());
        assertFalse(upgraded.shouldRefresh(null));
        assertEquals(108, upgraded.level().frameCount());
        assertEquals(2500, upgraded.fetchedAtMs());
        assertEquals(1, dir.list().length);
    }

    @Test
    public void failedRefreshKeepsStillsAndOriginalDeadlineWithoutAnotherAndroidRequest() throws Exception {
        Requester.setConnectionProvider(url -> new FakeHttpConnection(url, 200, LOGIN));
        SpecResult original = FeedThumbnailStoryboard.fetchSpecNetwork(ID, 1000);
        for (String response : List.of(LOGIN, "{", "{}",
                storyboardReply(ID, SAMPLE_SPEC).replace("\"OK\"", "\"UNPLAYABLE\""),
                storyboardReply(ID, "https://i.ytimg.com/sb/x/$N.jpg|160#90#3#3#1#1000#M$M#sig"))) {
            List<FakeHttpConnection> requests = new ArrayList<>();
            Requester.setConnectionProvider(url -> {
                FakeHttpConnection connection = new FakeHttpConnection(url, 200, response);
                requests.add(connection);
                return connection;
            });
            SpecResult result = FeedThumbnailStoryboard.fetchSpecNetwork(ID, 2500, cache.getRoot(), 0, original);
            assertTrue(result == original);
            assertEquals(1, requests.size());
            assertEquals("1", requests.get(0).getRequestProperty("X-YouTube-Client-Name"));
            assertNull(requests.get(0).getRequestProperty("Authorization"));
            assertNull(requests.get(0).getRequestProperty("Cookie"));
        }
        Requester.setConnectionProvider(url -> new FakeHttpConnection(url, 503, ""));
        assertEquals(original, FeedThumbnailStoryboard.fetchSpecNetwork(ID, 2500, null, 0, original));
        assertEquals(0, cache.getRoot().list().length);
    }

    @Test
    public void loginRequiredOnBothClientsUsesPublicStillsUntilRetry() throws Exception {
        String login = "{\"playabilityStatus\":{\"status\":\"LOGIN_REQUIRED\"}}";
        String id = "aqz-KE-bpKQ";
        AtomicInteger count = new AtomicInteger();
        Requester.setConnectionProvider(url -> {
            count.incrementAndGet();
            return new FakeHttpConnection(url, 200, login);
        });
        SpecResult result = FeedThumbnailStoryboard.fetchSpecNetwork(id, 1000L);
        assertEquals(2, count.get());
        StoryboardLevel level = result.level();
        assertNotNull(level);
        assertTrue(level.isSampled());
        assertEquals("≈ 4:43", FeedThumbnailStoryboard.formatScrubPosition(level, 283, 635));
        assertEquals("--:--", FeedThumbnailStoryboard.formatScrubPosition(level, 0, 0));
        assertEquals("0:00", FeedThumbnailStoryboard.formatScrubPosition(null, 0, 1));
        assertEquals("0:01", FeedThumbnailStoryboard.formatScrubPosition(
                FeedThumbnailStoryboard.parseSpec(SAMPLE_SPEC), 1, 213));
        assertEquals(320, level.frameWidth());
        assertEquals(180, level.frameHeight());
        assertEquals(-1, level.adjacentPrefetchSheetIndex(0));
        for (int i = 0; i < 3; i++) {
            FrameLocation frame = level.frameAt(500L * i, 1000L);
            assertEquals("https://i.ytimg.com/vi/" + id + "/mq" + (i + 1) + ".jpg", frame.sheetUrl());
            assertEquals(0, frame.column());
            assertEquals(0, frame.row());
        }
        FeedThumbnailStoryboard.finishSpecFetch(id, result, 1000L);
        long retry = 1000L + FeedThumbnailStoryboard.SPEC_FAILURE_COOLDOWN_MS;
        assertEquals(result, FeedThumbnailStoryboard.getCachedSpec(id, retry - 1));
        assertNull(FeedThumbnailStoryboard.getCachedSpec(id, retry));
        assertFalse(FeedThumbnailStoryboard.fetchSpecNetwork("../bad/path", retry).hasStoryboard());

        count.set(0);
        String withFrames = new JSONObject(login).put("storyboards", new JSONObject()
                .put("playerStoryboardSpecRenderer", new JSONObject().put("spec", SAMPLE_SPEC))).toString();
        Requester.setConnectionProvider(url -> new FakeHttpConnection(url, 200,
                count.getAndIncrement() == 0 ? login : withFrames));
        SpecResult full = FeedThumbnailStoryboard.fetchSpecNetwork(id, retry);
        assertEquals(2, count.get());
        assertEquals(FeedThumbnailStoryboard.parseSpec(SAMPLE_SPEC), full.level());
        // WEB now has frames. A second ANDROID request would discard that advantage.
        assertEquals(full, FeedThumbnailStoryboard.fetchSpecNetwork(id, retry));
        assertEquals(3, count.get());
        FeedThumbnailStoryboard.finishSpecFetch(id, full, retry);
        assertEquals(full, FeedThumbnailStoryboard.getCachedSpec(id, retry + 301_000L));

        count.set(0);
        Requester.setConnectionProvider(url -> new FakeHttpConnection(url, 200,
                count.getAndIncrement() == 0 ? login : "{}"));
        assertFalse(FeedThumbnailStoryboard.fetchSpecNetwork(id, retry).hasStoryboard());
        assertEquals(2, count.get());

        count.set(0);
        Requester.setConnectionProvider(url -> {
            if (count.getAndIncrement() == 0) {
                throw new IOException("WEB unavailable");
            }
            return new FakeHttpConnection(url, 200, login);
        });
        assertFalse(FeedThumbnailStoryboard.fetchSpecNetwork(id, retry).hasStoryboard());

        count.set(0);
        Requester.setConnectionProvider(url -> new FakeHttpConnection(url, 200,
                count.getAndIncrement() == 0 ? "{\"playabilityStatus\":{\"status\":\"OK\"}}" : login));
        assertFalse(FeedThumbnailStoryboard.fetchSpecNetwork(id, retry).hasStoryboard());
        assertEquals(2, count.get());
    }

    private static final String LOGIN = "{\"playabilityStatus\":{\"status\":\"LOGIN_REQUIRED\"}}";
    private static final String ID = "dQw4w9WgXcQ";

    private static String storyboardReply(String id, String spec) throws Exception {
        return new JSONObject().put("playabilityStatus", new JSONObject().put("status", "OK"))
                .put("videoDetails", new JSONObject().put("videoId", id).put("lengthSeconds", "213")
                        .put("shortDescription", "ignored description"))
                .put("storyboards", new JSONObject()
                        .put("playerStoryboardSpecRenderer", new JSONObject().put("spec", spec))).toString();
    }

    @Test
    public void reopensPublicStoryboardAfterRestartOnlyWhileSheetIsAvailable() throws Exception {
        File dir = cache.getRoot();
        String reply = storyboardReply(ID, SAMPLE_SPEC);
        Requester.setConnectionProvider(url -> new FakeHttpConnection(url, 200, reply));
        SpecResult original = FeedThumbnailStoryboard.fetchSpecNetwork(ID, 1000, dir, 0);
        assertEquals(108, original.level().frameCount());
        File file = new File(dir, "feed_storyboards.json");
        String saved = Files.readString(file.toPath());
        assertFalse(saved.contains("ignored description"));
        // Exactly the size limit is still readable.
        Files.writeString(file.toPath(), saved + " ".repeat(256 * 1024 - saved.length()));
        FeedThumbnailStoryboard.clearCachesForTesting();

        String selected = original.level().buildSheetUrl(2);
        AtomicInteger sheetStatus = new AtomicInteger(200);
        Requester.setConnectionProvider(url -> {
            if (url.toString().equals(FeedThumbnailStoryboard.PLAYER_STORYBOARD_URL)) {
                return new FakeHttpConnection(url, 200, LOGIN);
            }
            assertEquals(selected, url.toString());
            return new FakeHttpConnection(url, sheetStatus.get(), new byte[]{1, 2, 3});
        });
        long expires = 1000 + FeedThumbnailStoryboard.SPEC_TTL_MS;
        SpecResult restored = FeedThumbnailStoryboard.fetchSpecNetwork(ID, expires - 1, dir, 0.5f);
        assertEquals(original, restored);
        assertArrayEquals(new byte[]{1, 2, 3}, FeedThumbnailStoryboard.getCachedSheet(selected));
        FeedThumbnailStoryboard.finishSpecFetch(ID, restored, expires - 1);
        assertEquals(restored, FeedThumbnailStoryboard.getCachedSpec(ID, expires - 1));
        assertNull(FeedThumbnailStoryboard.getCachedSpec(ID, expires));
        FeedThumbnailStoryboard.finishSpecFetch(ID, original, 1000);
        assertNull(FeedThumbnailStoryboard.getCachedSpec(ID, 999));
        Files.writeString(file.toPath(), " ", java.nio.file.StandardOpenOption.APPEND);
        assertTrue(FeedThumbnailStoryboard.fetchSpecNetwork(ID, 2000, dir, 0.5f).level().isSampled());
        Files.writeString(file.toPath(), saved);
        assertTrue(FeedThumbnailStoryboard.fetchSpecNetwork(ID, expires, dir, 0.5f).level().isSampled());
        assertTrue(FeedThumbnailStoryboard.fetchSpecNetwork(ID, 999, dir, 0.5f).level().isSampled());
        assertTrue(FeedThumbnailStoryboard.fetchSpecNetwork("aqz-KE-bpKQ", 2000, dir, 0.5f).level().isSampled());

        FeedThumbnailStoryboard.clearCachesForTesting();
        JSONArray sparse = new JSONArray(saved);
        sparse.getJSONObject(0).put("spec", "https://i.ytimg.com/sb/x/$N.jpg|160#90#3#3#1#1000#M$M#sig");
        Files.writeString(file.toPath(), sparse.toString());
        assertTrue(FeedThumbnailStoryboard.fetchSpecNetwork(ID, 2000, dir, 0.5f).level().isSampled());
        Files.writeString(file.toPath(), saved);
        sheetStatus.set(403);
        assertTrue(FeedThumbnailStoryboard.fetchSpecNetwork(ID, 2000, dir, 0.5f).level().isSampled());
        assertNull(FeedThumbnailStoryboard.getCachedSheet(selected));
    }

    @Test
    public void doNotRememberMismatchedOrSparseResponses() throws Exception {
        File dir = cache.getRoot();
        for (String reply : List.of(storyboardReply("aqz-KE-bpKQ", SAMPLE_SPEC),
                storyboardReply(ID, "https://i.ytimg.com/sb/x/$N.jpg|160#90#3#3#1#1000#M$M#sig"),
                storyboardReply(ID, SAMPLE_SPEC).replace("213", "0"),
                storyboardReply(ID, SAMPLE_SPEC).replace("\"OK\"", "\"UNPLAYABLE\""),
                storyboardReply(ID, ""))) {
            Requester.setConnectionProvider(url -> new FakeHttpConnection(url, 200, reply));
            FeedThumbnailStoryboard.fetchSpecNetwork(ID, 1000, dir, 0);
            assertFalse(new File(dir, "feed_storyboards.json").exists());
            AtomicInteger calls = new AtomicInteger();
            Requester.setConnectionProvider(url -> new FakeHttpConnection(url, 200,
                    calls.getAndIncrement() == 0 ? LOGIN : reply));
            FeedThumbnailStoryboard.fetchSpecNetwork(ID, 1000, dir, 0);
            assertFalse(new File(dir, "feed_storyboards.json").exists());
        }
    }

    @Test
    public void outOfOrderResponsesKeepBothVideosUntilExpiryWithoutDuplicates() throws Exception {
        File dir = cache.getRoot();
        File file = new File(dir, "feed_storyboards.json");
        String other = "aqz-KE-bpKQ";
        String later = storyboardReply(ID, SAMPLE_SPEC);
        String earlier = storyboardReply(other, SAMPLE_SPEC.replace(ID, other));
        Requester.setConnectionProvider(url -> new FakeHttpConnection(url, 200, later));
        SpecResult expected = FeedThumbnailStoryboard.fetchSpecNetwork(ID, 2000, dir, 0);
        Requester.setConnectionProvider(url -> new FakeHttpConnection(url, 200, earlier));
        FeedThumbnailStoryboard.fetchSpecNetwork(other, 1000, dir, 0);
        FeedThumbnailStoryboard.fetchSpecNetwork(other, 1500, dir, 0);
        assertEquals(2, new JSONArray(Files.readString(file.toPath())).length());

        Requester.setConnectionProvider(url -> {
            if (url.toString().equals(FeedThumbnailStoryboard.PLAYER_STORYBOARD_URL)) {
                return new FakeHttpConnection(url, 200, LOGIN);
            }
            assertEquals(expected.level().buildSheetUrl(0), url.toString());
            return new FakeHttpConnection(url, 200, new byte[]{1, 2, 3});
        });
        assertEquals(expected, FeedThumbnailStoryboard.fetchSpecNetwork(ID, 3000, dir, 0));
        Requester.setConnectionProvider(url -> new FakeHttpConnection(url, 200, earlier));
        FeedThumbnailStoryboard.fetchSpecNetwork(other, 2000 + FeedThumbnailStoryboard.SPEC_TTL_MS, dir, 0);
        JSONArray remaining = new JSONArray(Files.readString(file.toPath()));
        assertEquals(1, remaining.length());
        assertEquals(other, remaining.getJSONObject(0).getString("id"));
    }

    @Test
    public void androidRecoveryIsBoundedAndIncognitoDoesNotReadOrWrite() throws Exception {
        File dir = cache.getRoot();
        File file = new File(dir, "feed_storyboards.json");
        Files.writeString(file.toPath(), "broken");
        String reply = storyboardReply(ID, SAMPLE_SPEC);
        AtomicInteger calls = new AtomicInteger();
        boolean previous = AuthUtils.isIncognito();
        try {
            AuthUtils.setIncognitoStatus(true);
            // A request that started in incognito must stay private even if the user switches back.
            Requester.setConnectionProvider(url -> {
                AuthUtils.setIncognitoStatus(false);
                return new FakeHttpConnection(url, 200, reply);
            });
            assertEquals(108, FeedThumbnailStoryboard.fetchSpecNetwork(ID, 1000, dir, 0).level().frameCount());
            assertEquals("broken", Files.readString(file.toPath()));
            Requester.setConnectionProvider(url -> {
                AuthUtils.setIncognitoStatus(true);
                return new FakeHttpConnection(url, 200, reply);
            });
            FeedThumbnailStoryboard.fetchSpecNetwork(ID, 1000, dir, 0);
            assertEquals("broken", Files.readString(file.toPath()));
            AuthUtils.setIncognitoStatus(false);
            Requester.setConnectionProvider(url -> new FakeHttpConnection(url, 200,
                    calls.getAndIncrement() == 0 ? LOGIN : reply));
            FeedThumbnailStoryboard.fetchSpecNetwork(ID, 1000, dir, 0);
            Requester.setConnectionProvider(url -> {
                assertEquals(FeedThumbnailStoryboard.PLAYER_STORYBOARD_URL, url.toString());
                AuthUtils.setIncognitoStatus(true);
                return new FakeHttpConnection(url, 200, LOGIN);
            });
            assertTrue(FeedThumbnailStoryboard.fetchSpecNetwork(ID, 1000, dir, 0).level().isSampled());
            assertTrue(FeedThumbnailStoryboard.fetchSpecNetwork(ID, 1000, dir, 0).level().isSampled());
            AuthUtils.setIncognitoStatus(false);
            Requester.setConnectionProvider(url -> {
                if (url.toString().equals(FeedThumbnailStoryboard.PLAYER_STORYBOARD_URL)) {
                    return new FakeHttpConnection(url, 200, LOGIN);
                }
                assertEquals(FeedThumbnailStoryboard.parseSpec(SAMPLE_SPEC).buildSheetUrl(0), url.toString());
                return new FakeHttpConnection(url, 200, new byte[]{1, 2, 3});
            });
            assertEquals(108, FeedThumbnailStoryboard.fetchSpecNetwork(ID, 1000, dir, 0).level().frameCount());

            for (int i = 0; i < 16; i++) {
                String id = "abcdefghij" + (char) ('A' + i);
                String data = storyboardReply(id, SAMPLE_SPEC.replace(ID, id));
                Requester.setConnectionProvider(url -> new FakeHttpConnection(url, 200, data));
                FeedThumbnailStoryboard.fetchSpecNetwork(id, 2000, dir, 0);
            }
            JSONArray saved = new JSONArray(Files.readString(file.toPath()));
            assertEquals(16, saved.length());
            assertFalse(saved.toString().contains(ID));
        } finally {
            AuthUtils.setIncognitoStatus(previous);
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
        assertNotNull(FeedThumbnailStoryboard.getCachedSpec("jNQXAC9IVRw", 305_000L));
        assertNull(FeedThumbnailStoryboard.getCachedSpec("jNQXAC9IVRw", 305_001L));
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
