/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4213
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.youtube.patches.captions.CaptionSession.MAX_BATCH_TEXTS;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.youtube.patches.captions.CaptionSession.Failure;

/**
 * Blocking translation of an ordered batch of caption text, using Google with Edge as fallback.
 * Must be called on a worker thread. Scheduling belongs to the {@link CaptionSession}.
 */
final class CaptionBlockTranslator {
    interface ConnectionFactory {
        HttpURLConnection open(String url) throws IOException;
    }

    interface Clock {
        long millis();

        default void pause(long millis) throws InterruptedException {
            Thread.sleep(millis);
        }
    }

    private enum Provider {
        GOOGLE, MICROSOFT
    }

    static final CaptionBlockTranslator DEFAULT = new CaptionBlockTranslator(
            Requester::openConnection, () -> System.nanoTime() / 1_000_000L);

    private static final String GOOGLE_URL = "https://translate-pa.googleapis.com/v1/translateHtml";
    // Google Translate webpage key. Ubiquitous and used by hundreds of projects
    // https://github.com/search?q=AIzaSyATBXajvzQLTDHEQbcpq0Ihe0vWDHmO520&type=code
    private static final String GOOGLE_API_KEY = "AIzaSyATBXajvzQLTDHEQbcpq0Ihe0vWDHmO520";
    private static final String MICROSOFT_URL = "https://edge.microsoft.com/translate/translatetext";

    private static final int BUDGET_MS = 8000;
    private static final int MAX_RESPONSE_BYTES = 256 * 1024;
    private static final int MAX_OUTPUT_CHARS = 4096;
    private static final int CACHE_CAPACITY = 256;

    private static final long DEFAULT_COOLDOWN_SECONDS = 60;
    private static final long MAX_COOLDOWN_SECONDS = 300;
    private static final long VERIFICATION_COOLDOWN_MS = 60000;

    /**
     * Allows twenty initial Google requests and then eight per second.
     * All targets share the allowance.
     */
    private static final long GOOGLE_REQUEST_COST_MS = 125;
    private static final long GOOGLE_MAX_CREDIT_MS = 2500;

    private final ConnectionFactory connections;
    private final Clock clock;
    private long microsoftCooldownUntil;
    private volatile long googleCooldownUntil;
    private final Map<HttpURLConnection, BooleanSupplier> pendingConnections = new IdentityHashMap<>();
    private long googleCreditMs = GOOGLE_MAX_CREDIT_MS, googleCreditUpdated;

    CaptionBlockTranslator(ConnectionFactory connections, Clock clock) {
        this.connections = connections;
        this.clock = clock;
        googleCreditUpdated = clock.millis();
    }

    /**
     * Disconnects pending requests whose sessions are no longer active.
     * Must be called on a worker thread. Does not disconnect a request of a replacement session.
     */
    void cancelInactive() {
        List<HttpURLConnection> inactive = new ArrayList<>();
        synchronized (this) {
            for (var entry : pendingConnections.entrySet()) {
                if (!entry.getValue().getAsBoolean()) inactive.add(entry.getKey());
            }
        }
        for (HttpURLConnection connection : inactive) connection.disconnect();
    }

    /** The transport, quotas and cancellation registry are shared. Results live with one source document. */
    Source forDocument(BooleanSupplier current) {
        return new Source(current, Utils.createSizeRestrictedMap(CACHE_CAPACITY, true));
    }

    /** Reuse the text itself, including on repeated cache misses while a cue is loading. */
    private record TranslationKey(String source, String target, String text) {}

    final class Source implements CaptionSession.Translator {
        @Nullable private volatile Map<TranslationKey, String> cache;
        private final BooleanSupplier current;

        private Source(BooleanSupplier current, Map<TranslationKey, String> cache) {
            this.current = current;
            this.cache = cache;
        }

        @Override
        public boolean isCurrent() {
            return cache != null && current.getAsBoolean();
        }

        @Override public boolean batchesTexts() {
            // Google takes one text per request. During cooldown keep the Microsoft batch intact.
            return clock.millis() < googleCooldownUntil;
        }

        /** Transfer only completed results. The caller publishes this handle after an exact native document match. */
        Source replaceRequest() {
            var results = cache;
            if (results == null) throw new IllegalStateException("Caption source already retired");
            synchronized (results) {
                cache = null;
                return new Source(current, results);
            }
        }

        void retire() {
            // Old native timelines may retain this handle. Release its results immediately.
            cache = null;
        }

        @Override
        public CaptionSession.TranslationBatch translateBatch(String source, String target, List<String> texts,
                                                              BooleanSupplier active, BooleanSupplier wanted,
                                                              Consumer<String> firstReady) throws IOException {
            var results = cache;
            if (results == null) throw new CancellationException("Caption source retired");
            return CaptionBlockTranslator.this.translateBatch(this, results, source, target, texts,
                    () -> isCurrent() && active.getAsBoolean(), wanted, firstReady);
        }

        @Override
        @Nullable
        public String cached(String source, String target, String text) {
            var results = cache;
            if (results == null || !current.getAsBoolean()) return null;
            var key = new TranslationKey(source.toLowerCase(Locale.ROOT), target.toLowerCase(Locale.ROOT), text);
            synchronized (results) {
                return cache == results ? results.get(key) : null;
            }
        }
    }

    private CaptionSession.TranslationBatch translateBatch(Source document, Map<TranslationKey, String> cache, String sourceLanguage,
                                                           String targetLanguage, List<String> sourceTexts,
                                                           BooleanSupplier active, BooleanSupplier wanted,
                                                           Consumer<String> firstReady) throws IOException {
        checkActive(active);
        String source = language(sourceLanguage);
        String target = language(targetLanguage);
        if (sourceTexts == null || sourceTexts.isEmpty() || sourceTexts.size() > MAX_BATCH_TEXTS) {
            throw new IOException("Caption batch must contain 1.." + MAX_BATCH_TEXTS + " texts");
        }
        List<String> texts = new ArrayList<>(sourceTexts);
        for (String text : texts) {
            validateText(text, StableCaptionBlockPolicy.MAX_BLOCK_CHARS);
        }
        if (source.equals(target)) return new CaptionSession.TranslationBatch(
                Collections.unmodifiableList(texts), null);

        List<String> result = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        Map<String, Integer> requestIndices = new HashMap<>();
        synchronized (cache) {
            if (document.cache != cache) throw new CancellationException("Caption request replaced");
            for (String text : texts) {
                String value = cache.get(new TranslationKey(source, target, text));
                result.add(value);
                if (value == null && requestIndices.putIfAbsent(text, missing.size()) == null) missing.add(text);
            }
        }
        if (missing.isEmpty()) return new CaptionSession.TranslationBatch(
                Collections.unmodifiableList(result), null);

        final long deadline = clock.millis() + BUDGET_MS;
        if (result.get(0) != null) firstReady.accept(result.get(0));
        final long primaryDeadline = Math.min(deadline, clock.millis() + BUDGET_MS / 2);
        String[] translated = new String[missing.size()];
        Failure[] failures = new Failure[missing.size()];
        List<String> fallbackTexts = new ArrayList<>();
        boolean yielded = false;
        for (int i = 0; i < missing.size(); i++) {
            if (!wanted.getAsBoolean()) {
                yielded = true;
                break;
            }
            String text = missing.get(i);
            try {
                translated[i] = google(source, target, text, primaryDeadline, active);
                if (i == 0 && result.get(0) == null && missing.size() > 1) {
                    checkActive(active);
                    firstReady.accept(translated[i]);
                }
            } catch (IOException ex) {
                failures[i] = failure(ex);
                fallbackTexts.add(text);
            }
        }
        checkActive(active);
        if (yielded || !fallbackTexts.isEmpty() && !wanted.getAsBoolean()) {
            // The new position no longer needs this batch. Unsent items retain their retry allowance.
            Arrays.fill(failures, new Failure("Outside caption window", 0, true, true));
        } else if (!fallbackTexts.isEmpty()) {
            List<String> fallback;
            Failure refused = null;
            try {
                fallback = microsoft(source, target, fallbackTexts, deadline, active);
            } catch (IOException ex) {
                fallback = Collections.nCopies(fallbackTexts.size(), null);
                refused = failure(ex);
            }
            int next = 0;
            for (int i = 0; i < translated.length; i++) {
                if (translated[i] != null) continue;
                translated[i] = fallback.get(next++);
                if (translated[i] == null) {
                    failures[i] = combinedFailure(failures[i], refused != null ? refused
                            : new Failure("Invalid Microsoft caption result", 0, false));
                }
            }
        }
        checkActive(active);

        // Expand each distinct result back to its input positions, including repeated cues.
        Failure[] errors = null;
        synchronized (cache) {
            if (document.cache != cache) throw new CancellationException("Caption request replaced");
            for (int i = 0; i < result.size(); i++) {
                if (result.get(i) != null) continue;
                final int index = requestIndices.get(texts.get(i));
                String value = translated[index];
                if (value == null) {
                    if (errors == null) errors = new Failure[texts.size()];
                    errors[i] = failures[index];
                } else {
                    result.set(i, value);
                    cache.put(new TranslationKey(source, target, texts.get(i)), value);
                }
            }
        }
        return new CaptionSession.TranslationBatch(Collections.unmodifiableList(result), errors);
    }

    private static Failure failure(IOException ex) {
        if (ex instanceof Failure failure) return failure;
        // The message can contain the request URL, which has the caption text.
        Logger.printInfo(() -> "Caption request failed: " + ex.getClass().getSimpleName());
        return new Failure("Caption request failed", 0, true);
    }

    private static Failure combinedFailure(Failure first, Failure second) {
        if (first.deferred && second.deferred) {
            return first.retryAfterMs <= second.retryAfterMs ? first : second;
        }
        return new Failure("Caption providers unavailable", Math.max(first.retryAfterMs, second.retryAfterMs),
                first.retryable || second.retryable);
    }

    private List<String> microsoft(String source, String target, List<String> texts, long deadline,
                                   BooleanSupplier active) throws IOException {
        JSONArray body = new JSONArray();
        for (String text : texts) {
            body.put(escapeHtml(text));
        }
        String url = MICROSOFT_URL + "?from=" + encode(source) + "&to=" + encode(target) + "&isEnterpriseClient=false";
        String response = request(Provider.MICROSOFT, url, body.toString(), deadline, active);

        try {
            JSONArray array = new JSONArray(response);
            if (array.length() != texts.size()) throw new IOException("Caption response count mismatch");

            List<String> values = new ArrayList<>();
            for (int i = 0; i < array.length(); i++) {
                try {
                    values.add(microsoftTranslation(array.getJSONObject(i), target));
                } catch (JSONException | IOException ex) {
                    Logger.printInfo(() -> "Invalid Microsoft caption translation: " + ex.getClass().getSimpleName());
                    values.add(null);
                }
            }
            return values;
        } catch (JSONException ex) {
            throw new IOException("Malformed caption response", ex);
        }
    }

    private static String microsoftTranslation(JSONObject item, String target) throws JSONException, IOException {
        JSONArray translations = item.getJSONArray("translations");
        if (translations.length() != 1) throw new IOException("Unexpected translation count");

        JSONObject translation = translations.getJSONObject(0);
        if (!(translation.get("to") instanceof String returnedLanguage)
                || !(translation.get("text") instanceof String returnedText)) {
            throw new IOException("Invalid caption translation fields");
        }
        if (!language(returnedLanguage).equals(target)) throw new IOException("Wrong caption language");

        return output(returnedText);
    }

    private String google(String source, String target, String text, long deadline, BooleanSupplier active)
            throws IOException {
        try {
            JSONArray body = new JSONArray().put(new JSONArray()
                    .put(new JSONArray().put(escapeHtml(text)))
                    .put(source).put(target)).put("wt_lib");
            String response = request(Provider.GOOGLE, GOOGLE_URL, body.toString(), deadline, active);
            JSONArray translations = new JSONArray(response).getJSONArray(0);
            if (translations.length() != 1 || !(translations.get(0) instanceof String translation)) {
                throw new IOException("Invalid Google caption response");
            }
            return output(translation);
        } catch (JSONException ex) {
            throw new Failure("Malformed Google caption response", 0, false);
        }
    }

    private synchronized long extendCooldown(boolean google, long delay) {
        final long now = clock.millis();
        if (google) googleCooldownUntil = Math.max(googleCooldownUntil, now + delay);
        else microsoftCooldownUntil = Math.max(microsoftCooldownUntil, now + delay);
        return (google ? googleCooldownUntil : microsoftCooldownUntil) - now;
    }

    private void admit(boolean google, long deadline, BooleanSupplier active) throws IOException {
        while (true) {
            checkActive(active);
            long wait;
            synchronized (this) {
                final long now = clock.millis();
                final long retry = (google ? googleCooldownUntil : microsoftCooldownUntil) - now;
                if (retry > 0) throw new Failure("Caption provider cooling down", retry, true, true);
                if (!google) return;
                googleCreditMs = Math.min(GOOGLE_MAX_CREDIT_MS, googleCreditMs + Math.max(0, now - googleCreditUpdated));
                googleCreditUpdated = now;
                if (googleCreditMs >= GOOGLE_REQUEST_COST_MS) {
                    googleCreditMs -= GOOGLE_REQUEST_COST_MS;
                    return;
                }
                wait = Math.min(GOOGLE_REQUEST_COST_MS - googleCreditMs, remaining(deadline));
            }
            try {
                clock.pause(wait);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new CancellationException("Caption pacing interrupted");
            }
        }
    }

    private String request(Provider provider, String url, String body, long deadline, BooleanSupplier active)
            throws IOException {
        final boolean google = provider == Provider.GOOGLE;
        admit(google, deadline, active);

        final int remaining = remaining(deadline);
        HttpURLConnection connection = connections.open(url);
        try {
            synchronized (this) {
                checkActive(active);
                pendingConnections.put(connection, active);
            }
            connection.setConnectTimeout(remaining);
            connection.setReadTimeout(remaining);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestMethod("POST");
            byte[] payload = body.getBytes(StandardCharsets.UTF_8);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type",
                    google ? "application/json+protobuf" : "application/json; charset=UTF-8");
            if (google) connection.setRequestProperty("X-Goog-API-Key", GOOGLE_API_KEY);
            connection.setFixedLengthStreamingMode(payload.length);
            checkActive(active);
            connection.connect();
            checkActive(active);
            connection.setReadTimeout(remaining(deadline));
            try (OutputStream stream = connection.getOutputStream()) {
                checkActive(active);
                stream.write(payload);
            }
            connection.setReadTimeout(remaining(deadline));
            final int status = connection.getResponseCode();
            checkActive(active);

            if (status == HttpURLConnection.HTTP_FORBIDDEN || status == 429) {
                final long seconds = retryAfterSeconds(connection);
                throw new Failure("Caption provider HTTP " + status, extendCooldown(google, seconds * 1000), status == 429);
            }
            String location = google && status >= 300 && status < 400
                    ? connection.getHeaderField("Location") : null;
            if (location != null && (location.startsWith("https://www.google.com/sorry/")
                    || location.startsWith("https://google.com/sorry/"))) {
                throw new Failure("Caption Google requires verification", extendCooldown(true, VERIFICATION_COOLDOWN_MS), true);
            }
            if (status != HttpURLConnection.HTTP_OK) throw new IOException("Caption provider HTTP " + status);

            return readResponse(connection, deadline, active);
        } finally {
            synchronized (this) {
                pendingConnections.remove(connection);
            }
            closeErrorStream(connection);
            connection.disconnect();
        }
    }

    private String readResponse(HttpURLConnection connection, long deadline, BooleanSupplier active) throws IOException {
        try (InputStream stream = connection.getInputStream();
             ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            while (true) {
                checkActive(active);
                connection.setReadTimeout(remaining(deadline));
                final int count = stream.read(buffer);
                checkActive(active);
                if (count == -1) break;
                if (bytes.size() + count > MAX_RESPONSE_BYTES) throw new IOException("Caption response too large");
                bytes.write(buffer, 0, count);
            }
            remaining(deadline);
            return bytes.toString(StandardCharsets.UTF_8.name());
        }
    }

    private static void closeErrorStream(HttpURLConnection connection) {
        try (InputStream ignored = connection.getErrorStream()) {
            // Some transports reject stream access after a concurrent disconnect.
        } catch (IOException | RuntimeException ex) {
            Logger.printDebug(() -> "Could not close caption error stream: " + ex.getClass().getSimpleName());
        }
    }

    /**
     * @return The bounded value of the Retry-After header, which is seconds or a date.
     */
    private static long retryAfterSeconds(HttpURLConnection connection) {
        long seconds = DEFAULT_COOLDOWN_SECONDS;
        String value = connection.getHeaderField("Retry-After");
        if (value != null && value.matches("[0-9]{1,9}")) {
            seconds = Long.parseLong(value);
        } else {
            final long retryAt = connection.getHeaderFieldDate("Retry-After", -1);
            if (retryAt >= 0) {
                final long serverTime = connection.getHeaderFieldDate("Date", System.currentTimeMillis());
                seconds = Math.max(0, (retryAt - serverTime + 999) / 1000);
            }
        }
        return Math.max(1, Math.min(MAX_COOLDOWN_SECONDS, seconds));
    }

    private static void checkActive(BooleanSupplier active) {
        if (!active.getAsBoolean()) throw new CancellationException("Caption session superseded");
    }

    private int remaining(long deadline) throws IOException {
        final long left = deadline - clock.millis();
        if (left <= 0) throw new IOException("Caption translation timed out");
        return (int) Math.min(BUDGET_MS, left);
    }

    private static String language(@Nullable String value) throws IOException {
        if (value == null || !value.matches("[A-Za-z]{2,8}(?:-[A-Za-z0-9]{1,8})*")) {
            throw new IOException("Invalid caption language");
        }
        return value.toLowerCase(Locale.ROOT);
    }

    private static void validateText(@Nullable String value, int maximum) throws IOException {
        if (value == null
                || value.codePoints().allMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c))
                || value.codePointCount(0, value.length()) > maximum) {
            throw new IOException("Invalid caption text");
        }
    }

    private static String escapeHtml(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String output(String text) throws IOException {
        // &amp; last: an encoded entity remains encoded after exactly one decoding pass.
        String value = text.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&amp;", "&");
        validateText(value, MAX_OUTPUT_CHARS);
        return value;
    }

    private static String encode(String value) throws IOException {
        //noinspection CharsetObjectCanBeUsed
        return URLEncoder.encode(value, "UTF-8");
    }
}
