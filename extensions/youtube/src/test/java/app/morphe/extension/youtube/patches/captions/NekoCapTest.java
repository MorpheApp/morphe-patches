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
        assertEquals(List.of(new NekoCap.Track("id1", "pl_PL", "Draża", true, 3)), tracks);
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
                NekoCap.readTracks(result, true).stream().map(NekoCap.Track::id).toList());
        assertEquals(List.of("plain"),
                NekoCap.readTracks(result, false).stream().map(NekoCap.Track::id).toList());
    }

    @Test
    public void normalizedContentRetainsSourceTimesAndOrder() throws Exception {
        var result = response(0, VIDEO, "id1", """
                {"tracks":[{"cues":[{"start":100,"end":340,"text":"One"}]},
                           {"cues":[{"start":220,"end":500,"text":"Deux"}]}]}
                """);
        var file = NekoCap.readCaption(result, VIDEO, "id1");
        assertNotNull(file);
        var timeline = file.timeline();
        assertEquals(List.of(100L, 220L, 340L), timeline.starts());
        assertEquals(List.of(220L, 340L, 500L), timeline.ends());
        assertEquals(List.of("One", "One\nDeux", "Deux"), timeline.text());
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
        assertEquals(List.of("One"), plain.timeline().text());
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
        assertEquals(List.of("One"), NekoCap.readCaption(result, VIDEO, "id1").timeline().text());
    }

    @Test
    public void samplesIndependentMediaClockInBothSeekDirections() {
        var timeline = new TimedCaptionCues.Timeline(List.of(100L, 500L), List.of(300L, 800L),
                List.of("First", "Second"));
        assertEquals(-1, NekoCapPlayback.cueAt(timeline, -1));
        assertEquals(-1, NekoCapPlayback.cueAt(timeline, 99));
        assertEquals(0, NekoCapPlayback.cueAt(timeline, 100));
        assertEquals(0, NekoCapPlayback.cueAt(timeline, 299));
        assertEquals(-1, NekoCapPlayback.cueAt(timeline, 300));
        assertEquals(1, NekoCapPlayback.cueAt(timeline, 500));
        assertEquals(-1, NekoCapPlayback.cueAt(timeline, 800));
        assertEquals(0, NekoCapPlayback.cueAt(timeline, 100));
    }

    @Test
    public void decodesNekoCapLzPayloadWithoutDroppingAssTags() throws Exception {
        // LZ-String 1.5.0 compressToBase64 fixture with Unicode and an animated ASS tag.
        byte[] encoded = java.util.Base64.getDecoder().decode(
                "NoZQxgTglgDgLgAgJIDsBmB7AugKACpRwA2ApgFwIBaAhoD6AAz4EKAg4IAKCnpoDTmgeVE7ACiANxIo4AZ1wARKNSIYA5gFdyCAAwAaFWRWbtAOm0atOgCz71EkmmoKicNRofq1AbwA6AWwxCAFAEZ1AEzqAOzqABwqAJQAvngkonA4QA==");
        String script = new String(NekoCapAssData.decode(encoded), java.nio.charset.StandardCharsets.UTF_8);
        assertEquals("""
                [Script Info]
                Title: Zażółć 日本語
                [Events]
                Dialogue: 0,0:00:00.00,0:00:04.00,Default,,0,0,0,,{\\move(10,20,70,80)}Test
                """, script);
        assertThrows(java.io.IOException.class,
                () -> NekoCapAssData.decode(java.util.Arrays.copyOf(encoded, 20)));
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
}
