/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONArray;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.ProtocolException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

public class CaptionBlockTranslatorTest {
    private static List<String> request(CaptionSession.Translator provider, String from, String to,
                                        List<String> texts) throws IOException {
        return request(provider, from, to, texts, () -> true);
    }

    private static List<String> request(CaptionSession.Translator provider, String from, String to,
                                        List<String> texts, BooleanSupplier active) throws IOException {
        var result = provider.translateBatch(from, to, texts, active, () -> true, ignored -> {});
        assertNull(result.failures());
        return result.values();
    }

    private static class Reply extends HttpURLConnection {
        final byte[] bytes;
        final ByteArrayOutputStream sent = new ByteArrayOutputStream();
        boolean closed, disconnected, outputClosed;
        String retry, redirect, date;
        final Map<String, String> headers = new HashMap<>();
        public void setRequestProperty(String name, String value) { headers.put(name, value); super.setRequestProperty(name, value); }
        Reply(int status, String body) throws Exception {
            super(new URL("https://test.invalid")); responseCode = status;
            bytes = body.getBytes(StandardCharsets.UTF_8);
        }
        public void connect() {}
        public boolean usingProxy() { return false; }
        public void disconnect() { disconnected = true; }
        public int getResponseCode() throws IOException { return responseCode; }
        public String getHeaderField(String key) { return "Retry-After".equals(key) ? retry : "Location".equals(key) ? redirect : "Date".equals(key) ? date : null; }
        public InputStream getInputStream() { return new ByteArrayInputStream(bytes) {
            public void close() throws IOException { closed = true; super.close(); }
        }; }
        public InputStream getErrorStream() { return getInputStream(); }
        public OutputStream getOutputStream() { return new FilterOutputStream(sent) {
            public void close() throws IOException { outputClosed = true; super.close(); }
        }; }
    }
    private static class Fixture {
        final Deque<Reply> replies = new ArrayDeque<>();
        final List<String> urls = new ArrayList<>();
        long now;
        Runnable onPause = () -> {};
        final CaptionBlockTranslator transport = new CaptionBlockTranslator(url -> {
            urls.add(url);
            if (replies.isEmpty()) throw new IOException("Unexpected request");
            return replies.remove();
        }, new CaptionBlockTranslator.Clock() {
            public long millis() { return now; }
            public void pause(long millis) { now += millis; onPause.run(); }
        });
        final CaptionSession.Translator translator = transport.forDocument(() -> true);
        Reply add(int code, String body) throws Exception {
            Reply r = new Reply(code, body); replies.add(r); return r;
        }
        List<String> translate(String... texts) throws IOException {
            return request(translator, "en", "de", Arrays.asList(texts));
        }

        CaptionSession.TranslationBatch batch(String... texts) throws IOException {
            return translator.translateBatch("en", "de", Arrays.asList(texts), () -> true, () -> true, ignored -> {});
        }

        CaptionSession.Failure assertFailed(String... texts) throws IOException {
            var result = batch(texts);
            assertEquals(Collections.nCopies(texts.length, null), result.values());
            assertNotNull(result.failures());
            assertEquals(texts.length, result.failures().length);
            for (var failure : result.failures()) assertNotNull(failure);
            return result.failures()[0];
        }
    }
    static String ms(String... values) throws Exception {
        JSONArray out = new JSONArray();
        for (String value : values) out.put(new org.json.JSONObject().put("translations",
                new JSONArray().put(new org.json.JSONObject().put("text", value).put("to", "de"))));
        return out.toString();
    }
    static String google(String value) {
        return new JSONArray().put(new JSONArray().put(value)).toString();
    }
    @Test public void bothActiveTranslationsPrecedeLookAheadWithoutExtraRequests() throws Exception {
        var f = new Fixture();
        var cues = new ArrayList<CaptionInterval.Text>();
        for (int i = 0; i < 5; i++) cues.add(new CaptionInterval.Text(i * 3000, i * 3000 + 3000, "line" + i));
        for (String text : List.of("eins", "bir", "zwei", "drei", "vier", "fünf", "iki", "üç", "dört", "beş")) {
            f.replies.add(new Reply(200, google(text)) {
                @Override public void connect() { f.now += 400; }
            });
        }
        List<Long> visible = new ArrayList<>();
        var session = new CaptionSession(cues, "en", "de", "tr", f.transport.forDocument(() -> true),
                Runnable::run, current -> {
                    if (f.now >= 3000) return;
                    var sample = current.snapshot(f.now);
                    if (sample.complete) {
                        assertEquals("eins", sample.primary);
                        assertEquals("bir", sample.secondary);
                        visible.add(f.now);
                    }
                }, ignored -> fail(), () -> f.now, true, true);
        session.snapshot(0);
        session.demand(0, 1);
        assertEquals(Long.valueOf(800), visible.get(0));
        assertEquals(10, f.urls.size());
        assertEquals("vier", session.snapshot(9000).primary);
        assertEquals("dört", session.snapshot(9000).secondary);
    }

    @Test public void googleCooldownKeepsBothMicrosoftBatchesIntact() throws Exception {
        var f = new Fixture();
        f.add(429, "limited").retry = "60";
        f.add(200, ms("vorher"));
        f.translate("prior");
        f.add(200, ms("eins", "zwei"));
        f.add(200, ms("bir", "iki").replace("\"de\"", "\"tr\""));
        var cues = List.of(new CaptionInterval.Text(0, 3000, "one"), new CaptionInterval.Text(3000, 6000, "two"));
        var session = new CaptionSession(cues, "en", "de", "tr", f.transport.forDocument(() -> true),
                Runnable::run, ignored -> {}, ignored -> fail(), true, true);
        session.demand(0, 1);
        assertEquals("eins", session.snapshot(100).primary);
        assertEquals("iki", session.snapshot(3500).secondary);
        assertEquals(4, f.urls.size());
    }

    @Test public void refusalIsIndependentOfPrefetchAndDuplicates() throws Exception {
        var f = new Fixture();
        f.add(403, "").retry = "60";
        f.add(403, "").retry = "60";
        var batch = f.translator.translateBatch("en", "de", List.of("a", "b", "a"), () -> true, () -> true,
                ignored -> fail("No result"));
        assertFalse(batch.failures()[0].retryable);
        assertTrue(batch.failures()[1].retryable);
        assertTrue(batch.failures()[0] == batch.failures()[2]);
        var deferred = f.translator.translateBatch("en", "de", List.of("c"), () -> true, () -> true,
                ignored -> fail("No result"));
        assertTrue(deferred.failures()[0].deferred);
        assertEquals(2, f.urls.size());
    }

    @Test public void bothProvidersCoolingDownShowSourceAndRecoverAtTheExistingDeadline() throws Exception {
        var f = new Fixture();
        f.add(429, "").retry = "60";
        f.add(429, "").retry = "60";
        f.translator.translateBatch("en", "de", List.of("prior"), () -> true, () -> true, ignored -> fail());
        var session = new CaptionSession(List.of(new CaptionInterval.Text(0, 3000, "one")),
                "en", "de", "fr", f.translator, Runnable::run, ignored -> {}, ignored -> {}, () -> f.now, true, true);
        session.demand(0, 1);
        assertEquals("one", session.snapshot(0).primary);
        assertTrue(session.observe(-1).sample().sourceFallback);
        assertEquals(2, f.urls.size());
        var retry = session.observe(-1).retry();
        assertNotNull(retry);
        assertFalse(session.retry(retry));
        f.now = retry.deadline();
        f.add(200, google("eins"));
        f.add(200, google("un"));
        session.demand(0, 1);
        var ready = session.snapshot(0, true);
        assertEquals("eins", ready.primary);
        assertEquals("un", ready.secondary);
        assertEquals(4, f.urls.size());
    }

    @Test public void committedSeekYieldsBetweenSerialSendsAndKeepsCompletedText() throws Exception {
        var f = new Fixture();
        var cues = List.of(new CaptionInterval.Text(0, 3000, "one"),
                new CaptionInterval.Text(3000, 6000, "two"),
                new CaptionInterval.Text(6000, 9000, "three"),
                new CaptionInterval.Text(90000, 93000, "landing"));
        var session = new CaptionSession(cues, "en", "en", "de", f.translator,
                Runnable::run, ignored -> {}, ignored -> fail(), () -> f.now, true, true);
        f.replies.add(new Reply(200, google("eins")) {
            @Override public int getResponseCode() {
                session.demand(90000, 1);
                session.snapshot(90000);
                return 200;
            }
        });
        var next = f.add(200, google("Ziel"));
        f.add(200, google("zwei"));
        f.add(200, google("drei"));
        session.demand(0, 1);
        assertEquals(2, f.urls.size());
        assertTrue(next.sent.toString(StandardCharsets.UTF_8).contains("landing"));
        assertEquals("Ziel", session.snapshot(90400).secondary);

        session.demand(0, 1);
        assertEquals(4, f.urls.size());
        assertEquals("eins", session.snapshot(0).secondary);
        assertEquals("zwei", session.snapshot(3000).secondary);
        assertEquals("drei", session.snapshot(6000).secondary);
    }

    @Test public void seekBeforeProviderFallbackRetainsCooldownWithoutSendingTheOldBatch() throws Exception {
        var f = new Fixture();
        var cues = List.of(new CaptionInterval.Text(0, 3000, "one"),
                new CaptionInterval.Text(3000, 6000, "two"),
                new CaptionInterval.Text(90000, 93000, "landing"));
        var session = new CaptionSession(cues, "en", "de", null, f.translator,
                Runnable::run, ignored -> {}, ignored -> fail(), () -> f.now, true, true);
        Reply first = new Reply(429, "") {
            @Override public int getResponseCode() {
                session.demand(90000, 1);
                return 429;
            }
        };
        first.retry = "60";
        f.replies.add(first);
        var landing = f.add(200, ms("Ziel"));
        var returned = f.add(200, ms("eins", "zwei"));
        session.demand(0, 1);
        assertEquals("[\"landing\"]", landing.sent.toString(StandardCharsets.UTF_8));
        assertEquals("Ziel", session.snapshot(90000).primary);
        session.demand(100, 1);
        assertEquals("[\"one\",\"two\"]", returned.sent.toString(StandardCharsets.UTF_8));
        assertEquals("eins", session.snapshot(100).primary);
        assertEquals("zwei", session.snapshot(3100).primary);
        assertEquals(3, f.urls.size());
    }

    @Test public void activeCompanionIsPublishedWithoutSplittingFallback() throws Exception {
        var f = new Fixture();
        f.add(200, google("eins"));
        f.add(503, "");
        f.add(503, "");
        f.add(200, ms("zwei", "drei"));
        var published = new ArrayList<Integer>();
        var session = new CaptionSession(List.of(new CaptionInterval.Text(0, 3000, "one"),
                new CaptionInterval.Text(3000, 6000, "two"), new CaptionInterval.Text(6000, 9000, "three")),
                "en", "en", "de", f.translator, Runnable::run,
                s -> {
                    assertEquals("eins", s.snapshot(400).secondary);
                    published.add(f.urls.size());
                }, ignored -> fail("Unexpected failure"), true, true);
        session.snapshot(0);
        session.demand(0, 1);
        assertEquals(List.of(1, 4), published);
        assertEquals("drei", session.snapshot(6000).secondary);
    }

    @Test public void providerHandoffRequiresTheSameLiveSourceAndRequest() {
        var request = new CaptionTracks.NativeRequest(null, new WeakReference<>(new Object()));
        var other = new CaptionTracks.NativeRequest(null, new WeakReference<>(new Object()));
        String body = StableCaptionBlockPolicyTest.p(1000, 3500, "<s>Same words</s>");
        var captured = new CaptionTracks.Captured(null, StableCaptionBlockPolicyTest.policy(body), null);
        var reparsed = new CaptionTracks.Captured(null, StableCaptionBlockPolicyTest.policy(body), null);
        var reference = new WeakReference<>(captured);
        var receipt = new CaptionTracks.AcceptedSource(request, reference, new Fixture().transport.forDocument(() -> true));

        assertTrue(receipt.matches(request, captured));
        assertFalse(receipt.matches(other, captured));
        assertFalse(receipt.matches(request, reparsed));
        reference.clear(); // Simulate native eviction and collection deterministically.
        assertFalse(receipt.matches(request, captured));
        assertFalse(receipt.matches(request, null));
    }

    @Test public void replacementDocumentDoesNotInheritTextWhileCurrentDocumentReusesIt() throws Exception {
        Fixture f = new Fixture();
        var active = new AtomicBoolean(true);
        var river = f.transport.forDocument(active::get);
        f.add(200, google("Ufer"));
        assertEquals(List.of("Ufer"), request(river, "en", "de", List.of("bank")));
        assertEquals(List.of("Ufer"), request(river, "en", "de", List.of("bank")));
        assertEquals(1, f.urls.size());
        active.set(false);
        assertNull(river.cached("en", "de", "bank"));
        assertThrows(CancellationException.class, () -> request(river, "en", "de", List.of("bank")));
        f.add(200, google("Bank"));
        var finance = f.transport.forDocument(() -> true);
        assertNull(finance.cached("en", "de", "bank"));
        assertEquals(List.of("Bank"), request(finance, "en", "de", List.of("bank")));
        assertEquals(2, f.urls.size());
    }

    @Test public void queuedSessionWorkCannotSendOrPublishAfterItsDocumentRetires() throws Exception {
        Fixture f = new Fixture();
        var active = new AtomicBoolean(true);
        var queue = new ArrayDeque<Runnable>();
        var session = new CaptionSession(List.of(new StableCaptionBlockPolicy.Block(0, 1000, "first", true)),
                "en", "de", null, f.transport.forDocument(active::get), queue::add,
                ignoredSession -> fail("Retired data was published"), ignoredSession -> fail("Retirement is not a provider failure"), true, true);
        session.demand(100, 1);
        assertEquals(1, queue.size());
        active.set(false);
        queue.remove().run();
        assertEquals(0, f.urls.size());
        assertFalse(session.isActive());
        assertNull(session.snapshot(100));
    }

    @Test public void retiredDocumentDropsItsCacheAndCannotPrimeItsReplacement() throws Exception {
        Fixture f = new Fixture();
        var old = f.transport.forDocument(() -> true);
        f.add(200, google("ready"));
        request(old, "en", "de", List.of("earlier"));
        var pending = new WaitingReply(true, google("obsolete"));
        f.replies.add(pending);
        var late = new FutureTask<>(() -> request(old, "en", "de", List.of("word")));
        var thread = new Thread(late);
        thread.start();
        try {
            assertTrue(pending.entered.await(2, TimeUnit.SECONDS));
            old.retire();
            assertNull(old.cached("en", "de", "earlier"));
            var replacement = f.transport.forDocument(() -> true);
            f.transport.cancelInactive();
            assertTrue(pending.disconnected);
            assertTrue(assertThrows(ExecutionException.class, () -> late.get(2, TimeUnit.SECONDS)).getCause()
                    instanceof CancellationException);
            assertNull(replacement.cached("en", "de", "word"));
            f.add(200, google("current"));
            assertEquals(List.of("current"), request(replacement, "en", "de", List.of("word")));
        } finally {
            pending.release.countDown();
            thread.join(2000);
        }
    }

    @Test public void newRequestForSameDocumentCanUseOnlyPreviouslyCompletedResultsOffline() throws Exception {
        Fixture f = new Fixture();
        var first = f.transport.forDocument(() -> true);
        f.add(200, google("completed"));
        request(first, "en", "de", List.of("done"));
        var pending = new WaitingReply(true, google("late"));
        f.replies.add(pending);
        var late = new FutureTask<>(() -> request(first, "en", "de", List.of("busy")));
        var thread = new Thread(late);
        thread.start();
        try {
            assertTrue(pending.entered.await(2, TimeUnit.SECONDS));
            var next = first.replaceRequest();
            pending.release.countDown();
            assertTrue(assertThrows(ExecutionException.class, () -> late.get(2, TimeUnit.SECONDS)).getCause()
                    instanceof CancellationException);
            assertNull(first.cached("en", "de", "done"));
            assertNull(next.cached("en", "de", "busy"));
            assertEquals(List.of("completed"), request(next, "en", "de", List.of("done")));
            assertEquals(2, f.urls.size());
        } finally {
            pending.release.countDown();
            thread.join(2000);
        }
    }

    @Test public void revocationWhileOpeningTheOutputStreamSendsNoCaptionBody() throws Exception {
        Fixture f = new Fixture();
        var current = new AtomicBoolean(true);
        var doc = f.transport.forDocument(current::get);
        var reply = new Reply(200, google("late")) {
            public OutputStream getOutputStream() {
                current.set(false);
                return super.getOutputStream();
            }
        };
        f.replies.add(reply);
        assertThrows(CancellationException.class, () -> request(doc, "en", "de", List.of("text")));
        assertEquals(0, reply.sent.size());
        assertTrue(reply.disconnected);
        assertEquals(1, f.urls.size());
    }

    @Test public void sourceChangesShareProviderPacing() throws Exception {
        Fixture f = new Fixture();
        for (int i = 0; i < 21; i++) {
            f.add(200, google("Antwort"));
            var document = f.transport.forDocument(() -> true);
            request(document, "en", "de", List.of("question"));
        }
        assertEquals(21, f.urls.size());
        assertEquals(125, f.now);
    }

    @Test public void googleSuccessDoesNotContactMicrosoft() throws Exception {
        Fixture f = new Fixture();
        f.add(200, google("eins"));
        assertEquals(List.of("eins"), f.translate("one"));
        assertEquals(1, f.urls.size());
        assertTrue(f.urls.get(0).startsWith("https://translate-pa.googleapis.com/"));
    }
    @Test public void coldBatchReusesIdenticalTextWithoutLosingOutputPositions() throws Exception {
        Fixture f = new Fixture();
        f.add(200, google("eins"));
        f.add(200, google("zwei"));
        assertEquals(List.of("eins", "zwei", "eins"), f.translate("one", "two", "one"));
        assertEquals(2, f.urls.size());
    }

    @Test public void googleSendsEscapedTextWithExplicitSourceAndTarget() throws Exception {
        Fixture f = new Fixture(); Reply reply = f.add(200, google("eins"));
        assertEquals(List.of("eins"), f.translate("<one>&"));
        assertEquals("[[[\"&lt;one&gt;&amp;\"],\"en\",\"de\"],\"wt_lib\"]", reply.sent.toString(StandardCharsets.UTF_8));
        assertEquals("application/json+protobuf", reply.headers.get("Content-Type"));
        assertFalse(Objects.requireNonNull(reply.headers.get("X-Goog-API-Key")).isBlank());
    }
    @Test public void googleAllowsInitialBurstThenReplenishesEightRequestsPerSecond() throws Exception {
        Fixture f = new Fixture();
        for (int i = 0; i < 20; i++) { f.add(200, google("eins")); f.translate("text" + i); }
        assertEquals(0, f.now);
        for (int i = 20; i < 28; i++) { f.add(200, google("eins")); f.translate("text" + i); }
        assertEquals(1000, f.now);
        f.now += 10000;
        for (int i = 28; i < 48; i++) { f.add(200, google("eins")); f.translate("text" + i); }
        assertEquals(11000, f.now);
        f.add(200, google("eins")); f.translate("last");
        assertEquals(11125, f.now);
    }
    @Test public void cancellationDuringPacingDoesNotOpenAnotherConnection() throws Exception {
        Fixture f = new Fixture();
        for (int i = 0; i < 20; i++) { f.add(200, google("eins")); f.translate("text" + i); }
        AtomicBoolean active = new AtomicBoolean(true); f.onPause = () -> active.set(false);
        assertThrows(CancellationException.class, () -> request(f.translator, "en", "de", List.of("new"), active::get));
        assertEquals(20, f.urls.size());
    }
    @Test public void pacingUsesPrimaryBudgetAndLeavesMicrosoftFallbackAvailable() throws Exception {
        Fixture f = new Fixture();
        for (int i = 0; i < 20; i++) { f.add(200, google("eins")); f.translate("text" + i); }
        f.onPause = () -> f.now += 4000;
        Reply fallback = f.add(200, ms("zwei"));
        assertEquals(List.of("zwei"), f.translate("new"));
        assertEquals(21, f.urls.size()); assertTrue(f.urls.get(20).contains("edge.microsoft.com"));
        assertTrue(fallback.getReadTimeout() > 0 && fallback.getReadTimeout() < 4000);
    }
    @Test public void sameLanguageReturnsImmutableOriginalWithoutNetwork() throws Exception {
        Fixture f = new Fixture();
        List<String> input = new ArrayList<>(Collections.singletonList("hello"));
        List<String> result = request(f.translator, "zh-Hant", "ZH-hant", input);
        input.set(0, "changed");
        assertEquals(Collections.singletonList("hello"), result);
        assertThrows(UnsupportedOperationException.class, () -> result.set(0, "bad"));
        assertTrue(f.urls.isEmpty());
    }
    @Test public void validatesInputsBeforeAnyNetwork() {
        Fixture f = new Fixture();
        for (List<String> values : Arrays.asList(Collections.<String>emptyList(),
                Collections.singletonList((String)null), Collections.singletonList("  "), Collections.singletonList("x".repeat(513)),
                Arrays.asList("1","2","3","4","5","6"))) {
            assertThrows(IOException.class, () -> request(f.translator, "en", "de", values));
        }
        assertThrows(IOException.class, () -> request(f.translator, "en&key=x", "de", Collections.singletonList("x")));
        assertTrue(f.urls.isEmpty());
    }
    @Test public void preservesOrderEscapesRequestAndDecodesExactlyOnce() throws Exception {
        Fixture f = new Fixture(); f.add(500, "unavailable"); f.add(500, "unavailable");
        Reply r = f.add(200, ms("&amp;lt; &lt; &gt; &amp;", "zwei"));
        assertEquals(Arrays.asList("&lt; < > &", "zwei"), f.translate("<x>&", "two"));
        assertEquals("[\"&lt;x&gt;&amp;\",\"two\"]", r.sent.toString(StandardCharsets.UTF_8));
        assertEquals("POST", r.getRequestMethod());
        assertTrue(r.closed && r.outputClosed && r.disconnected);
        assertTrue(r.getConnectTimeout() > 0 && r.getConnectTimeout() <= 8000);
        assertTrue(r.getReadTimeout() > 0 && r.getReadTimeout() <= 8000);
    }
    @Test public void malformedGoogleFallsBackOnceToMicrosoft() throws Exception {
        Fixture f = new Fixture(); f.add(200, "[]");
        Reply fallback = f.add(200, ms("ein zwei"));
        assertEquals(List.of("ein zwei"), f.translate("one two"));
        assertEquals(2, f.urls.size());
        assertTrue(f.urls.get(1).startsWith("https://edge.microsoft.com/"));
        assertEquals("[\"one two\"]", fallback.sent.toString(StandardCharsets.UTF_8));
    }
    @Test public void googlePreservesWholeTranslationAndClosesConnection() throws Exception {
        Fixture f = new Fixture();
        Reply g = f.add(200, google("ein zwei"));
        assertEquals(List.of("ein zwei"), f.translate("one two"));
        assertEquals("POST", g.getRequestMethod()); assertTrue(g.closed && g.disconnected);
    }
    @Test public void rejectsPartialNullBlankOversizedAndWrongLanguageWithoutCaching() throws Exception {
        for (String bad : Arrays.asList("[]", ms("only one"), "[null,null]", ms("a","b").replace("\"de\"", "\"tr\""))) {
            Fixture f = new Fixture(); f.add(500, "error"); f.add(500, "error"); f.add(200, bad);
            f.assertFailed("first", "second");
            f.add(500, "error"); f.add(500, "error"); f.add(200, ms("eins", "zwei"));
            assertEquals(Arrays.asList("eins", "zwei"), f.translate("first", "second"));
            assertEquals(6, f.urls.size());
        }
    }
    @Test public void rejectsNonStringMicrosoftFieldsWithoutCaching() throws Exception {
        for (String field : Arrays.asList("text", "to")) {
            for (String invalid : Arrays.asList("null", "42", "{}")) {
                String text = field.equals("text") ? invalid : "\"eins\"";
                String language = field.equals("to") ? invalid : "\"de\"";
                Fixture f = new Fixture(); f.add(500, "Google unavailable");
                f.add(200, "[{\"translations\":[{\"text\":" + text + ",\"to\":" + language + "}]}]");
                f.assertFailed("one");
                f.add(500, "Google unavailable"); f.add(200, ms("eins"));
                assertEquals(Collections.singletonList("eins"), f.translate("one"));
                assertEquals(4, f.urls.size());
            }
        }
    }
    @Test public void rejectsNonStringGoogleSegmentsWithoutCaching() throws Exception {
        for (String invalid : Arrays.asList("null", "42", "{}")) {
            Fixture f = new Fixture(); f.add(200, "[[" + invalid + "]]");
            f.add(500, "Microsoft unavailable");
            f.assertFailed("one");
            f.add(200, google("eins"));
            assertEquals(Collections.singletonList("eins"), f.translate("one"));
            assertEquals(3, f.urls.size());
        }
    }
    @Test public void cacheIncludesSourceTargetAndEvictsOldestBeyond256() throws Exception {
        Fixture f = new Fixture(); f.add(200, google("eins")); f.translate("one");
        assertEquals(Collections.singletonList("eins"), f.translate("one")); assertEquals(1, f.urls.size());
        f.add(200, google("anderes")); request(f.translator, "fr", "de", Collections.singletonList("one"));
        f.add(200, google("anders"));
        request(f.translator, "en", "nl", Collections.singletonList("one"));
        for (int i = 0; i < 256; i++) { f.add(200, google("text")); f.translate("value" + i); }
        f.add(200, google("neu")); assertEquals(Collections.singletonList("neu"), f.translate("one"));
        assertEquals(260, f.urls.size());
    }
    @Test public void retryAfterDatesUseServerTimeAndRemainBounded() throws Exception {
        String[] dates = {"Wed, 21 Oct 2015 07:31:00 GMT", "Wed, 21 Oct 2015 07:27:00 GMT",
                "Wed, 21 Oct 2015 08:28:00 GMT", "invalid"};
        long[] delays = {180000, 1000, 300000, 60000};
        for (int i = 0; i < dates.length; i++) {
            Fixture f = new Fixture();
            for (int provider = 0; provider < 2; provider++) {
                Reply reply = f.add(429, "limited");
                reply.date = "Wed, 21 Oct 2015 07:28:00 GMT";
                reply.retry = dates[i];
            }
            var failure = f.assertFailed("one");
            assertEquals(delays[i], failure.retryAfterMs);
            f.now = delays[i] - 1;
            f.assertFailed("one");
            assertEquals(2, f.urls.size());
            f.now = delays[i]; f.add(200, google("eins"));
            assertEquals(List.of("eins"), f.translate("one"));
        }
    }
    @Test public void providerCooldownsAreBoundedAndIndependent() throws Exception {
        for (int code : new int[]{403,429}) {
            Fixture f = new Fixture(); Reply primary = f.add(code, "blocked"), fallback = f.add(code, "blocked");
            primary.retry = fallback.retry = "9999";
            f.assertFailed("one");
            f.assertFailed("another");
            assertEquals(2, f.urls.size()); assertTrue(primary.disconnected && fallback.disconnected);
            f.now = 300_000; f.add(200, google("eins")); f.translate("one"); assertEquals(3, f.urls.size());
        }
    }
    @Test public void partialGoogleBatchCachesSuccessfulTextOnly() throws Exception {
        Fixture f = new Fixture();
        f.add(200, google("eins")); f.add(200, "[[null]]"); f.add(500, "bad");
        var result = f.batch("one", "two");
        assertEquals(Arrays.asList("eins", null), result.values());
        assertNull(result.failures()[0]);
        assertNotNull(result.failures()[1]);
        f.add(200, google("zwei"));
        assertEquals(List.of("eins", "zwei"), f.translate("one", "two"));
        assertEquals("https://translate-pa.googleapis.com/v1/translateHtml", f.urls.get(3));
        assertEquals(4, f.urls.size());
    }
    @Test public void slowPrimaryLeavesFallbackTimeWithinOverallBudget() throws Exception {
        Fixture f = new Fixture();
        Reply slow = new Reply(500, "bad") {
            @Override public int getResponseCode() {
                assertTrue(getConnectTimeout() <= 4000);
                f.now = 4000;
                return 500;
            }
        };
        f.replies.add(slow);
        Reply fallback = f.add(200, ms("eins"));
        assertEquals(List.of("eins"), f.translate("one"));
        assertTrue(fallback.getReadTimeout() > 0 && fallback.getReadTimeout() <= 4000);
    }
    @Test public void verificationRedirectBacksOffOnlyGoogle() throws Exception {
        Fixture f = new Fixture();
        Reply challenge = f.add(302, "verify");
        challenge.redirect = "https://www.google.com/sorry/index?continue=opaque";
        f.add(500, "unavailable");
        f.assertFailed("one");
        assertTrue(challenge.disconnected);
        f.add(500, "still unavailable");
        f.assertFailed("one");
        assertEquals(3, f.urls.size());
        f.add(200, ms("eins"));
        assertEquals(List.of("eins"), f.translate("one"));
        f.now = 60000; f.add(200, google("zwei"));
        assertEquals(List.of("zwei"), f.translate("two"));
        assertEquals(5, f.urls.size());
    }
    @Test public void expiredBudgetPreventsFallback() throws Exception {
        Fixture f = new Fixture();
        Reply slow = new Reply(500, "bad") {
            @Override public int getResponseCode() { f.now = 8000; return 500; }
        };
        f.replies.add(slow);
        f.assertFailed("one");
        assertEquals(1, f.urls.size()); assertTrue(slow.disconnected);
    }
    @Test public void fallbackDenialDoesNotBlockHealthyPrimary() throws Exception {
        Fixture f = new Fixture(); f.add(400, "unsupported"); f.add(403, "forbidden");
        f.assertFailed("one");
        f.now = 59999; f.add(200, google("eins")); assertEquals(List.of("eins"), f.translate("one"));
        assertEquals(3, f.urls.size());
        f.now = 60000; f.add(500, "unavailable"); f.add(200, ms("zwei"));
        assertEquals(List.of("zwei"), f.translate("two")); assertEquals(5, f.urls.size());
    }
    @Test public void acceptsCodepointsRatherThanUtf16UnitsAndPreservesLanguageSubtags() throws Exception {
        Fixture f = new Fixture();
        String source = "😀".repeat(512);
        Reply reply = f.add(200, google("😀".repeat(4096)));
        assertEquals(8192, request(f.translator, "zh-Hant", "sr-Latn", Collections.singletonList(source)).get(0).length());
        JSONArray request = new JSONArray(reply.sent.toString(StandardCharsets.UTF_8)).getJSONArray(0);
        assertEquals("zh-hant", request.getString(1));
        assertEquals("sr-latn", request.getString(2));
    }
    @Test public void connectionTimeIsRemovedFromResponseTimeout() throws Exception {
        Fixture f = new Fixture();
        Reply slowConnect = new Reply(200, google("eins")) {
            @Override public void connect() { f.now = 3000; }
            @Override public int getResponseCode() {
                assertTrue("read timeout includes time already spent connecting", getReadTimeout() <= 1000);
                return 200;
            }
        };
        f.replies.add(slowConnect); f.translate("one");
    }
    @Test public void unicodeBlankOutputIsRejected() throws Exception {
        Fixture f = new Fixture(); f.add(200, google(" ")); f.add(500, "bad");
        f.assertFailed("one");
    }
    @Test public void responseSizeIsBoundedAndResourcesCloseOnFailure() throws Exception {
        Fixture f = new Fixture(); Reply r = f.add(200, "x".repeat(262145));
        Reply g = f.add(200, "null");
        f.assertFailed("one");
        assertTrue(r.closed && r.disconnected && g.closed && g.disconnected);
        assertEquals(2, f.urls.size());
    }
    @Test public void partialMicrosoftResultCachesValidSiblingAndRetriesOnlyMissingText() throws Exception {
        Fixture f = new Fixture(); f.add(500, "unavailable"); f.add(500, "unavailable");
        f.add(200, ms("eins", ""));
        var result = f.batch("one", "two");
        assertEquals(Arrays.asList("eins", null), result.values());
        assertNull(result.failures()[0]);
        assertNotNull(result.failures()[1]);
        f.add(500, "unavailable"); Reply missing = f.add(200, ms("zwei"));
        assertEquals(List.of("eins", "zwei"), f.translate("one", "two"));
        assertEquals("[\"two\"]", missing.sent.toString(StandardCharsets.UTF_8));
    }
    @Test public void primaryProviderCooldownDoesNotBlockIndependentFallback() throws Exception {
        Fixture f = new Fixture(); f.add(429, "limited"); f.add(200, ms("eins"));
        assertEquals(List.of("eins"), f.translate("one"));
        f.add(200, ms("zwei")); assertEquals(List.of("zwei"), f.translate("two"));
        assertEquals(3, f.urls.size()); assertTrue(f.urls.get(2).contains("edge.microsoft.com"));
    }

    @Test public void fallbackFailurePreservesLongestProviderRetryDelay() throws Exception {
        Fixture f = new Fixture(); Reply limited = f.add(429, "limited"); limited.retry = "60";
        f.add(503, "unavailable");
        var failure = f.assertFailed("one");
        assertEquals(60000, failure.retryAfterMs);
        assertTrue(failure.retryable);
        Fixture unequal = new Fixture(); unequal.add(429, "limited").retry = "60";
        unequal.add(429, "limited").retry = "120";
        var longer = unequal.assertFailed("one");
        assertEquals(120000, longer.retryAfterMs);
    }

    @Test public void aSuccessfulSiblingDoesNotDiscardThePendingCuesRetryDelay() throws Exception {
        Fixture f = new Fixture();
        f.add(200, google("eins"));
        f.add(429, "limited").retry = "60";
        f.add(503, "unavailable");
        var source = List.of(new StableCaptionBlockPolicy.Block(0, 3000, "one", true),
                new StableCaptionBlockPolicy.Block(3000, 6000, "two", true));
        var session = new CaptionSession(source, "en", "de", null, f.translator,
                Runnable::run, ignoredSession -> {}, ignoredSession -> {}, () -> f.now, true, true);

        session.demand(0, 1);
        assertEquals("eins", session.snapshot(0).primary);
        f.now = 1000;
        session.demand(100, 1);
        assertEquals(3, f.urls.size());
        f.add(200, google("zwei"));
        f.now = 60_000;
        session.demand(3100, 1);
        assertEquals("zwei", session.snapshot(3100).primary);
        assertEquals(4, f.urls.size());
    }

    private static class WaitingReply extends Reply {
        final CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        final boolean body;
        WaitingReply(boolean body, String response) throws Exception { super(200, response); this.body = body; }
        void awaitRelease() throws IOException {
            entered.countDown();
            try { if (!release.await(3, TimeUnit.SECONDS)) throw new IOException("Test response timed out"); }
            catch (InterruptedException interrupted) { throw new IOException(interrupted); }
            if (disconnected) throw new IOException("Disconnected");
        }
        public int getResponseCode() throws IOException { if (!body) awaitRelease(); return 200; }
        public InputStream getInputStream() {
            if (!body) return super.getInputStream();
            return new FilterInputStream(new ByteArrayInputStream(bytes)) {
                public int read(byte[] b, int offset, int length) throws IOException {
                    awaitRelease();
                    return super.read(b, offset, length);
                }
            };
        }
        public InputStream getErrorStream() { return null; }
        public void disconnect() { super.disconnect(); release.countDown(); }
    }
    @Test public void invalidationDisconnectsBlockedResponsesAndNeverStartsFallback() throws Exception {
        for (boolean microsoft : new boolean[]{false, true}) for (boolean body : new boolean[]{false, true}) {
            Fixture f = new Fixture(); if (microsoft) f.add(500, "unavailable");
            WaitingReply reply = new WaitingReply(body, microsoft ? ms("eins") : google("eins"));
            f.replies.add(reply); AtomicBoolean active = new AtomicBoolean(true);
            FutureTask<List<String>> task = new FutureTask<>(() -> request(f.translator, "en", "de", List.of("one"), active::get));
            Thread thread = new Thread(task); thread.start();
            try {
                assertTrue(reply.entered.await(1, TimeUnit.SECONDS));
                active.set(false); f.transport.cancelInactive();
                ExecutionException failure = assertThrows(ExecutionException.class, () -> task.get(1, TimeUnit.SECONDS));
                assertTrue(failure.getCause() instanceof CancellationException);
                assertTrue(reply.disconnected);
                assertEquals(microsoft ? 2 : 1, f.urls.size());
            } finally { reply.release.countDown(); thread.join(1000); }
        }
    }
    @Test public void replacementCannotHideAnInactiveConnection() throws Exception {
        for (boolean microsoft : new boolean[]{false, true}) for (boolean body : new boolean[]{false, true}) {
            Fixture f = new Fixture();
            if (microsoft) f.add(500, "unavailable");
            WaitingReply old = new WaitingReply(body, microsoft ? ms("alt") : google("alt"));
            WaitingReply replacement = new WaitingReply(false, google("neu"));
            f.replies.add(old); f.replies.add(replacement);
            AtomicBoolean active = new AtomicBoolean(true);
            FutureTask<List<String>> oldTask = new FutureTask<>(() ->
                    request(f.translator, "en", "de", List.of("old"), active::get));
            FutureTask<List<String>> newTask = new FutureTask<>(() ->
                    request(f.translator, "en", "de", List.of("new")));
            Thread oldThread = new Thread(oldTask), newThread = new Thread(newTask);
            oldThread.start();
            try {
                assertTrue(old.entered.await(1, TimeUnit.SECONDS));
                active.set(false);
                newThread.start();
                assertTrue(replacement.entered.await(1, TimeUnit.SECONDS));
                f.transport.cancelInactive();
                assertTrue("Inactive connection must still be tracked", old.disconnected);
                assertFalse("Replacement must remain connected", replacement.disconnected);
                ExecutionException failure = assertThrows(ExecutionException.class,
                        () -> oldTask.get(1, TimeUnit.SECONDS));
                assertTrue(failure.getCause() instanceof CancellationException);
                replacement.release.countDown();
                assertEquals(List.of("neu"), newTask.get(1, TimeUnit.SECONDS));
            } finally {
                old.release.countDown(); replacement.release.countDown();
                oldThread.join(1000); newThread.join(1000);
            }
        }
    }

    @Test public void delayedCancellationLeavesReplacementRequestAlive() throws Exception {
        Fixture f = new Fixture();
        for (boolean cancelled : new boolean[]{true, false}) {
            WaitingReply reply = new WaitingReply(false, google("eins")); f.replies.add(reply);
            AtomicBoolean active = new AtomicBoolean(true);
            FutureTask<List<String>> task = new FutureTask<>(() -> request(f.translator, "en", "de", List.of("one"), active::get));
            Thread thread = new Thread(task); thread.start();
            try {
                assertTrue(reply.entered.await(1, TimeUnit.SECONDS));
                if (cancelled) active.set(false);
                f.transport.cancelInactive();
                if (cancelled) {
                    ExecutionException failure = assertThrows(ExecutionException.class, () -> task.get(1, TimeUnit.SECONDS));
                    assertTrue(failure.getCause() instanceof CancellationException);
                } else {
                    assertFalse(reply.disconnected); reply.release.countDown();
                    assertEquals(List.of("eins"), task.get(1, TimeUnit.SECONDS));
                }
            } finally { reply.release.countDown(); thread.join(1000); }
        }
    }
    @Test public void invalidationWhileOpeningPreventsConnectAndClosesConnection() throws Exception {
        Reply reply = new Reply(200, google("eins")) { public void connect() { fail("Cancelled request must not connect"); } };
        CountDownLatch opened = new CountDownLatch(1), release = new CountDownLatch(1);
        AtomicBoolean active = new AtomicBoolean(true);
        CaptionBlockTranslator transport = new CaptionBlockTranslator(url -> {
            opened.countDown();
            try { if (!release.await(3, TimeUnit.SECONDS)) throw new IOException("Test open timed out"); }
            catch (InterruptedException interrupted) { throw new IOException(interrupted); }
            return reply;
        }, () -> 0);
        var translator = transport.forDocument(() -> true);
        FutureTask<List<String>> task = new FutureTask<>(() -> request(translator, "en", "de", List.of("one"), active::get));
        Thread thread = new Thread(task); thread.start();
        try {
            assertTrue(opened.await(1, TimeUnit.SECONDS)); active.set(false); transport.cancelInactive(); release.countDown();
            ExecutionException failure = assertThrows(ExecutionException.class, () -> task.get(1, TimeUnit.SECONDS));
            assertTrue(failure.getCause() instanceof CancellationException); assertTrue(reply.disconnected);
        } finally { release.countDown(); thread.join(1000); }
    }
    @Test public void invalidationDuringConfigurationPreventsConnect() throws Exception {
        Fixture f = new Fixture(); AtomicBoolean active = new AtomicBoolean(true);
        Reply reply = new Reply(200, google("eins")) {
            public void setRequestMethod(String method) throws ProtocolException {
                super.setRequestMethod(method); active.set(false); f.transport.cancelInactive();
            }
            public void connect() { fail("Cancelled request must not connect"); }
        };
        f.replies.add(reply);
        assertThrows(CancellationException.class, () -> request(f.translator, "en", "de", List.of("one"), active::get));
        assertTrue(reply.disconnected); assertEquals(1, f.urls.size());
    }
    @Test public void transportCleanupCannotReplaceSuccessfulReplyOrSkipDisconnect() throws Exception {
        Fixture f = new Fixture();
        Reply reply = new Reply(200, google("eins")) {
            @Override public InputStream getErrorStream() { throw new IllegalStateException("closed"); }
        };
        f.replies.add(reply);
        assertEquals(List.of("eins"), f.translate("one"));
        assertTrue(reply.disconnected);
        assertEquals(1, f.urls.size());
    }

    @Test public void cancellationAtEndOfBodySkipsResponseFinalization() throws Exception {
        Fixture f = new Fixture();
        AtomicBoolean active = new AtomicBoolean(true);
        Reply reply = new Reply(200, google("eins")) {
            @Override public InputStream getInputStream() {
                return new FilterInputStream(super.getInputStream()) {
                    @Override public int read(byte[] buffer, int offset, int length) throws IOException {
                        int count = super.read(buffer, offset, length);
                        if (count == -1) {
                            active.set(false);
                            // A blocking read can also exhaust the budget. Cancellation takes precedence
                            // over the post-read deadline check and provider fallback.
                            f.now += 60_000;
                        }
                        return count;
                    }
                };
            }
            @Override public InputStream getErrorStream() { return null; }
        };
        f.replies.add(reply);
        assertThrows(CancellationException.class, () -> request(f.translator,
                "en", "de", List.of("one"), () -> {
                    assertFalse("Cancellation must be observed before closing the response body",
                            !active.get() && reply.closed);
                    return active.get();
                }));
        assertTrue(reply.closed);
        assertTrue(reply.disconnected);
        assertEquals(1, f.urls.size());
        assertNull(f.translator.cached("en", "de", "one"));
    }

    @Test public void cancellationStopsFallbackAndClosesCurrentConnection() throws Exception {
        Fixture f = new Fixture(); boolean[] active = {true};
        Reply interrupted = new Reply(500, "unavailable") {
            @Override public int getResponseCode() { active[0] = false; return 500; }
        };
        f.replies.add(interrupted);
        assertThrows(java.util.concurrent.CancellationException.class,
                () -> request(f.translator, "en", "de", List.of("one"), () -> active[0]));
        assertEquals(1, f.urls.size()); assertTrue(interrupted.disconnected);
    }

    @Test public void nativeWholeCueSourceRetainsGoogleToMicrosoftFallback() throws Exception {
        var timeline=NativeCaptionSourceTest.timeline(List.of(0L,100L,2000L),time->
                List.of(new NativeCaptionSourceTest.Cue("word","complete phrase")));
        var policy=NativeCaptionSource.read(timeline,()->true);
        Fixture f=new Fixture();f.add(503,"unavailable");f.add(200,ms("ganzer Satz"));
        var session=new CaptionSession(Objects.requireNonNull(policy),"en","tr","de",f.translator,
                Runnable::run,ignoredSession->{},ignoredSession->{},false,true);
        session.demand(100, 1);var frame=session.snapshot(100,true);
        assertEquals("", Objects.requireNonNull(frame).primary);assertEquals("ganzer Satz",frame.secondary);assertTrue(frame.complete);
        assertEquals(2,f.urls.size());assertTrue(f.urls.get(0).contains("googleapis.com"));
        assertTrue(f.urls.get(1).contains("edge.microsoft.com"));
    }
}
