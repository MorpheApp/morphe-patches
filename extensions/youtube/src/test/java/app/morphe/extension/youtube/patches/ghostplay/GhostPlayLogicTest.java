/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5197
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.ghostplay;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.google.protobuf.ByteString;

import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.AddToPlaylistButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ButtonViewModelHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.CompactChannelBarModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.CompactChannelBarViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.CompactChannelBarViewModelHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ComponentType;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.DislikeButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.Element;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementType;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.InnertubeCommand;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.InnertubeCommandHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LikeButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupViewModelHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.PanelLoadingStrategy;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.QuickActionButton;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.QuickActionsModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ReelActionBar;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ReelActionBarItem;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ReelActionBarViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ReelChannelBarViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ReelMetapanel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ReelMetapanelItem;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ReelMetapanelViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ReelPlayerOverlayViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.SheetRequestTemplate;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ShowSheetCommand;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.SignInEndpoint;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.SubscribeButtonContent;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.SubscribeButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.SubscribeButtonViewModelHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.TemplateConfig;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ToggleButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ToggleButtonViewModelHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.UriTemplateConfig;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarData;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarDataHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarItem;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarItemContent;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarLikeDislike;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.WatchEndpoint;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

public class GhostPlayLogicTest {

    @Before
    public void setUp() {
        GhostPlayPatch.resetForTests();
    }

    private static byte[] lengthDelimitedField(int fieldNumber, byte[] value) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeVarint(out, (fieldNumber << 3) | 2);
        writeVarint(out, value.length);
        out.write(value);
        return out.toByteArray();
    }

    private static void writeVarint(ByteArrayOutputStream out, int value) {
        int v = value;
        while ((v & ~0x7F) != 0) {
            out.write((v & 0x7F) | 0x80);
            v >>>= 7;
        }
        out.write(v);
    }

    private static byte[] varintField(int fieldNumber, int value) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeVarint(out, (fieldNumber << 3));
        writeVarint(out, value);
        return out.toByteArray();
    }

    private static String watchNextContinuationToken(String videoId, int type, boolean percentEncodePadding)
            throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(lengthDelimitedField(2, lengthDelimitedField(2, videoId.getBytes(StandardCharsets.UTF_8))));
        out.write(varintField(3, type));
        String encoded = Base64.getUrlEncoder().encodeToString(out.toByteArray());
        return percentEncodePadding ? encoded.replace("=", "%3D") : encoded;
    }

    private static byte[] continuationBody(String token) throws Exception {
        return lengthDelimitedField(8, token.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] gzip(byte[] raw) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
            gz.write(raw);
        }
        return out.toByteArray();
    }

    private static Map<String, String> sampleAuthHeaders() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("Authorization", "SAPISIDHASH secret");
        map.put("X-Goog-PageId", "1234567890");
        map.put("Cookie", "SID=abc; HSID=def");
        map.put("X-Goog-Visitor-Id", "real-visitor-id");
        map.put("Content-Type", "application/x-protobuf");
        return map;
    }

    @Test
    public void readsVideoIdFromDirectAndWrappedAndGzipProtobufBodies() throws Exception {
        byte[] directBody = lengthDelimitedField(2, "dQw4w9WgXcQ".getBytes(StandardCharsets.UTF_8));
        assertEquals("dQw4w9WgXcQ", GhostPlayPatch.readVideoIdFromBody(directBody, false));

        byte[] wrappedBody = lengthDelimitedField(2, directBody);
        assertEquals("dQw4w9WgXcQ", GhostPlayPatch.readVideoIdFromBody(wrappedBody, true));

        byte[] gzippedWrapped = gzip(wrappedBody);
        assertEquals("dQw4w9WgXcQ", GhostPlayPatch.readVideoIdFromBody(gzippedWrapped, true));
    }

    @Test
    public void stripsAuthHeadersOnlyForGhostTargetedVideoAndPreservesOriginalMap() throws Exception {
        GhostPlayPatch.addGhostVideoForTests("ghostVid123");
        assertTrue(GhostPlayPatch.containsGhostVideoForTests("ghostVid123"));
        GhostPlayPatch.unmarkGhostVideo("ghostVid123");
        assertFalse(GhostPlayPatch.containsGhostVideoForTests("ghostVid123"));
        GhostPlayPatch.addGhostVideoForTests("ghostVid123");

        Map<String, String> original = sampleAuthHeaders();
        byte[] ghostBody = lengthDelimitedField(2, "ghostVid123".getBytes(StandardCharsets.UTF_8));
        byte[] normalBody = lengthDelimitedField(2, "normalVid99".getBytes(StandardCharsets.UTF_8));

        Map<String, String> normalResult = GhostPlayPatch.processRequestHeaders(
                "https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false",
                original, normalBody, false, false, false, false, false);
        assertSame(original, normalResult);

        Map<String, String> ghostResult = GhostPlayPatch.processRequestHeaders(
                "https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false",
                original, ghostBody, false, false, false, false, false);
        assertNotSame(original, ghostResult);
        assertFalse(ghostResult.containsKey("Authorization"));
        assertFalse(ghostResult.containsKey("X-Goog-PageId"));
        assertFalse(ghostResult.containsKey("Cookie"));
        assertFalse(ghostResult.containsKey("X-Goog-Visitor-Id"));
        assertEquals("application/x-protobuf", ghostResult.get("Content-Type"));
        assertTrue(original.containsKey("Authorization"));
    }

    @Test
    public void autoGhostsShortsAndSearchAndProtectsAccountActions() throws Exception {
        Map<String, String> original = sampleAuthHeaders();
        byte[] inner = lengthDelimitedField(2, "shortVid001".getBytes(StandardCharsets.UTF_8));
        byte[] reelBody = lengthDelimitedField(2, inner);

        Map<String, String> reelResult = GhostPlayPatch.processRequestHeaders(
                "https://youtubei.googleapis.com/youtubei/v1/reel/reel_item_watch",
                original, reelBody, false, true, false, false, false);
        assertFalse(reelResult.containsKey("Authorization"));
        assertTrue(GhostPlayPatch.containsGhostVideoForTests("shortVid001"));

        // Session-mode playback must not pollute the per-video ghostVideoIds set.
        byte[] sessionInner = lengthDelimitedField(2, "sessionVid9".getBytes(StandardCharsets.UTF_8));
        GhostPlayPatch.processRequestHeaders(
                "https://youtubei.googleapis.com/youtubei/v1/player",
                original, sessionInner, true, true, true, false, false);
        assertFalse(GhostPlayPatch.containsGhostVideoForTests("sessionVid9"));

        // Explicit account actions (browse, like, subscribe) are never stripped.
        Map<String, String> browseResult = GhostPlayPatch.processRequestHeaders(
                "https://youtubei.googleapis.com/youtubei/v1/browse",
                original, null, true, true, true, true, true);
        assertSame(original, browseResult);
    }

    @Test
    public void anonymizesResolveUrlLogEventOnesieAndStatsDuringGhostAndPendingLaunch() {
        Map<String, String> original = sampleAuthHeaders();

        Map<String, String> resolveNormal = GhostPlayPatch.processRequestHeaders(
                "https://youtubei.googleapis.com/youtubei/v1/navigation/resolve_url",
                original, null, false, false, false, false, false);
        assertSame(original, resolveNormal);

        Map<String, String> resolvePending = GhostPlayPatch.processRequestHeaders(
                "https://youtubei.googleapis.com/youtubei/v1/navigation/resolve_url",
                original, null, false, false, false, false, true);
        assertFalse(resolvePending.containsKey("Authorization"));

        Map<String, String> logNormal = GhostPlayPatch.processRequestHeaders(
                "https://youtubei.googleapis.com/youtubei/v1/log_event",
                original, null, false, false, false, false, false);
        assertSame(original, logNormal);

        Map<String, String> logGhost = GhostPlayPatch.processRequestHeaders(
                "https://youtubei.googleapis.com/youtubei/v1/log_event",
                original, null, false, false, false, true, false);
        assertFalse(logGhost.containsKey("Authorization"));

        GhostPlayPatch.addGhostVideoForTests("vidXYZ");
        Map<String, String> statsGhost = GhostPlayPatch.processRequestHeaders(
                "https://s.youtube.com/api/stats/watchtime?docid=vidXYZ&cpn=abc",
                original, null, false, false, false, false, false);
        assertFalse(statsGhost.containsKey("Authorization"));

        assertEquals("vidXYZ", GhostPlayPatch.extractQueryParam(
                "https://s.youtube.com/api/stats/watchtime?docid=vidXYZ&cpn=abc", "docid"));
        assertTrue(GhostPlayPatch.isNativeGhostTargetUrl("https://rr1.googlevideo.com/initplayback?source=youtube"));
        assertTrue(GhostPlayPatch.isNativeGhostTargetUrl("https://youtubei.googleapis.com/youtubei/v1/player"));
        assertFalse(GhostPlayPatch.isNativeGhostTargetUrl("https://rr1.googlevideo.com/videoplayback?sabr=1"));
    }

    @Test
    public void findsSearchRequestsOnly() {
        assertTrue(GhostPlayPatch.isSearchRequest("https://youtubei.googleapis.com/youtubei/v1/search?key=abc"));
        assertTrue(GhostPlayPatch.isSearchRequest("https://youtubei.googleapis.com/youtubei/v1/search"));
        assertFalse(GhostPlayPatch.isSearchRequest("https://youtubei.googleapis.com/youtubei/v1/browse"));
        assertFalse(GhostPlayPatch.isSearchRequest("https://youtubei.googleapis.com/youtubei/v1/music/get_search_suggestions"));
        assertFalse(GhostPlayPatch.isSearchRequest("https://suggestqueries-clients6.youtube.com/complete/search?q=a"));
    }

    @Test
    public void stripsAccountOnlyContextFieldsFromAnonymizedBodiesOnly() throws Exception {
        byte[] clientPlain = lengthDelimitedField(1, "ANDROID".getBytes(StandardCharsets.UTF_8));
        byte[] clientWithAuthFlag = concat(clientPlain, varintField(107, 1));
        byte[] userWithBrand = concat(
                lengthDelimitedField(1, "safety".getBytes(StandardCharsets.UTF_8)),
                lengthDelimitedField(3, "104321098765432109876".getBytes(StandardCharsets.UTF_8))
        );
        byte[] contextWithAccountFields = concat(
                lengthDelimitedField(1, clientWithAuthFlag),
                lengthDelimitedField(3, userWithBrand)
        );
        byte[] videoIdField = lengthDelimitedField(2, "dQw4w9WgXcQ".getBytes(StandardCharsets.UTF_8));
        byte[] bodyWithAccountFields = concat(lengthDelimitedField(1, contextWithAccountFields), videoIdField);

        byte[] contextWithClientFlagOnly = lengthDelimitedField(1, clientWithAuthFlag);
        byte[] bodyWithClientFlagOnly = concat(lengthDelimitedField(1, contextWithClientFlagOnly), videoIdField);

        byte[] contextPlain = lengthDelimitedField(1, clientPlain);
        byte[] bodyPlain = concat(lengthDelimitedField(1, contextPlain), videoIdField);

        String nextUrl = "https://youtubei.googleapis.com/youtubei/v1/next?prettyPrint=false";
        Map<String, String> authed = sampleAuthHeaders();
        Map<String, String> stripped = GhostPlayPatch.stripAuthHeaders(authed);

        // Authenticated requests keep the original body untouched.
        assertSame(bodyWithAccountFields, GhostPlayPatch.overrideRequestBody(nextUrl, authed, bodyWithAccountFields));

        // So do requests that never had the account, such as when signed out.
        assertSame(bodyWithAccountFields,
                GhostPlayPatch.overrideRequestBody(nextUrl, new LinkedHashMap<>(), bodyWithAccountFields));

        // Bodies without account-only fields keep the exact same array reference.
        assertSame(bodyPlain, GhostPlayPatch.overrideRequestBody(nextUrl, stripped, bodyPlain));

        // Anonymized request with only context.client.107 strips it to match the plain body.
        byte[] sanitizedClientFlagOnly = GhostPlayPatch.overrideRequestBody(nextUrl, stripped, bodyWithClientFlagOnly);
        assertNotSame(bodyWithClientFlagOnly, sanitizedClientFlagOnly);
        assertArrayEquals(bodyPlain, sanitizedClientFlagOnly);

        // Anonymized request with both context.client.107 and context.user.onBehalfOfUser strips both
        // while preserving videoId and other fields.
        byte[] sanitized = GhostPlayPatch.overrideRequestBody(nextUrl, stripped, bodyWithAccountFields);
        assertNotSame(bodyWithAccountFields, sanitized);
        assertEquals("dQw4w9WgXcQ", GhostPlayPatch.readVideoIdFromBody(sanitized, false));
        String sanitizedAscii = new String(sanitized, StandardCharsets.ISO_8859_1);
        assertFalse(sanitizedAscii.contains("104321098765432109876"));
        assertTrue(sanitizedAscii.contains("ANDROID"));
        assertTrue(sanitizedAscii.contains("safety"));

        // GZIP-compressed body is decompressed, stripped, and re-compressed.
        byte[] gzipped = gzip(bodyWithAccountFields);
        byte[] sanitizedGzip = GhostPlayPatch.overrideRequestBody(nextUrl, stripped, gzipped);
        assertNotSame(gzipped, sanitizedGzip);
        assertEquals(0x1F, sanitizedGzip[0] & 0xFF);
        assertEquals(0x8B, sanitizedGzip[1] & 0xFF);
        assertEquals("dQw4w9WgXcQ", GhostPlayPatch.readVideoIdFromBody(sanitizedGzip, false));
        try (GZIPInputStream gis = new GZIPInputStream(new ByteArrayInputStream(sanitizedGzip))) {
            String decompressed = new String(gis.readAllBytes(), StandardCharsets.ISO_8859_1);
            assertFalse(decompressed.contains("104321098765432109876"));
            assertTrue(decompressed.contains("ANDROID"));
        }

        // Nested get_watch playerRequest/watchNextRequest contexts are also sanitized.
        byte[] getWatchBody = concat(
                lengthDelimitedField(1, contextWithAccountFields),
                lengthDelimitedField(2, bodyWithAccountFields),
                lengthDelimitedField(3, bodyWithAccountFields)
        );
        byte[] sanitizedGetWatch = GhostPlayPatch.overrideRequestBody(
                "https://youtubei.googleapis.com/youtubei/v1/get_watch", stripped, getWatchBody);
        assertNotSame(getWatchBody, sanitizedGetWatch);
        assertEquals("dQw4w9WgXcQ", GhostPlayPatch.readVideoIdFromBody(sanitizedGetWatch, true));
        assertFalse(new String(sanitizedGetWatch, StandardCharsets.ISO_8859_1).contains("104321098765432109876"));
    }

    private static byte[] concat(byte[]... parts) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            out.write(part);
        }
        return out.toByteArray();
    }

    @Test
    public void keepsAccountHeadersForCommentsContinuationNextOnly() throws Exception {
        Map<String, String> original = sampleAuthHeaders();
        String nextUrl = "https://youtubei.googleapis.com/youtubei/v1/next?prettyPrint=false";

        // Initial watch page /next (videoId only, no continuation) stays anonymized.
        byte[] watchNextBody = lengthDelimitedField(2, "dQw4w9WgXcQ".getBytes(StandardCharsets.UTF_8));
        Map<String, String> watchResult = GhostPlayPatch.processRequestHeaders(
                nextUrl, original, watchNextBody, true, false, false, true, false);
        assertFalse(watchResult.containsKey("Authorization"));

        // Related videos pagination /next (continuation type 0) stays anonymized.
        String relatedToken = watchNextContinuationToken("dQw4w9WgXcQ", 0, true);
        byte[] relatedBody = continuationBody(relatedToken);
        Map<String, String> relatedResult = GhostPlayPatch.processRequestHeaders(
                nextUrl, original, relatedBody, true, false, false, true, false);
        assertFalse(relatedResult.containsKey("Authorization"));

        // Watch-next reload /next (continuation type 1) stays anonymized.
        String reloadToken = watchNextContinuationToken("dQw4w9WgXcQ", 1, true);
        byte[] reloadBody = continuationBody(reloadToken);
        Map<String, String> reloadResult = GhostPlayPatch.processRequestHeaders(
                nextUrl, original, reloadBody, true, false, false, true, false);
        assertFalse(reloadResult.containsKey("Authorization"));

        // Comments panel / pagination / sort / replies /next (continuation type 6) keeps auth headers,
        // both in session Ghost mode and during a pending per-video Ghost launch (raw and GZIP).
        String commentsTokenPercent = watchNextContinuationToken("dQw4w9WgXcQ", 6, true);
        byte[] commentsBody = continuationBody(commentsTokenPercent);
        Map<String, String> commentsSessionResult = GhostPlayPatch.processRequestHeaders(
                nextUrl, original, commentsBody, true, false, false, true, false);
        assertSame(original, commentsSessionResult);

        byte[] gzippedCommentsBody = gzip(commentsBody);
        Map<String, String> commentsPendingResult = GhostPlayPatch.processRequestHeaders(
                nextUrl, original, gzippedCommentsBody, false, false, false, false, true);
        assertSame(original, commentsPendingResult);

        // Padded and unpadded tokens are recognized too.
        String commentsTokenPadded = watchNextContinuationToken("dQw4w9WgXcQ", 6, false);
        assertTrue(GhostPlayPatch.isCommentsRequest(continuationBody(commentsTokenPadded)));
        assertTrue(GhostPlayPatch.isCommentsRequest(continuationBody(commentsTokenPadded.replace("=", ""))));
        assertFalse(GhostPlayPatch.isCommentsRequest(relatedBody));
        assertFalse(GhostPlayPatch.isCommentsRequest(watchNextBody));
        assertFalse(GhostPlayPatch.isCommentsRequest(continuationBody("not-valid-base64!!!")));
        assertFalse(GhostPlayPatch.isCommentsRequest(new byte[0]));
        assertFalse(GhostPlayPatch.isCommentsRequest(null));

        // Comment submission endpoints are never stripped.
        Map<String, String> createCommentResult = GhostPlayPatch.processRequestHeaders(
                "https://youtubei.googleapis.com/youtubei/v1/comment/create_comment",
                original, null, true, false, false, true, true);
        assertSame(original, createCommentResult);
    }

    @Test
    public void matchesAndRemovesChannelEntriesPrecisely() {
        GhostChannelStore.ChannelEntry ch1 = new GhostChannelStore.ChannelEntry(
                "UC1234567890123456789012",
                "Lofi Girl",
                "@LofiGirl",
                "https://yt3.ggpht.com/avatar.jpg",
                "14M subscribers",
                "Beats to relax/study to",
                List.of("lofi hip hop radio", "synthwave radio"),
                1000L
        );
        GhostChannelStore.ChannelEntry chSameNameDifferentId = new GhostChannelStore.ChannelEntry(
                "UC9999999999999999999999",
                "Lofi Girl",
                "@OtherLofi",
                "", "", "", List.of(), 2000L
        );

        List<GhostChannelStore.ChannelEntry> entries = new ArrayList<>(List.of(ch1, chSameNameDifferentId));
        assertTrue(GhostChannelStore.matchesEntries(entries, "UC1234567890123456789012", null));
        assertTrue(GhostChannelStore.matchesEntries(entries, null, "lofi girl"));
        assertTrue(GhostChannelStore.matchesEntries(entries, null, "@lofigirl"));
        assertFalse(GhostChannelStore.matchesEntries(entries, "UC0000000000000000000000", "Other"));
        // A different channel with the same name does not match.
        assertFalse(GhostChannelStore.matchesEntries(entries, "UC0000000000000000000000", "Lofi Girl"));

        assertTrue(ch1.matchesFilter("synthwave"));
        assertTrue(ch1.matchesFilter("@lofi"));
        assertFalse(ch1.matchesFilter("cooking"));

        // Removing by channelId must not remove a different channel that shares the same display name.
        assertTrue(GhostChannelStore.removeFromList(entries, "UC1234567890123456789012", "Lofi Girl"));
        assertEquals(1, entries.size());
        assertEquals("UC9999999999999999999999", entries.get(0).channelId());
    }

    @Test
    public void mergedChannelEntryKeepsTheDetailsOnlyTheOlderEntryHas() {
        GhostChannelStore.ChannelEntry older = new GhostChannelStore.ChannelEntry(
                "UC1234567890123456789012", "Old name", "@LofiGirl", "https://yt3.ggpht.com/avatar.jpg",
                "13M subscribers", "", List.of("lofi hip hop radio"), 1000L);
        GhostChannelStore.ChannelEntry newer = new GhostChannelStore.ChannelEntry(
                "", "Lofi Girl", "", "", "14M subscribers", "Beats to relax/study to", List.of(), 2000L);

        assertEquals(new GhostChannelStore.ChannelEntry(
                "UC1234567890123456789012", "Lofi Girl", "@LofiGirl", "https://yt3.ggpht.com/avatar.jpg",
                "14M subscribers", "Beats to relax/study to", List.of("lofi hip hop radio"), 1000L
        ), newer.mergeWith(older));
    }

    @Test
    public void channelEntryWithoutIdOrNameUsesTheOther() {
        GhostChannelStore.ChannelEntry named = GhostChannelStore.ChannelEntry.create(null, "Lofi Girl");
        assertEquals("", named.channelId());
        assertEquals("Lofi Girl", named.key());
        assertEquals("Lofi Girl", named.displayName());

        GhostChannelStore.ChannelEntry unnamed = GhostChannelStore.ChannelEntry.create("UC1234567890123456789012", "");
        assertEquals("UC1234567890123456789012", unnamed.key());
        assertEquals("UC1234567890123456789012", unnamed.displayName());

        GhostChannelStore.ChannelEntry both = GhostChannelStore.ChannelEntry.create("UC1234567890123456789012", "Lofi Girl");
        assertEquals("UC1234567890123456789012", both.key());
        assertEquals("Lofi Girl", both.displayName());
    }

    @Test
    public void parsesChannelUrlsHandlesAndModernVideoTitles() throws Exception {
        assertEquals("UC1234567890abcdefghijkl",
                GhostChannelSearchApi.extractChannelId("https://www.youtube.com/channel/UC1234567890abcdefghijkl"));
        assertNull(GhostChannelSearchApi.extractChannelId("lofi music"));

        assertTrue(GhostChannelSearchApi.looksLikeUrlOrHandle("@Google"));
        assertTrue(GhostChannelSearchApi.looksLikeUrlOrHandle("https://youtube.com/@Google"));
        assertFalse(GhostChannelSearchApi.looksLikeUrlOrHandle("Google Developers"));

        assertEquals("https://www.youtube.com/@Google", GhostChannelSearchApi.normalizeToChannelUrl("@Google"));
        assertEquals("https://youtube.com/@Google", GhostChannelSearchApi.normalizeToChannelUrl("youtube.com/@Google"));

        String modernBrowseJson = """
                {
                  "contents": {
                    "richGridRenderer": {
                      "contents": [
                        {
                          "richItemRenderer": {
                            "content": {
                              "lockupViewModel": {
                                "metadata": {
                                  "lockupMetadataViewModel": {
                                    "title": { "content": "Modern Lockup Video 1" }
                                  }
                                }
                              }
                            }
                          }
                        },
                        {
                          "richItemRenderer": {
                            "content": {
                              "videoRenderer": {
                                "title": { "runs": [ { "text": "Legacy Video 2" } ] }
                              }
                            }
                          }
                        }
                      ]
                    }
                  }
                }
                """;
        List<String> extracted = new ArrayList<>();
        GhostChannelSearchApi.collectVideoTitles(new JSONObject(modernBrowseJson), extracted, 3);
        assertEquals(2, extracted.size());
        assertEquals("Modern Lockup Video 1", extracted.get(0));
        assertEquals("Legacy Video 2", extracted.get(1));
    }

    @Test
    public void trimsHistoryAndFormatsDurations() {
        List<GhostHistoryStore.Entry> list = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            list.add(new GhostHistoryStore.Entry("vid" + i, "Title " + i, "Ch", 10_000L, 100_000L, i, false));
        }
        GhostHistoryStore.trimToLimit(list, 3);
        assertEquals(3, list.size());
        assertEquals("vid0", list.get(0).videoId());
        assertEquals("vid2", list.get(2).videoId());

        GhostHistoryStore.trimToLimit(list, 0);
        assertEquals(3, list.size());

        GhostHistoryStore.Entry sample = new GhostHistoryStore.Entry("vid1", "First Title", "Channel A", 90_000L, 180_000L, 1000L, false);
        assertEquals(50, sample.progressPercent());
        assertTrue(sample.matchesFilter("first"));
        assertFalse(sample.matchesFilter("nope"));

        assertEquals("1:30", GhostHistoryDialog.formatDuration(90_000L));
        assertEquals("1:01:05", GhostHistoryDialog.formatDuration(3_665_000L));
        assertNull(GhostPlayPatch.extractQueryParam("https://example.com/noquery", "id"));
    }

    @Test
    public void persistsSavedToYouTubeFlagWithoutBloatingUnsavedJson() throws Exception {
        GhostHistoryStore.Entry unsaved = new GhostHistoryStore.Entry(
                "vidA", "Unsaved Video", "Ch A", 30_000L, 120_000L, 1000L, false);
        GhostHistoryStore.Entry saved = new GhostHistoryStore.Entry(
                "vidB", "Saved Video", "Ch B", 45_000L, 120_000L, 2000L, true);

        JSONArray json = GhostHistoryStore.toJson(List.of(unsaved, saved));
        assertFalse(json.getJSONObject(0).has("s"));
        assertTrue(json.getJSONObject(1).getBoolean("s"));

        List<GhostHistoryStore.Entry> restored = GhostHistoryStore.fromJson(json);
        assertEquals(2, restored.size());
        assertFalse(restored.get(0).savedToYouTube());
        assertTrue(restored.get(1).savedToYouTube());
    }

    private static Element wrapElement(String templateUri, ElementModel model) {
        return Element.newBuilder()
                .setType(ElementType.newBuilder()
                        .setComponentType(ComponentType.newBuilder()
                                .setTemplateConfig(TemplateConfig.newBuilder()
                                        .setUriTemplateConfig(UriTemplateConfig.newBuilder().setUri(templateUri)))
                                .setModel(model)))
                .build();
    }

    private static InnertubeCommandHolder signInCommandForWatch(String videoId) {
        return InnertubeCommandHolder.newBuilder()
                .setInnertubeCommand(InnertubeCommand.newBuilder()
                        .setSignInEndpoint(SignInEndpoint.newBuilder()
                                .setNextEndpoint(InnertubeCommand.newBuilder()
                                        .setWatchEndpoint(WatchEndpoint.newBuilder().setVideoId(videoId)))))
                .build();
    }

    private static InnertubeCommandHolder signInCommandWithoutNext() {
        return InnertubeCommandHolder.newBuilder()
                .setInnertubeCommand(InnertubeCommand.newBuilder()
                        .setSignInEndpoint(SignInEndpoint.newBuilder()))
                .build();
    }

    private static SubscribeButtonViewModel signedOutSubscribeButton(ByteString subscribeEndpointBytes) {
        InnertubeCommandHolder onTap = InnertubeCommandHolder.newBuilder()
                .setInnertubeCommand(InnertubeCommand.newBuilder()
                        .setSignInEndpoint(SignInEndpoint.newBuilder()
                                .setNextEndpoint(InnertubeCommand.newBuilder()
                                        .setSubscribeEndpoint(subscribeEndpointBytes))))
                .build();
        return SubscribeButtonViewModel.newBuilder()
                .setSubscribeButtonContent(SubscribeButtonContent.newBuilder().setOnTapCommand(onTap))
                .setIsSignedOut(true)
                .build();
    }

    private static ToggleButtonViewModel signedOutToggleButton(InnertubeCommandHolder onTap, boolean togglingDisabled) {
        ToggleButtonViewModel.Builder builder = ToggleButtonViewModel.newBuilder()
                .setDefaultButtonViewModel(ButtonViewModelHolder.newBuilder()
                        .setButtonViewModel(ButtonViewModel.newBuilder().setOnTap(onTap)))
                .setToggledButtonViewModel(ButtonViewModelHolder.newBuilder()
                        .setButtonViewModel(ButtonViewModel.newBuilder().setOnTap(onTap)));
        if (togglingDisabled) {
            builder.setIsTogglingDisabled(true);
        }
        return builder.build();
    }

    private static byte[] restoreActions(byte[] elementBytes) {
        return GhostPlayPatch.restoreActionButtons(
                elementBytes, new String(elementBytes, StandardCharsets.ISO_8859_1));
    }

    @Test
    public void restoresSubscribeAndQuickActionsAndActionBarButtonsOnAnonymousPages() throws Exception {
        ByteString subPayload = ByteString.copyFromUtf8("UC_TEST_CHANNEL");

        // Compact channel bar Subscribe button is untouched when no anonymous page was loaded.
        Element channelBarElement = wrapElement("compact_channel_bar.e", ElementModel.newBuilder()
                .setCompactChannelBarModel(CompactChannelBarModel.newBuilder()
                        .setViewModel(CompactChannelBarViewModelHolder.newBuilder()
                                .setCompactChannelBarViewModel(CompactChannelBarViewModel.newBuilder()
                                        .setSubscribeButton(SubscribeButtonViewModelHolder.newBuilder()
                                                .setSubscribeButtonViewModel(signedOutSubscribeButton(subPayload))))))
                .build());
        byte[] channelBarBytes = channelBarElement.toByteArray();
        assertSame(channelBarBytes, restoreActions(channelBarBytes));

        // Simulate an anonymized /next request for vidWatch01 so Ghost mode marks it as anonymous.
        byte[] nextBody = lengthDelimitedField(2, "vidWatch01".getBytes(StandardCharsets.UTF_8));
        GhostPlayPatch.processRequestHeaders(
                "https://youtubei.googleapis.com/youtubei/v1/next",
                sampleAuthHeaders(), nextBody, true, false, false, false, false);

        // Compact channel bar Subscribe button unwraps subscribeEndpoint and clears isSignedOut.
        byte[] restoredChannelBarBytes = restoreActions(channelBarBytes);
        assertNotSame(channelBarBytes, restoredChannelBarBytes);
        SubscribeButtonViewModel restoredSub = Element.parseFrom(restoredChannelBarBytes)
                .getType().getComponentType().getModel()
                .getCompactChannelBarModel().getViewModel().getCompactChannelBarViewModel()
                .getSubscribeButton().getSubscribeButtonViewModel();
        assertFalse(restoredSub.getIsSignedOut());
        assertFalse(restoredSub.getSubscribeButtonContent().getOnTapCommand().getInnertubeCommand().hasSignInEndpoint());
        assertEquals(subPayload,
                restoredSub.getSubscribeButtonContent().getOnTapCommand().getInnertubeCommand().getSubscribeEndpoint());

        // Fullscreen quick_actions.e restores Save button for anonymous videoId, leaves other videoId untouched.
        Element quickActionsElement = wrapElement("quick_actions.e", ElementModel.newBuilder()
                .setQuickActionsModel(QuickActionsModel.newBuilder()
                        .addQuickActionButtons(QuickActionButton.newBuilder()
                                .setButton(VideoActionBarItemContent.newBuilder()
                                        .setSaveButton(AddToPlaylistButtonViewModel.newBuilder()
                                                .setToggleButtonViewModel(ToggleButtonViewModelHolder.newBuilder()
                                                        .setToggleButtonViewModel(signedOutToggleButton(
                                                                signInCommandForWatch("vidWatch01"), false)))))))
                .build());
        byte[] restoredQuickBytes = restoreActions(quickActionsElement.toByteArray());
        ToggleButtonViewModel restoredQuickSave = Element.parseFrom(restoredQuickBytes)
                .getType().getComponentType().getModel().getQuickActionsModel()
                .getQuickActionButtons(0).getButton().getSaveButton()
                .getToggleButtonViewModel().getToggleButtonViewModel();
        assertEquals("vidWatch01", restoredQuickSave.getDefaultButtonViewModel().getButtonViewModel()
                .getOnTap().getInnertubeCommand().getAddToPlaylistEndpoint().getVideoId());

        Element nonAnonQuick = wrapElement("quick_actions.e", ElementModel.newBuilder()
                .setQuickActionsModel(QuickActionsModel.newBuilder()
                        .addQuickActionButtons(QuickActionButton.newBuilder()
                                .setButton(VideoActionBarItemContent.newBuilder()
                                        .setSaveButton(AddToPlaylistButtonViewModel.newBuilder()
                                                .setToggleButtonViewModel(ToggleButtonViewModelHolder.newBuilder()
                                                        .setToggleButtonViewModel(signedOutToggleButton(
                                                                signInCommandForWatch("otherVid99"), false)))))))
                .build());
        byte[] nonAnonQuickBytes = nonAnonQuick.toByteArray();
        assertSame(nonAnonQuickBytes, restoreActions(nonAnonQuickBytes));

        // compactify_video_action_bar.e restores Subscribe in minimal layout and Like/Dislike fallback.
        CompactChannelBarViewModel minimalSubBar = CompactChannelBarViewModel.newBuilder()
                .setSubscribeButton(SubscribeButtonViewModelHolder.newBuilder()
                        .setSubscribeButtonViewModel(signedOutSubscribeButton(subPayload)))
                .build();
        Element actionBarElement = wrapElement("compactify_video_action_bar.e", ElementModel.newBuilder()
                .setLockupModel(LockupModel.newBuilder()
                        .setViewModel(LockupViewModelHolder.newBuilder()
                                .setVideoActionBarViewModel(VideoActionBarViewModel.newBuilder()
                                        .addActions(VideoActionBarItem.newBuilder()
                                                .setContent(VideoActionBarItemContent.newBuilder()
                                                        .setLikeDislikeButtons(VideoActionBarLikeDislike.newBuilder()
                                                                .setLikeButton(VideoActionBarItemContent.newBuilder()
                                                                        .setLikeButton(LikeButtonViewModel.newBuilder()
                                                                                .setToggleButtonViewModel(ToggleButtonViewModelHolder.newBuilder()
                                                                                        .setToggleButtonViewModel(signedOutToggleButton(
                                                                                                signInCommandForWatch("vidWatch01"), true)))))
                                                                .setDislikeButton(VideoActionBarItemContent.newBuilder()
                                                                        .setDislikeButton(DislikeButtonViewModel.newBuilder()
                                                                                .setToggleButtonViewModel(ToggleButtonViewModelHolder.newBuilder()
                                                                                        .setToggleButtonViewModel(signedOutToggleButton(
                                                                                                signInCommandForWatch("vidWatch01"), true))))))))
                                        .setSubscribeButton(VideoActionBarItemContent.newBuilder()
                                                .setSubscribeButton(minimalSubBar.toByteString())))))
                .build());
        byte[] restoredActionBarBytes = restoreActions(actionBarElement.toByteArray());
        VideoActionBarViewModel restoredBar = Element.parseFrom(restoredActionBarBytes)
                .getType().getComponentType().getModel().getLockupModel().getViewModel().getVideoActionBarViewModel();
        VideoActionBarLikeDislike restoredPair = restoredBar.getActions(0).getContent().getLikeDislikeButtons();
        ToggleButtonViewModel restoredLike = restoredPair.getLikeButton().getLikeButton()
                .getToggleButtonViewModel().getToggleButtonViewModel();
        assertFalse(restoredLike.getIsTogglingDisabled());
        assertEquals(0, restoredLike.getDefaultButtonViewModel().getButtonViewModel()
                .getOnTap().getInnertubeCommand().getLikeEndpoint().getStatus());
        assertEquals(2, restoredLike.getToggledButtonViewModel().getButtonViewModel()
                .getOnTap().getInnertubeCommand().getLikeEndpoint().getStatus());
        ToggleButtonViewModel restoredDislike = restoredPair.getDislikeButton().getDislikeButton()
                .getToggleButtonViewModel().getToggleButtonViewModel();
        assertFalse(restoredDislike.getIsTogglingDisabled());
        assertEquals(1, restoredDislike.getDefaultButtonViewModel().getButtonViewModel()
                .getOnTap().getInnertubeCommand().getLikeEndpoint().getStatus());

        CompactChannelBarViewModel restoredMinimalSub = CompactChannelBarViewModel.parseFrom(
                restoredBar.getSubscribeButton().getSubscribeButton());
        assertFalse(restoredMinimalSub.getSubscribeButton().getSubscribeButtonViewModel().getIsSignedOut());
        assertEquals(subPayload, restoredMinimalSub.getSubscribeButton().getSubscribeButtonViewModel()
                .getSubscribeButtonContent().getOnTapCommand().getInnertubeCommand().getSubscribeEndpoint());
    }

    @Test
    public void restoresShortsSaveLikeDislikeAndSubscribeButtonsOnAnonymousOverlay() throws Exception {
        ByteString subPayload = ByteString.copyFromUtf8("UC_SHORT_CHANNEL");
        Element shortsOverlay = wrapElement("reel_player_overlay.e", ElementModel.newBuilder()
                .setLockupModel(LockupModel.newBuilder()
                        .setViewModel(LockupViewModelHolder.newBuilder()
                                .setReelPlayerOverlayViewModel(ReelPlayerOverlayViewModel.newBuilder()
                                        .setContentVisibilityTriggerConditionIdentifier(
                                                "reel_content_visibility_trigger_condition:shortVid999")
                                        .setActionBar(ReelActionBar.newBuilder()
                                                .setReelActionBarViewModel(ReelActionBarViewModel.newBuilder()
                                                        .addButtons(VideoActionBarItemContent.newBuilder()
                                                                .setLikeButton(LikeButtonViewModel.newBuilder()
                                                                        .setToggleButtonViewModel(ToggleButtonViewModelHolder.newBuilder()
                                                                                .setToggleButtonViewModel(signedOutToggleButton(
                                                                                        signInCommandWithoutNext(), true)))))
                                                        .addButtons(VideoActionBarItemContent.newBuilder()
                                                                .setDislikeButton(DislikeButtonViewModel.newBuilder()
                                                                        .setToggleButtonViewModel(ToggleButtonViewModelHolder.newBuilder()
                                                                                .setToggleButtonViewModel(signedOutToggleButton(
                                                                                        signInCommandWithoutNext(), true)))))
                                                        .addButtons(VideoActionBarItemContent.newBuilder()
                                                                .setToggleButton(signedOutToggleButton(
                                                                        signInCommandWithoutNext(), false)))))
                                        .setMetapanel(ReelMetapanel.newBuilder()
                                                .setReelMetapanelViewModel(ReelMetapanelViewModel.newBuilder()
                                                        .addMetadataItems(ReelMetapanelItem.newBuilder()
                                                                .setReelChannelBarViewModel(ReelChannelBarViewModel.newBuilder()
                                                                        .setSubscribeButton(SubscribeButtonViewModelHolder.newBuilder()
                                                                                .setSubscribeButtonViewModel(
                                                                                        signedOutSubscribeButton(subPayload))))))))))
                .build());
        byte[] overlayBytes = shortsOverlay.toByteArray();

        // Untouched before any anonymous Shorts request.
        assertSame(overlayBytes, restoreActions(overlayBytes));

        // Simulate an anonymized reel_item_watch request without videoId in the request body (auto-advance case).
        GhostPlayPatch.processRequestHeaders(
                "https://youtubei.googleapis.com/youtubei/v1/reel/reel_item_watch",
                sampleAuthHeaders(), null, true, false, false, false, false);

        byte[] restoredBytes = restoreActions(overlayBytes);
        assertNotSame(overlayBytes, restoredBytes);
        ReelPlayerOverlayViewModel restored = Element.parseFrom(restoredBytes)
                .getType().getComponentType().getModel().getLockupModel().getViewModel()
                .getReelPlayerOverlayViewModel();

        ReelActionBarViewModel bar = restored.getActionBar().getReelActionBarViewModel();
        ToggleButtonViewModel likeToggle = bar.getButtons(0).getLikeButton()
                .getToggleButtonViewModel().getToggleButtonViewModel();
        assertFalse(likeToggle.getIsTogglingDisabled());
        assertEquals(0, likeToggle.getDefaultButtonViewModel().getButtonViewModel()
                .getOnTap().getInnertubeCommand().getLikeEndpoint().getStatus());
        assertEquals("shortVid999", likeToggle.getDefaultButtonViewModel().getButtonViewModel()
                .getOnTap().getInnertubeCommand().getLikeEndpoint().getTarget().getVideoId());
        assertEquals(2, likeToggle.getToggledButtonViewModel().getButtonViewModel()
                .getOnTap().getInnertubeCommand().getLikeEndpoint().getStatus());

        ToggleButtonViewModel dislikeToggle = bar.getButtons(1).getDislikeButton()
                .getToggleButtonViewModel().getToggleButtonViewModel();
        assertFalse(dislikeToggle.getIsTogglingDisabled());
        assertEquals(1, dislikeToggle.getDefaultButtonViewModel().getButtonViewModel()
                .getOnTap().getInnertubeCommand().getLikeEndpoint().getStatus());
        assertEquals("shortVid999", dislikeToggle.getDefaultButtonViewModel().getButtonViewModel()
                .getOnTap().getInnertubeCommand().getLikeEndpoint().getTarget().getVideoId());

        ToggleButtonViewModel saveToggle = bar.getButtons(2).getToggleButton();
        assertEquals("shortVid999", saveToggle.getDefaultButtonViewModel().getButtonViewModel()
                .getOnTap().getInnertubeCommand().getAddToPlaylistEndpoint().getVideoId());

        SubscribeButtonViewModel shortSub = restored.getMetapanel().getReelMetapanelViewModel()
                .getMetadataItems(0).getReelChannelBarViewModel()
                .getSubscribeButton().getSubscribeButtonViewModel();
        assertFalse(shortSub.getIsSignedOut());
        assertArrayEquals(subPayload.toByteArray(),
                shortSub.getSubscribeButtonContent().getOnTapCommand().getInnertubeCommand()
                        .getSubscribeEndpoint().toByteArray());
    }

    @Test
    public void restoresStandaloneShortsActionBarAndMetapanelOnOlderLayouts() throws Exception {
        // Real percent-encoded URL-safe Base64 LikeStatusEntityKey for videoId "cEPM0VKuppU".
        String likeStatusEntityKey = "EgtjRVBNMFZLdXBwVSA-KAE%3D";
        Element standaloneActionBar = wrapElement("reel_action_bar.e", ElementModel.newBuilder()
                .setLockupModel(LockupModel.newBuilder()
                        .setViewModel(LockupViewModelHolder.newBuilder()
                                .setReelActionBarViewModel(ReelActionBarViewModel.newBuilder()
                                        .addButtons(VideoActionBarItemContent.newBuilder()
                                                .setLikeButton(LikeButtonViewModel.newBuilder()
                                                        .setLikeStatusEntityKey(likeStatusEntityKey)
                                                        .setToggleButtonViewModel(ToggleButtonViewModelHolder.newBuilder()
                                                                .setToggleButtonViewModel(signedOutToggleButton(
                                                                        signInCommandWithoutNext(), true)))))
                                        .addButtons(VideoActionBarItemContent.newBuilder()
                                                .setDislikeButton(DislikeButtonViewModel.newBuilder()
                                                        .setToggleButtonViewModel(ToggleButtonViewModelHolder.newBuilder()
                                                                .setToggleButtonViewModel(signedOutToggleButton(
                                                                        signInCommandWithoutNext(), true)))))
                                        .addButtons(VideoActionBarItemContent.newBuilder()
                                                .setToggleButton(signedOutToggleButton(
                                                        signInCommandWithoutNext(), false))))))
                .build());
        ByteString subPayload = ByteString.copyFromUtf8("UC_OLD_SHORT_CHANNEL");
        Element standaloneMetapanel = wrapElement("reel_metapanel.e", ElementModel.newBuilder()
                .setLockupModel(LockupModel.newBuilder()
                        .setViewModel(LockupViewModelHolder.newBuilder()
                                .setReelMetapanelViewModel(ReelMetapanelViewModel.newBuilder()
                                        .addMetadataItems(ReelMetapanelItem.newBuilder()
                                                .setReelChannelBarViewModel(ReelChannelBarViewModel.newBuilder()
                                                        .setSubscribeButton(SubscribeButtonViewModelHolder.newBuilder()
                                                                .setSubscribeButtonViewModel(
                                                                        signedOutSubscribeButton(subPayload))))))))
                .build());

        byte[] barBytes = standaloneActionBar.toByteArray();
        byte[] metaBytes = standaloneMetapanel.toByteArray();

        // Untouched before any anonymous Shorts request.
        assertSame(barBytes, restoreActions(barBytes));
        assertSame(metaBytes, restoreActions(metaBytes));

        // Simulate an anonymized reel_item_watch request without videoId in the request body.
        GhostPlayPatch.processRequestHeaders(
                "https://youtubei.googleapis.com/youtubei/v1/reel/reel_item_watch",
                sampleAuthHeaders(), null, true, false, false, false, false);

        // Even if metapanel arrives before action bar, Subscribe is restored without consuming the pending Short slot.
        byte[] restoredMetaBytes = restoreActions(metaBytes);
        assertNotSame(metaBytes, restoredMetaBytes);
        SubscribeButtonViewModel restoredSub = Element.parseFrom(restoredMetaBytes)
                .getType().getComponentType().getModel().getLockupModel().getViewModel()
                .getReelMetapanelViewModel().getMetadataItems(0).getReelChannelBarViewModel()
                .getSubscribeButton().getSubscribeButtonViewModel();
        assertFalse(restoredSub.getIsSignedOut());
        assertArrayEquals(subPayload.toByteArray(),
                restoredSub.getSubscribeButtonContent().getOnTapCommand().getInnertubeCommand()
                        .getSubscribeEndpoint().toByteArray());

        // Action bar extracts videoId from likeStatusEntityKey, claims the anonymous Short, and restores Like/Dislike/Save.
        byte[] restoredBarBytes = restoreActions(barBytes);
        assertNotSame(barBytes, restoredBarBytes);
        ReelActionBarViewModel restoredBar = Element.parseFrom(restoredBarBytes)
                .getType().getComponentType().getModel().getLockupModel().getViewModel()
                .getReelActionBarViewModel();

        ToggleButtonViewModel likeToggle = restoredBar.getButtons(0).getLikeButton()
                .getToggleButtonViewModel().getToggleButtonViewModel();
        assertFalse(likeToggle.getIsTogglingDisabled());
        assertEquals(0, likeToggle.getDefaultButtonViewModel().getButtonViewModel()
                .getOnTap().getInnertubeCommand().getLikeEndpoint().getStatus());
        assertEquals("cEPM0VKuppU", likeToggle.getDefaultButtonViewModel().getButtonViewModel()
                .getOnTap().getInnertubeCommand().getLikeEndpoint().getTarget().getVideoId());
        assertEquals(2, likeToggle.getToggledButtonViewModel().getButtonViewModel()
                .getOnTap().getInnertubeCommand().getLikeEndpoint().getStatus());

        ToggleButtonViewModel dislikeToggle = restoredBar.getButtons(1).getDislikeButton()
                .getToggleButtonViewModel().getToggleButtonViewModel();
        assertFalse(dislikeToggle.getIsTogglingDisabled());
        assertEquals(1, dislikeToggle.getDefaultButtonViewModel().getButtonViewModel()
                .getOnTap().getInnertubeCommand().getLikeEndpoint().getStatus());
        assertEquals("cEPM0VKuppU", dislikeToggle.getDefaultButtonViewModel().getButtonViewModel()
                .getOnTap().getInnertubeCommand().getLikeEndpoint().getTarget().getVideoId());

        ToggleButtonViewModel saveToggle = restoredBar.getButtons(2).getToggleButton();
        assertEquals("cEPM0VKuppU", saveToggle.getDefaultButtonViewModel().getButtonViewModel()
                .getOnTap().getInnertubeCommand().getAddToPlaylistEndpoint().getVideoId());
    }

    @Test
    public void restoresShortsActionBarOnOlderLayouts() throws Exception {
        // Real percent-encoded URL-safe Base64 LikeStatusEntityKey for videoId "cEPM0VKuppU".
        String likeStatusEntityKey = "EgtjRVBNMFZLdXBwVSA-KAE%3D";
        Element shortsActionBar = wrapElement("shorts_action_bar.e", ElementModel.newBuilder()
                .setLockupModel(LockupModel.newBuilder()
                        .setViewModel(LockupViewModelHolder.newBuilder()
                                .setReelActionBarViewModel(ReelActionBarViewModel.newBuilder()
                                        .addButtons(VideoActionBarItemContent.newBuilder()
                                                .setReelActionBarItem(ReelActionBarItem.newBuilder()
                                                        .setButton(VideoActionBarItemContent.newBuilder()
                                                                .setLikeButton(LikeButtonViewModel.newBuilder()
                                                                        .setLikeStatusEntityKey(likeStatusEntityKey)
                                                                        .setToggleButtonViewModel(ToggleButtonViewModelHolder.newBuilder()
                                                                                .setToggleButtonViewModel(signedOutToggleButton(
                                                                                        signInCommandWithoutNext(), true)))))))
                                        .addButtons(VideoActionBarItemContent.newBuilder()
                                                .setReelActionBarItem(ReelActionBarItem.newBuilder()
                                                        .setButton(VideoActionBarItemContent.newBuilder()
                                                                .setToggleButton(signedOutToggleButton(
                                                                        signInCommandWithoutNext(), false))))))))
                .build());
        byte[] barBytes = shortsActionBar.toByteArray();
        assertSame(barBytes, restoreActions(barBytes));

        // Simulate an anonymized reel_item_watch request without videoId in the request body.
        GhostPlayPatch.processRequestHeaders(
                "https://youtubei.googleapis.com/youtubei/v1/reel/reel_item_watch",
                sampleAuthHeaders(), null, true, false, false, false, false);

        byte[] restoredBarBytes = restoreActions(barBytes);
        assertNotSame(barBytes, restoredBarBytes);
        ReelActionBarViewModel restoredBar = Element.parseFrom(restoredBarBytes)
                .getType().getComponentType().getModel().getLockupModel().getViewModel()
                .getReelActionBarViewModel();

        ToggleButtonViewModel likeToggle = restoredBar.getButtons(0).getReelActionBarItem()
                .getButton().getLikeButton().getToggleButtonViewModel().getToggleButtonViewModel();
        assertFalse(likeToggle.getIsTogglingDisabled());
        assertEquals(0, likeToggle.getDefaultButtonViewModel().getButtonViewModel()
                .getOnTap().getInnertubeCommand().getLikeEndpoint().getStatus());
        assertEquals("cEPM0VKuppU", likeToggle.getDefaultButtonViewModel().getButtonViewModel()
                .getOnTap().getInnertubeCommand().getLikeEndpoint().getTarget().getVideoId());

        ToggleButtonViewModel saveToggle = restoredBar.getButtons(1).getReelActionBarItem()
                .getButton().getToggleButton();
        assertEquals("cEPM0VKuppU", saveToggle.getDefaultButtonViewModel().getButtonViewModel()
                .getOnTap().getInnertubeCommand().getAddToPlaylistEndpoint().getVideoId());
    }

    @Test
    public void restoresShortsOverlayWithoutVisibilityKey() throws Exception {
        // Real percent-encoded URL-safe Base64 LikeStatusEntityKey for videoId "n6K3dmK7-pw".
        String likeStatusEntityKey = "EgtuNkszZG1LNy1wdyA-KAE%3D";
        ByteString subPayload = ByteString.copyFromUtf8("UC_NO_VIS_KEY_SHORT");
        Element overlay = wrapElement("reel_player_overlay.e", ElementModel.newBuilder()
                .setLockupModel(LockupModel.newBuilder()
                        .setViewModel(LockupViewModelHolder.newBuilder()
                                .setReelPlayerOverlayViewModel(ReelPlayerOverlayViewModel.newBuilder()
                                        .setActionBar(ReelActionBar.newBuilder()
                                                .setReelActionBarViewModel(ReelActionBarViewModel.newBuilder()
                                                        .addButtons(VideoActionBarItemContent.newBuilder()
                                                                .setLikeDislikeButtons(VideoActionBarLikeDislike.newBuilder()
                                                                        .setLikeButton(VideoActionBarItemContent.newBuilder()
                                                                                .setLikeButton(LikeButtonViewModel.newBuilder()
                                                                                        .setLikeStatusEntityKey(likeStatusEntityKey)
                                                                                        .setToggleButtonViewModel(ToggleButtonViewModelHolder.newBuilder()
                                                                                                .setToggleButtonViewModel(signedOutToggleButton(
                                                                                                        signInCommandWithoutNext(), true)))))
                                                                        .setDislikeButton(VideoActionBarItemContent.newBuilder()
                                                                                .setDislikeButton(DislikeButtonViewModel.newBuilder()
                                                                                        .setToggleButtonViewModel(ToggleButtonViewModelHolder.newBuilder()
                                                                                                .setToggleButtonViewModel(signedOutToggleButton(
                                                                                                        signInCommandWithoutNext(), true)))))))
                                                        .addButtons(VideoActionBarItemContent.newBuilder()
                                                                .setToggleButton(signedOutToggleButton(
                                                                        signInCommandWithoutNext(), false)))))
                                        .setMetapanel(ReelMetapanel.newBuilder()
                                                .setReelMetapanelViewModel(ReelMetapanelViewModel.newBuilder()
                                                        .addMetadataItems(ReelMetapanelItem.newBuilder()
                                                                .setReelChannelBarViewModel(ReelChannelBarViewModel.newBuilder()
                                                                        .setSubscribeButton(SubscribeButtonViewModelHolder.newBuilder()
                                                                                .setSubscribeButtonViewModel(
                                                                                        signedOutSubscribeButton(subPayload))))))))))
                .build());

        byte[] overlayBytes = overlay.toByteArray();
        assertSame(overlayBytes, restoreActions(overlayBytes));

        // Simulate an anonymized reel_item_watch request without videoId in the request body (auto-advance).
        GhostPlayPatch.processRequestHeaders(
                "https://youtubei.googleapis.com/youtubei/v1/reel/reel_item_watch",
                sampleAuthHeaders(), null, true, false, false, false, false);

        byte[] restoredBytes = restoreActions(overlayBytes);
        assertNotSame(overlayBytes, restoredBytes);
        // Second parse of the same Short still restores after the pending slot was claimed.
        assertNotSame(overlayBytes, restoreActions(overlayBytes));

        // Unrelated Short without visibility key is untouched once the pending slot is consumed.
        Element otherOverlay = wrapElement("reel_player_overlay.e", ElementModel.newBuilder()
                .setLockupModel(LockupModel.newBuilder()
                        .setViewModel(LockupViewModelHolder.newBuilder()
                                .setReelPlayerOverlayViewModel(ReelPlayerOverlayViewModel.newBuilder()
                                        .setActionBar(ReelActionBar.newBuilder()
                                                .setReelActionBarViewModel(ReelActionBarViewModel.newBuilder()
                                                        .addButtons(VideoActionBarItemContent.newBuilder()
                                                                .setLikeButton(LikeButtonViewModel.newBuilder()
                                                                        // Real LikeStatusEntityKey for videoId "cEPM0VKuppU".
                                                                        .setLikeStatusEntityKey("EgtjRVBNMFZLdXBwVSA-KAE%3D")
                                                                        .setToggleButtonViewModel(ToggleButtonViewModelHolder.newBuilder()
                                                                                .setToggleButtonViewModel(signedOutToggleButton(
                                                                                        signInCommandWithoutNext(), true))))))))))
                .build());
        byte[] otherBytes = otherOverlay.toByteArray();
        assertSame(otherBytes, restoreActions(otherBytes));

        ReelPlayerOverlayViewModel restored = Element.parseFrom(restoredBytes)
                .getType().getComponentType().getModel().getLockupModel().getViewModel()
                .getReelPlayerOverlayViewModel();

        ReelActionBarViewModel bar = restored.getActionBar().getReelActionBarViewModel();
        VideoActionBarLikeDislike pair = bar.getButtons(0).getLikeDislikeButtons();
        ToggleButtonViewModel likeToggle = pair.getLikeButton().getLikeButton()
                .getToggleButtonViewModel().getToggleButtonViewModel();
        assertFalse(likeToggle.getIsTogglingDisabled());
        assertEquals(0, likeToggle.getDefaultButtonViewModel().getButtonViewModel()
                .getOnTap().getInnertubeCommand().getLikeEndpoint().getStatus());
        assertEquals("n6K3dmK7-pw", likeToggle.getDefaultButtonViewModel().getButtonViewModel()
                .getOnTap().getInnertubeCommand().getLikeEndpoint().getTarget().getVideoId());

        ToggleButtonViewModel dislikeToggle = pair.getDislikeButton().getDislikeButton()
                .getToggleButtonViewModel().getToggleButtonViewModel();
        assertFalse(dislikeToggle.getIsTogglingDisabled());
        assertEquals(1, dislikeToggle.getDefaultButtonViewModel().getButtonViewModel()
                .getOnTap().getInnertubeCommand().getLikeEndpoint().getStatus());
        assertEquals("n6K3dmK7-pw", dislikeToggle.getDefaultButtonViewModel().getButtonViewModel()
                .getOnTap().getInnertubeCommand().getLikeEndpoint().getTarget().getVideoId());

        ToggleButtonViewModel saveToggle = bar.getButtons(1).getToggleButton();
        assertEquals("n6K3dmK7-pw", saveToggle.getDefaultButtonViewModel().getButtonViewModel()
                .getOnTap().getInnertubeCommand().getAddToPlaylistEndpoint().getVideoId());

        SubscribeButtonViewModel shortSub = restored.getMetapanel().getReelMetapanelViewModel()
                .getMetadataItems(0).getReelChannelBarViewModel()
                .getSubscribeButton().getSubscribeButtonViewModel();
        assertFalse(shortSub.getIsSignedOut());
        assertArrayEquals(subPayload.toByteArray(),
                shortSub.getSubscribeButtonContent().getOnTapCommand().getInnertubeCommand()
                        .getSubscribeEndpoint().toByteArray());
    }

    @Test
    public void ignoresServerAutoplayStateOnlyForAnonymizedWatchPages() throws Exception {
        String nextUrl = "https://youtubei.googleapis.com/youtubei/v1/next?prettyPrint=false";
        String getWatchUrl = "https://youtubei.googleapis.com/youtubei/v1/get_watch?prettyPrint=false";
        byte[] nextBody = lengthDelimitedField(2, "vidAuto01".getBytes(StandardCharsets.UTF_8));
        byte[] getWatchBody = lengthDelimitedField(2,
                lengthDelimitedField(2, "vidAuto02".getBytes(StandardCharsets.UTF_8)));

        // Untouched before any anonymous watch page request.
        assertFalse(GhostPlayPatch.shouldIgnoreServerAutoplayState("vidAuto01"));
        assertFalse(GhostPlayPatch.shouldIgnoreServerAutoplayState(null));

        // Requests that were already signed out do not mark videos as anonymized.
        Map<String, String> signedOutHeaders = new LinkedHashMap<>();
        signedOutHeaders.put("Content-Type", "application/x-protobuf");
        GhostPlayPatch.processRequestHeaders(
                nextUrl, signedOutHeaders, nextBody, true, false, false, false, false);
        assertFalse(GhostPlayPatch.shouldIgnoreServerAutoplayState("vidAuto01"));

        // Anonymized /next and /get_watch requests mark their video IDs.
        GhostPlayPatch.processRequestHeaders(
                nextUrl, sampleAuthHeaders(), nextBody, true, false, false, false, false);
        GhostPlayPatch.processRequestHeaders(
                getWatchUrl, sampleAuthHeaders(), getWatchBody, true, false, false, false, false);
        assertTrue(GhostPlayPatch.shouldIgnoreServerAutoplayState("vidAuto01"));
        assertTrue(GhostPlayPatch.shouldIgnoreServerAutoplayState("vidAuto02"));
        assertFalse(GhostPlayPatch.shouldIgnoreServerAutoplayState("otherVid03"));

        // Reopening the same video normally (with account headers kept) clears the mark.
        GhostPlayPatch.processRequestHeaders(
                nextUrl, sampleAuthHeaders(), nextBody, false, false, false, false, false);
        assertFalse(GhostPlayPatch.shouldIgnoreServerAutoplayState("vidAuto01"));
        assertTrue(GhostPlayPatch.shouldIgnoreServerAutoplayState("vidAuto02"));
    }

    @Test
    public void restoresSaveButtonInVideoActionBarDataHolderAndPlayAllWatchPages() throws Exception {
        VideoActionBarData holderData = VideoActionBarData.newBuilder()
                .addActions(VideoActionBarItem.newBuilder()
                        .setContent(VideoActionBarItemContent.newBuilder()
                                .setSaveButton(AddToPlaylistButtonViewModel.newBuilder()
                                        .setToggleButtonViewModel(ToggleButtonViewModelHolder.newBuilder()
                                                .setToggleButtonViewModel(signedOutToggleButton(
                                                        signInCommandForWatch("YE7VzlLtp-4"), false))))))
                .build();
        Element holderActionBar = wrapElement("video_action_bar.e", ElementModel.newBuilder()
                .setVideoActionBarModel(VideoActionBarModel.newBuilder()
                        .setVideoActionBarDataHolder(VideoActionBarDataHolder.newBuilder()
                                .setVideoActionBarData(holderData)))
                .build());
        byte[] holderBytes = holderActionBar.toByteArray();

        // Untouched before any anonymous watch request.
        assertSame(holderBytes, restoreActions(holderBytes));

        // Anonymized /next without videoId (such as "Play all" on a playlist) claims the first watch page.
        byte[] playlistOnlyNextBody = lengthDelimitedField(4, "PL6B3937A5D230E335".getBytes(StandardCharsets.UTF_8));
        GhostPlayPatch.processRequestHeaders(
                "https://youtubei.googleapis.com/youtubei/v1/next",
                sampleAuthHeaders(), playlistOnlyNextBody, true, false, false, false, false);

        byte[] restoredHolderBytes = restoreActions(holderBytes);
        assertNotSame(holderBytes, restoredHolderBytes);
        ToggleButtonViewModel restoredSave = Element.parseFrom(restoredHolderBytes)
                .getType().getComponentType().getModel().getVideoActionBarModel()
                .getVideoActionBarDataHolder().getVideoActionBarData()
                .getActions(0).getContent().getSaveButton()
                .getToggleButtonViewModel().getToggleButtonViewModel();
        assertEquals("YE7VzlLtp-4", restoredSave.getDefaultButtonViewModel().getButtonViewModel()
                .getOnTap().getInnertubeCommand().getAddToPlaylistEndpoint().getVideoId());

        // Legacy videoActionBarData (field 17) also restores for the same claimed video ID.
        Element legacyActionBar = wrapElement("video_action_bar.e", ElementModel.newBuilder()
                .setVideoActionBarModel(VideoActionBarModel.newBuilder().setVideoActionBarData(holderData))
                .build());
        byte[] restoredLegacyBytes = restoreActions(legacyActionBar.toByteArray());
        ToggleButtonViewModel restoredLegacySave = Element.parseFrom(restoredLegacyBytes)
                .getType().getComponentType().getModel().getVideoActionBarModel()
                .getVideoActionBarData().getActions(0).getContent().getSaveButton()
                .getToggleButtonViewModel().getToggleButtonViewModel();
        assertEquals("YE7VzlLtp-4", restoredLegacySave.getDefaultButtonViewModel().getButtonViewModel()
                .getOnTap().getInnertubeCommand().getAddToPlaylistEndpoint().getVideoId());

        // Unrelated video is untouched once the single pending watch slot is consumed.
        Element otherActionBar = wrapElement("video_action_bar.e", ElementModel.newBuilder()
                .setVideoActionBarModel(VideoActionBarModel.newBuilder()
                        .setVideoActionBarDataHolder(VideoActionBarDataHolder.newBuilder()
                                .setVideoActionBarData(VideoActionBarData.newBuilder()
                                        .addActions(VideoActionBarItem.newBuilder()
                                                .setContent(VideoActionBarItemContent.newBuilder()
                                                        .setSaveButton(AddToPlaylistButtonViewModel.newBuilder()
                                                                .setToggleButtonViewModel(ToggleButtonViewModelHolder.newBuilder()
                                                                        .setToggleButtonViewModel(signedOutToggleButton(
                                                                                signInCommandForWatch("otherVid99"), false)))))))))
                .build());
        byte[] otherBytes = otherActionBar.toByteArray();
        assertSame(otherBytes, restoreActions(otherBytes));

        // Non-comment /next continuations (related videos pagination, reload) must not allocate pending watch slots.
        byte[] relatedBody = continuationBody(watchNextContinuationToken("YE7VzlLtp-4", 0, true));
        byte[] reloadBody = continuationBody(watchNextContinuationToken("YE7VzlLtp-4", 1, true));
        GhostPlayPatch.processRequestHeaders(
                "https://youtubei.googleapis.com/youtubei/v1/next",
                sampleAuthHeaders(), relatedBody, true, false, false, false, false);
        GhostPlayPatch.processRequestHeaders(
                "https://youtubei.googleapis.com/youtubei/v1/next",
                sampleAuthHeaders(), reloadBody, true, false, false, false, false);
        assertSame(otherBytes, restoreActions(otherBytes));
    }

    @Test
    public void unwrapsOnlySignInAddToPlaylistSheetCommandsPreservingParams() throws Exception {
        // Real wire shape returned by YouTube /next and /search for Save to playlist menu items:
        // requestTemplate has panelId (field 2) and params (field 3, unknown to our schema).
        String params = "-gYNCgt4T1hvbFNRY0ViNA%3D%3D";
        byte[] requestTemplateBytes = concat(
                lengthDelimitedField(2, "PAadd_to_playlist".getBytes(StandardCharsets.UTF_8)),
                lengthDelimitedField(3, params.getBytes(StandardCharsets.UTF_8))
        );
        byte[] panelLoadingStrategyBytes = lengthDelimitedField(2, requestTemplateBytes);
        byte[] showSheetCommandBytes = lengthDelimitedField(1, panelLoadingStrategyBytes);
        byte[] clickTrackingBytes = lengthDelimitedField(2, "track-token".getBytes(StandardCharsets.UTF_8));
        byte[] nextEndpointBytes = concat(
                clickTrackingBytes,
                lengthDelimitedField(443434441, showSheetCommandBytes)
        );
        byte[] signInEndpointBytes = lengthDelimitedField(2, nextEndpointBytes);
        byte[] wrappedCommandBytes = lengthDelimitedField(49706687, signInEndpointBytes);

        // No menu is loaded without the account before any anonymous watch page or search request.
        assertFalse(GhostPlayPatch.hasAnonymousActivity());

        // Inactive Ghost search or already signed-out search is not loaded without the account.
        Map<String, String> authed = sampleAuthHeaders();
        assertSame(authed, GhostPlayPatch.processSearchHeaders(authed, false));
        assertFalse(GhostPlayPatch.hasAnonymousActivity());

        Map<String, String> signedOutHeaders = new LinkedHashMap<>();
        signedOutHeaders.put("Content-Type", "application/x-protobuf");
        GhostPlayPatch.processSearchHeaders(signedOutHeaders, true);
        assertFalse(GhostPlayPatch.hasAnonymousActivity());

        // Signed-in search anonymized by Ghost mode, even with no watch page loaded.
        Map<String, String> strippedSearch = GhostPlayPatch.processSearchHeaders(authed, true);
        assertFalse(strippedSearch.containsKey("Authorization"));
        assertTrue(GhostPlayPatch.hasAnonymousActivity());

        byte[] unwrapped = GhostPlayPatch.unwrapSignInSaveCommand(wrappedCommandBytes);
        assertNotNull(unwrapped);
        InnertubeCommand parsedUnwrapped = InnertubeCommand.parseFrom(unwrapped);
        assertFalse(parsedUnwrapped.hasSignInEndpoint());
        assertEquals("PAadd_to_playlist", parsedUnwrapped.getShowSheetCommand()
                .getPanelLoadingStrategy().getRequestTemplate().getPanelId());
        // Unknown fields (params and clickTrackingParams) must survive serialization intact.
        String unwrappedAscii = new String(unwrapped, StandardCharsets.ISO_8859_1);
        assertTrue(unwrappedAscii.contains(params));
        assertTrue(unwrappedAscii.contains("track-token"));

        // Also an anonymized watch page alone (without any search).
        GhostPlayPatch.resetForTests();
        byte[] nextBody = lengthDelimitedField(2, "YE7VzlLtp-4".getBytes(StandardCharsets.UTF_8));
        GhostPlayPatch.processRequestHeaders(
                "https://youtubei.googleapis.com/youtubei/v1/next",
                authed, nextBody, true, false, false, false, false);
        assertTrue(GhostPlayPatch.hasAnonymousActivity());

        // Direct (already unwrapped) PAadd_to_playlist command is untouched so execution does not recurse.
        assertNull(GhostPlayPatch.unwrapSignInSaveCommand(unwrapped));

        // Sign-in command for another panel or without nextEndpoint (such as Switch account) is untouched.
        byte[] otherPanelSignIn = InnertubeCommand.newBuilder()
                .setSignInEndpoint(SignInEndpoint.newBuilder()
                        .setNextEndpoint(InnertubeCommand.newBuilder()
                                .setShowSheetCommand(ShowSheetCommand.newBuilder()
                                        .setPanelLoadingStrategy(PanelLoadingStrategy.newBuilder()
                                                .setRequestTemplate(SheetRequestTemplate.newBuilder()
                                                        .setPanelId("PAother_panel"))))))
                .build().toByteArray();
        assertNull(GhostPlayPatch.unwrapSignInSaveCommand(otherPanelSignIn));

        byte[] accountSwitcherSignIn = InnertubeCommand.newBuilder()
                .setSignInEndpoint(SignInEndpoint.newBuilder())
                .build().toByteArray();
        assertNull(GhostPlayPatch.unwrapSignInSaveCommand(accountSwitcherSignIn));
    }
}
