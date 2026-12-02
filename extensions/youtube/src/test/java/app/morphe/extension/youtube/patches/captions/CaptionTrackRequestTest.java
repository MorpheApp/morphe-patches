package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;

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
import java.util.concurrent.atomic.AtomicInteger;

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
        assertEquals(List.of("continued", "next"),
                CaptionTrackRequest.parseLines(events).stream().map(CaptionTrackRequest.Line::text).toList());
    }

    @Test
    public void json3StyledFixtureRemainsTextOnlyForCopyTranscript() throws Exception {
        try (var input = getClass().getResourceAsStream("/captions/overlapping-styled.json3")) {
            var events = new JSONObject(new String(input.readAllBytes(), StandardCharsets.UTF_8))
                    .getJSONArray("events");
            var lines = CaptionTrackRequest.parseLines(events);
            assertEquals(List.of("Kuzey ◆kapısı", "Güney girişi"),
                    lines.stream().map(CaptionTrackRequest.Line::text).toList());
        }
    }

    @Test
    public void json3NormalizesLineEndingsAndInvalidDurations() throws Exception {
        JSONArray events = new JSONArray()
                .put(new JSONObject().put("tStartMs", 200).put("dDurationMs", -1)
                        .put("segs", new JSONArray()
                                .put(new JSONObject().put("utf8", "Hello\r"))
                                .put(new JSONObject().put("utf8", ""))
                                .put(new JSONObject().put("utf8", "\nworld"))));
        assertEquals(List.of(new CaptionTrackRequest.Line(200, 2000, "Hello world")),
                CaptionTrackRequest.parseLines(events));
    }
}
