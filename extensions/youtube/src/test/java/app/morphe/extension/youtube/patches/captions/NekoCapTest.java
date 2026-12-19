/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class NekoCapTest {
    private static final String VIDEO = "i8XnOZgtE34";

    @Test
    public void discoveryKeepsAttributionAndRejectsInvalidAndDuplicateIds() throws Exception {
        var tracks = NekoCap.readTracks(new JSONArray("""
                [
                  {"id":"id1","languageCode":"pl_PL","captionerName":"Draża","verified":true,"likes":3},
                  {"id":"id1","languageCode":"en","captionerName":"Duplicate"},
                  {"id":"../bad","languageCode":"en"}
                ]
                """), true);
        assertEquals(List.of(new NekoCap.Track("id1", "pl_PL", "Draża", true, 3)), tracks.tracks());
    }

    @Test
    public void advancedTracksAreListedOnlyWhenAssIsSupported() throws Exception {
        var result = new JSONArray("""
                [
                  {"id":"plain","languageCode":"en","captionerName":"A"},
                  {"id":"advanced","languageCode":"en","captionerName":"B","advanced":true}
                ]
                """);
        assertEquals(List.of("plain", "advanced"),
                NekoCap.readTracks(result, true).tracks().stream().map(NekoCap.Track::id).toList());
        assertEquals(List.of("plain"),
                NekoCap.readTracks(result, false).tracks().stream().map(NekoCap.Track::id).toList());
    }

    @Test
    public void menuShowsProgressAndActionsButNoEmptyRows() {
        var active = new NekoCap.Track("id1", "en", "Author", false, 1);
        for (var state : NekoCap.Availability.values()) {
            var choice = new NekoCap.Choice(null, null, state, List.of());
            assertEquals(state.name(), switch (state) {
                case FOUND, FAILED, CHECKING -> true;
                case INACTIVE, EMPTY, UNSUPPORTED -> false;
            }, choice.visible());
            assertEquals(state.name(), state == NekoCap.Availability.FOUND || state == NekoCap.Availability.FAILED,
                    choice.canOpen());
            var selected = new NekoCap.Choice(null, active, state, List.of());
            assertTrue(selected.visible());
            assertTrue(selected.canOpen());
        }
    }

    @Test
    public void distinguishesEmptyCatalogFromUnavailablePublicFormat() throws Exception {
        var advanced = new JSONArray("[{\"id\":\"id1\",\"languageCode\":\"en\",\"advanced\":true}]");
        assertEquals(NekoCap.Availability.UNSUPPORTED, NekoCap.readTracks(advanced, false).availability());
        assertEquals(NekoCap.Availability.FOUND, NekoCap.readTracks(advanced, true).availability());
        assertEquals(NekoCap.Availability.EMPTY, NekoCap.readTracks(new JSONArray(), false).availability());
        advanced.getJSONObject(0).put("privacy", 1);
        assertEquals(NekoCap.Availability.EMPTY, NekoCap.readTracks(advanced, false).availability());
    }

    @Test
    public void normalizedContentRetainsSourceTimesAndOrder() throws Exception {
        var result = response(0, VIDEO, "id1", """
                {"tracks":[{"cues":[{"start":100,"end":340,"text":"One"}]},
                           {"cues":[{"start":220,"end":500,"text":"Deux"}]}]}
                """);
        var file = NekoCap.readCaption(result, VIDEO, "id1");
        assertNotNull(file);
        assertEquals(List.of(new CaptionInterval.Text(100, 220, "One"),
                new CaptionInterval.Text(220, 340, "One\nDeux"),
                new CaptionInterval.Text(340, 500, "Deux")), file.intervals);
    }

    @Test
    public void missingAssLibraryDoesNotPreventPlainCaptionParsing() throws Exception {
        var unavailable = assertThrows(NekoCap.LoadRejected.class,
                () -> NekoCapAssLayer.open(new byte[0]));
        assertEquals(NekoCap.Rejection.RAW_FORMAT, unavailable.reason);

        var plain = NekoCap.readCaption(response(0, VIDEO, "id1",
                """
                {"tracks":[{"cues":[{"start":100,"end":340,"text":"One"}]}]}
                """), VIDEO, "id1");
        assertEquals(List.of(new CaptionInterval.Text(100, 340, "One")), plain.intervals);
    }

    @Test
    public void refusesMismatchedPrivateAdvancedAndInvalidTimes() throws Exception {
        String plain = """
                {"tracks":[{"cues":[{"start":100,"end":340,"text":"One"}]}]}
                """;
        assertRejected(NekoCap.Rejection.PRIVACY, response(1, VIDEO, "id1", plain));
        assertRejected(NekoCap.Rejection.VIDEO_ID, response(0, "other", "id1", plain));
        assertRejected(NekoCap.Rejection.TRACK_ID, response(0, VIDEO, "id2", plain));
        assertRejected(NekoCap.Rejection.CUE, response(0, VIDEO, "id1", plain.replace("340", "340.5")));
        assertRejected(NekoCap.Rejection.CUE, response(0, VIDEO, "id1", plain.replace("340", "99")));
    }

    @Test
    public void distinguishesRawAssFromAnEmptyPlainTextResponse() throws Exception {
        var result = response(0, VIDEO, "id1", "{\"tracks\":[]}");
        assertRejected(NekoCap.Rejection.EMPTY, result);
        result.put("rawCaption", "{\"type\":\"ass\",\"data\":\"\"}");
        result.put("rawCaptionUrl", "https://example.test/file.ass");
        assertRejected(NekoCap.Rejection.RAW_FORMAT, result);
    }

    @Test
    public void advancedMetadataAloneDoesNotRejectPlainText() throws Exception {
        var result = response(0, VIDEO, "id1", """
                {"tracks":[{"cues":[{"start":100,"end":340,"text":"One"}]}]}
                """);
        result.put("advanced", true);
        result.put("rawCaptionUrl", "");
        assertEquals(List.of(new CaptionInterval.Text(100, 340, "One")), NekoCap.readCaption(result, VIDEO, "id1").intervals);
    }

    @Test
    public void samplesIndependentMediaClockInBothSeekDirections() {
        var timeline = TimedCaptionCues.fromCues(List.of(new CaptionInterval.Text(100, 300, "First"),
                new CaptionInterval.Text(500, 800, "Second")));
        assertNotNull(timeline);
        assertEquals(-1, timeline.cueAt(-1));
        assertEquals(-1, timeline.cueAt(99));
        assertEquals(0, timeline.cueAt(100));
        assertEquals(0, timeline.cueAt(299));
        assertEquals(-1, timeline.cueAt(300));
        assertEquals(1, timeline.cueAt(500));
        assertEquals(-1, timeline.cueAt(800));
        assertEquals(0, timeline.cueAt(100));
    }

    @Test
    public void simultaneousEndsReleaseAllEightSlotsBeforeStarts() {
        var input = new ArrayList<CaptionInterval.Text>();
        for (int i = 0; i < 8; i++) {
            input.add(new CaptionInterval.Text(100, 200, "B" + i));
            input.add(new CaptionInterval.Text(0, 100, "A" + i));
        }
        var file = TimedCaptionCues.fromCues(input);
        assertNotNull(file);
        assertEquals(2, file.intervals.size());
        assertEquals("A0\nA1\nA2\nA3\nA4\nA5\nA6\nA7", file.intervals.get(file.cueAt(99)).text());
        assertEquals("B0\nB1\nB2\nB3\nB4\nB5\nB6\nB7", file.intervals.get(file.cueAt(100)).text());
        input.add(new CaptionInterval.Text(99, 101, "ninth"));
        org.junit.Assert.assertNull(TimedCaptionCues.fromCues(input));
    }

    @Test
    public void orderedIntervalsSnapshotInputAndOverlapStillEnforcesTheExpandedBudget() {
        var input = new ArrayList<CaptionInterval.Text>();
        long end = Integer.MAX_VALUE - 600_000L;
        input.add(new CaptionInterval.Text(end - 1, end, "last"));
        var file = TimedCaptionCues.fromCues(input);
        assertNotNull(file);
        input.clear();
        assertEquals(0, file.cueAt(end - 1));
        assertEquals(-1, file.cueAt(end));
        String text = "x".repeat(1000);
        for (int i = 0; i < 300; i++) input.add(new CaptionInterval.Text(i, i + 8, text));
        org.junit.Assert.assertNull(TimedCaptionCues.fromCues(input));
    }

    @Test public void acceptsOnlyClosedShortEndWithIndependentTransportLength() throws Exception {
        byte[] raw = java.util.Base64.getDecoder().decode(
                "NoZQxgTglgDgLgAgJIDsBmB7AugKHNeAFQE8YBTALgQDcAWAOgAZGBqHABQBsBDYgJTIBnABpUAbLUYce/IQE0qAZjFTgAUWpkUcQbgBiGCAFtucKgBleZCABoEIONwhw7alABM7D4pzJ2ActxGfggAsk4A5lAo5nbhEFEofHGR0QBqrmhoZGAuCIRkAB5wOAAiUNycGBEArpQIjDaMFMwtAIxMjc2tjABMnTalZGjcNZwuTZONNiBBML4IbQjCOEA==");
        var loaded = NekoCapAssData.decode(raw, raw.length);
        assertTrue(loaded.shortTerminator());
        assertTrue(new String(loaded.script(), java.nio.charset.StandardCharsets.UTF_8).endsWith("Sample 1 X\n"));
        assertThrows(java.io.IOException.class, () -> NekoCapAssData.decode(raw, -1));
        assertThrows(java.io.IOException.class, () -> NekoCapAssData.decode(raw, raw.length + 1));
        for (int i = 1; i < raw.length; i++) {
            byte[] prefix = java.util.Arrays.copyOf(raw, i);
            assertThrows(java.io.IOException.class, () -> NekoCapAssData.decode(prefix, prefix.length));
        }
    }

    @Test
    public void decodesNekoCapLzPayloadWithoutDroppingAssTags() throws Exception {
        // LZ-String 1.5.0 compressToBase64 fixture with Unicode and an animated ASS tag.
        byte[] encoded = java.util.Base64.getDecoder().decode(
                "NoZQxgTglgDgLgAgJIDsBmB7AugKACpRwA2ApgFwIBaAhoD6AAz4EKAg4IAKCnpoDTmgeVE7ACiANxIo4AZ1wARKNSIYA5gFdyCAAwAaFWRWbtAOm0atOgCz71EkmmoKicNRofq1AbwA6AWwxCAFAEZ1AEzqAOzqABwqAJQAvngkonA4QA==");
        String script = new String(NekoCapAssData.decode(encoded, -1).script(), java.nio.charset.StandardCharsets.UTF_8);
        assertEquals("""
                [Script Info]
                Title: Zażółć 日本語
                [Events]
                Dialogue: 0,0:00:00.00,0:00:04.00,Default,,0,0,0,,{\\move(10,20,70,80)}Test
                """, script);
        assertThrows(java.io.IOException.class,
                () -> NekoCapAssData.decode(java.util.Arrays.copyOf(encoded, 20), -1));
    }

    @Test
    public void acceptsOnlyTheExpectedHttpsFileOriginAndPath() {
        var origin = "https://meow.nekocap.com";
        assertTrue(NekoCapAssData.allowedUrl(java.net.URI.create(origin + "/parse/files/nekocap042/x-file")));
        for (String invalid : List.of("http://meow.nekocap.com/parse/files/nekocap042/x",
                "https://example.test/parse/files/nekocap042/x", origin + "/parse/files/another/x",
                origin + "/parse/files/nekocap042/..", origin + "/parse/files/nekocap042/%2e%2e",
                origin + "/parse/files/nekocap042/x?redirect=1")) {
            assertFalse(invalid, NekoCapAssData.allowedUrl(java.net.URI.create(invalid)));
        }
    }

    private static void assertRejected(NekoCap.Rejection reason, JSONObject result) {
        assertEquals(reason, assertThrows(NekoCap.LoadRejected.class,
                () -> NekoCap.readCaption(result, VIDEO, "id1")).reason);
    }

    private static JSONObject response(int privacy, String video, String id, String content) throws Exception {
        return new JSONObject().put("status", "success").put("caption", new JSONObject()
                .put("privacy", privacy).put("videoSource", "0").put("objectId", id)
                .put("videoId", video).put("content", content));
    }

    @Test public void rejectedAndUnsupportedRowsDoNotConsumeThePublicCatalog() throws Exception {
        JSONArray rows = new JSONArray();
        for (int i = 0; i < 64; i++) rows.put(new JSONObject().put("id", "n" + i)
                .put("languageCode", "en").put("advanced", true));
        for (Object rejected : List.of(true, 1, "1", "unknown")) {
            rows.put(new JSONObject().put("id", "r" + rows.length())
                    .put("languageCode", "de").put("rejected", rejected));
        }
        rows.put(new JSONObject().put("id", "final").put("languageCode", "de").put("rejected", 0));
        assertEquals(List.of("final"), NekoCap.readTracks(rows, false).tracks().stream().map(NekoCap.Track::id).toList());
        assertEquals(64, NekoCap.readTracks(rows, true).tracks().size());
    }
}
