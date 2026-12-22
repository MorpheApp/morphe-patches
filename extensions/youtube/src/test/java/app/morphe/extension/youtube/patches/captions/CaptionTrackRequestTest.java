/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.shared.requests.Requester;

public class CaptionTrackRequestTest {
    @After
    public void restoreConnectionProvider() {
        Requester.setConnectionProvider(null);
    }

    @Test
    public void unverifiedCaptionDestinationNeverOpensAConnection() {
        AtomicInteger opens = new AtomicInteger();
        Requester.setConnectionProvider(url -> {
            opens.incrementAndGet();
            throw new IOException("Unexpected caption request");
        });

        assertThrows(IOException.class, () ->
                CaptionTrackRequest.openTimedText("https://example.org/api/timedtext?v=abcdefghijk"));
        assertEquals(0, opens.get());
    }

    @Test
    public void exportDistinguishesLiteralReplacementFromInvalidUtf8() throws Exception {
        byte[] body = """
                {"events":[{"tStartMs":1,"dDurationMs":200,"segs":[{"utf8":"A�B"}]}]}
                """.getBytes(StandardCharsets.UTF_8);
        var reply = new HttpURLConnection(new URL("https://www.youtube.com/api/timedtext")) {
            @Override public void connect() {}
            @Override public void disconnect() {}
            @Override public boolean usingProxy() { return false; }
            @Override public int getResponseCode() { return HTTP_OK; }
            @Override public ByteArrayInputStream getInputStream() { return new ByteArrayInputStream(body); }
        };
        assertEquals("A�B", CaptionTrackRequest.fetchLines(reply, true).get(0).text());
        for (int i = 0; i < body.length; i++) {
            if (body[i] == (byte) 0xEF) body[i] = (byte) 0xFF;
        }
        assertThrows(java.nio.charset.CharacterCodingException.class,
                () -> CaptionTrackRequest.fetchLines(reply, true));
        assertEquals(1, CaptionTrackRequest.fetchLines(reply, false).size());
    }

    @Test
    public void verifiedCaptionRequestDoesNotFollowRedirects() throws Exception {
        var reply = new HttpURLConnection(new URL("https://www.youtube.com/api/timedtext")) {
            @Override public void connect() {}
            @Override public void disconnect() {}
            @Override public boolean usingProxy() { return false; }
            @Override public int getResponseCode() { return HTTP_OK; }
            @Override public ByteArrayInputStream getInputStream() {
                return new ByteArrayInputStream("{\"events\":[]}".getBytes(StandardCharsets.UTF_8));
            }
        };
        Requester.setConnectionProvider(url -> {
            assertEquals("https://www.youtube.com/api/timedtext?v=abcdefghijk&fmt=json3", url.toString());
            return reply;
        });

        CaptionTrackRequest.openTimedText("https://www.youtube.com/api/timedtext?v=abcdefghijk");
        assertFalse(reply.getInstanceFollowRedirects());
    }

    @Test
    public void json3KeepsTextAppendsAndSkipsMalformedEvents() throws Exception {
        JSONArray events = new JSONArray("""
                [{"tStartMs":1000,"aAppend":1,"segs":[{"utf8":"continued"}]},
                 3,
                 {"tStartMs":2000,"aAppend":1,"segs":[{"utf8":"\\n"}]},
                 {"tStartMs":3000,"segs":[null,{"utf8":"next"}]}]
                """);
        assertEquals(java.util.List.of("continued", "next"),
                CaptionTrackRequest.parseLines(events).stream().map(CaptionTrackRequest.Line::text).toList());
    }

    @Test
    public void json3StyledFixtureRemainsTextOnlyForCopyTranscript() throws Exception {
        try (var input = getClass().getResourceAsStream("/captions/overlapping-styled.json3")) {
            var events = new JSONObject(new String(input.readAllBytes(), StandardCharsets.UTF_8))
                    .getJSONArray("events");
            var lines = CaptionTrackRequest.parseLines(events);
            assertEquals(java.util.List.of("Kuzey ◆kapısı", "Güney girişi"),
                    lines.stream().map(CaptionTrackRequest.Line::text).toList());
        }
    }

    @Test
    public void json3PreservesTextAndNormalizesLineEndingsAndInvalidDurations() throws Exception {
        JSONArray events = new JSONArray()
                .put(new JSONObject().put("tStartMs", 200).put("dDurationMs", -1)
                        .put("segs", new JSONArray()
                                .put(new JSONObject().put("utf8", "Hello\r"))
                                .put(new JSONObject().put("utf8", ""))
                                .put(new JSONObject().put("utf8", "\nworld"))))
                .put(new JSONObject().put("tStartMs", Long.MAX_VALUE - 1).put("dDurationMs", 10)
                        .put("segs", new JSONArray().put(new JSONObject().put("utf8", "Overflow"))));
        assertEquals(java.util.List.of(new CaptionTrackRequest.Line(200, 2000, "Hello world")),
                CaptionTrackRequest.parseLines(events));
    }

    @Test
    public void json3DoesNotTruncateOrWrapTimestamps() throws Exception {
        JSONArray events = new JSONArray("""
                [{"tStartMs":1.75,"segs":[{"utf8":"fractional start"}]},
                 {"tStartMs":18446744073709551616,"segs":[{"utf8":"out of range"}]},
                 {"tStartMs":"200","dDurationMs":2.75,"segs":[{"utf8":"default duration"}]},
                 {"tStartMs":300,"dDurationMs":40,"segs":[{"utf8":"valid duration"}]}]
                """);
        assertEquals(java.util.List.of(new CaptionTrackRequest.Line(200, 2000, "default duration"),
                        new CaptionTrackRequest.Line(300, 40, "valid duration")),
                CaptionTrackRequest.parseLines(events));
    }

    @Test
    public void independentTimedTextRequestDoesNotReplayHeadersFromAnotherAccount() throws Exception {
        Map<String, String> previous = AuthUtils.getRequestHeader();
        var authorization = AuthUtils.class.getDeclaredField("authorization");
        var visitor = AuthUtils.class.getDeclaredField("visitorId");
        var incognito = AuthUtils.class.getDeclaredField("incognitoStatus");
        authorization.setAccessible(true);
        visitor.setAccessible(true);
        incognito.setAccessible(true);
        boolean previousIncognito = incognito.getBoolean(null);
        try {
            AuthUtils.setRequestHeaders("https://www.youtube.com", Map.of(
                    "Authorization", "synthetic-test-auth", "X-Goog-Visitor-Id", "synthetic-visitor"));
            AuthUtils.setPageId("synthetic-page");
            AuthUtils.setIncognitoStatus(false);
            var reply = new HttpURLConnection(new URL("https://www.youtube.com/api/timedtext")) {
                @Override public void connect() {}
                @Override public void disconnect() {}
                @Override public boolean usingProxy() { return false; }
                @Override public int getResponseCode() { return HTTP_OK; }
                @Override public ByteArrayInputStream getInputStream() {
                    return new ByteArrayInputStream("{\"events\":[]}".getBytes(StandardCharsets.UTF_8));
                }
            };
            Requester.setConnectionProvider(url -> reply);
            assertEquals("synthetic-test-auth", AuthUtils.getRequestHeader().get("Authorization"));
            assertEquals(java.util.List.of(), CaptionTrackRequest.fetchLines(CaptionTrackRequest.openTimedText(
                    "https://www.youtube.com/api/timedtext?v=abcdefghijk"), false));
            assertEquals(java.util.Set.of("User-Agent"), reply.getRequestProperties().keySet());
        } finally {
            authorization.set(null, previous.get("Authorization"));
            visitor.set(null, previous.get("X-Goog-Visitor-Id"));
            AuthUtils.setPageId(previous.get("X-Goog-PageId"));
            AuthUtils.setIncognitoStatus(previousIncognito);
        }
    }

    @Test
    public void exportKeepsSourceLineBreaksAndDoesNotSynthesizeDuration() throws Exception {
        var events = new JSONArray("""
                [{"tStartMs":125,"dDurationMs":375,"segs":[{"utf8":"漢字\\n"},{"utf8":"Türkçe"}]},
                 {"tStartMs":500,"segs":[{"utf8":"No duration"}]}]
                """);
        assertEquals(List.of(new CaptionTrackRequest.Line(125, 375, "漢字\nTürkçe"),
                        new CaptionTrackRequest.Line(500, 0, "No duration")),
                CaptionTrackRequest.parseExport("{\"events\":" + events + "}"));
        assertEquals("漢字 Türkçe", CaptionTrackRequest.parseLines(events).get(0).text());
    }

    @Test public void exportRetainsUntimedSpeechOnlyInSourceMode() throws Exception {
        var events = new JSONArray("[{\"segs\":[{\"utf8\":\"untimed\"}]}]");
        assertEquals("untimed", CaptionTrackRequest.parseExport("{\"events\":" + events + "}").get(0).text());
        assertTrue(CaptionTrackRequest.parseLines(events).isEmpty());
    }

    @Test public void exportParsesOneEventAtATimeWithoutChangingTextOrClock() throws Exception {
        var events = new JSONArray("""
                [{"tStartMs":40,"dDurationMs":60,"segs":[{"utf8":"我\\n"},{"utf8":"👩‍💻"}]},
                 null, {"tStartMs":"41","aAppend":1,"segs":[{"utf8":"[music]"}]},
                 {"segs":[{"utf8":"untimed"}]}]
                """);
        String payload = " { \"metadata\" : [ { \"events\": [] } ], \"events\" : " + events + ", \"tail\":true } ";
        assertEquals(List.of(new CaptionTrackRequest.Line(40, 60, "我\n👩‍💻"),
                        new CaptionTrackRequest.Line(41, 0, "[music]"),
                        new CaptionTrackRequest.Line(-1, 0, "untimed")),
                CaptionTrackRequest.parseExport(payload));
        assertTrue(CaptionTrackRequest.parseExport("{\"events\": [ ] }").isEmpty());
        for (String invalid : List.of("{\"events\":[{}", "{\"events\":[],\"events\":[]}", "{\"events\":[]}x"))
            assertThrows(org.json.JSONException.class, () -> CaptionTrackRequest.parseExport(invalid));
    }

    @Test public void exportNeverReportsAPartialDocumentForMalformedTextRows() throws Exception {
        String first = "{\"tStartMs\":0,\"dDurationMs\":600,\"segs\":[{\"utf8\":\"start\"}]}";
        for (String invalid : List.of(
                "{\"segs\":{\"utf8\":\"lost text\"}}",
                "{\"segs\":[{\"utf8\":\"ok\"},\"another word\"]}",
                "{\"segs\":[{\"utf8\":123}]}",
                "\"unexpected speech\"")) {
            String payload = "{\"events\":[" + first + "," + invalid + "]}";
            assertThrows(org.json.JSONException.class, () -> CaptionTrackRequest.parseExport(payload));
        }
        // Null slots and positioning events contain no dialogue.
        assertEquals(1, CaptionTrackRequest.parseExport(
                "{\"events\":[null,{\"wWinId\":2},{\"segs\":[null]}," + first + "]}").size());
    }
}
