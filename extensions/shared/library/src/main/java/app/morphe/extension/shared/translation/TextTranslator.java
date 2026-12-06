/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2269
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.translation;

import android.content.res.Configuration;
import android.text.Html;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;

/**
 * Machine translation of plain text lines, using the public Google endpoint.
 *
 * <p>Lines are sent joined by newlines and come back in the same order, so the
 * caller can map them back one to one.
 */
public final class TextTranslator {

    private static final String GOOGLE_TRANSLATE_URL =
            "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&dt=t&tl=";

/**
 * Romanization (transliteration to Latin script). A concrete target code makes Google
 * transcribe the translation, while the default leaves the source language in charge;
 * {@code sl=auto} stays because naming the source makes some languages answer with nothing.
 */
    private static final String GOOGLE_ROMANIZE_URL =
            "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&dt=t&dt=rm&tl=";

    /**
     * The endpoint a key buys, which answers at the rate the key is paying for rather than at
     * whatever the free one is willing to give an anonymous caller today.
     *
     * <p>It takes each line as its own {@code q}, so the lines come back one to one instead of
     * being joined with newlines and split again - which is what the free endpoint forces, and
     * what loses a line whenever it decides to break a sentence somewhere else.
     */
    private static final String GOOGLE_TRANSLATE_KEYED_URL =
            "https://translation.googleapis.com/language/translate/v2?key=";

    /**
     * {@code gtx} is rate limited by address in bursts that outlive a retry with backoff, and
     * a limited address gets no answer at all until the burst passes. The client the web
     * translator itself uses answers the same requests over the same host in that situation,
     * so it is worth one try once the primary has spent its whole round. Both parse to the
     * same response shape, which is the only part the caller depends on.
     */
    private static final String GOOGLE_TRANSLATE_FALLBACK_URL =
            "https://translate.googleapis.com/translate_a/single?client=dict-chrome-ex&sl=auto&dt=t&tl=";

    private static final String GOOGLE_ROMANIZE_FALLBACK_URL =
            "https://translate.googleapis.com/translate_a/single?client=dict-chrome-ex&sl=auto&dt=t&dt=rm&tl=";

    /**
     * Endpoint of the website translator. It does not answer 429 to a burst of single texts like
     * {@code gtx} does, so it suits a caller that translates many short texts as they arrive.
     */
    private static final String GOOGLE_TRANSLATE_HTML_URL =
            "https://translate-pa.googleapis.com/v1/translateHtml";

    /**
     * Public key the website translator sends. If Google replaces it, the requests fail and
     * {@code gtx} is used instead.
     */
    private static final String GOOGLE_TRANSLATE_HTML_API_KEY = "AIzaSyATBXajvzQLTDHEQbcpq0Ihe0vWDHmO520";

    /** A translation nobody reads, so the source keeps its own script. */
    private static final String DEFAULT_ROMANIZATION_TARGET = "en";

    /** Japanese is the one language whose romanization arrives as one run, and a bar survives it. */
    private static final String LINE_FALLBACK_SEPARATOR = " | ";

    private static final int CONNECT_TIMEOUT_MILLISECONDS = 10_000;
    private static final int READ_TIMEOUT_MILLISECONDS = 15_000;

    /**
     * The public endpoint is rate limited and intermittently returns 4xx/5xx, so a short
     * retry with backoff turns most transient blips into successful translations.
     */
    private static final int MAX_ATTEMPTS = 3;
    private static final long INITIAL_BACKOFF_MILLISECONDS = 500;

    /**
     * Batches are built by character budget rather than line count, so request
     * sizes stay uniform regardless of how long the lines are.
     */
    public static final int MAXIMUM_BATCH_CHARACTERS = 4_000;

    /** A rate limited response is a whole HTML page, of which only the start is worth logging. */
    private static final int MAXIMUM_ERROR_CHARACTERS = 200;

    /** Language setting value for the language of the device. */
    private static final String DEVICE_LANGUAGE = "default";

    private TextTranslator() {
    }

    /**
     * A translated text.
     *
     * @param detectedLanguage The language of the original text, or null if it is not known.
     */
    public record Translation(String text, @Nullable String detectedLanguage) {
    }

    private interface ResponseParser<T> {
        T parse(JSONArray response) throws JSONException;
    }

    /**
     * Raised when the endpoint answers with anything other than 200, so callers can
     * tell a rate limit from a network failure and react to the status code.
     */
    public static final class TranslationHttpException extends Exception {
        public final int statusCode;

        public TranslationHttpException(int statusCode, @NonNull String message) {
            super(message);
            this.statusCode = statusCode;
        }
    }

    /**
     * @param language The value of a language setting, either a language code or {@code default}
     *                 for the language of the device.
     * @return The language as a Google Translate language code.
     */
    public static String resolveLanguage(String language) {
        if (DEVICE_LANGUAGE.equalsIgnoreCase(language)) {
            Configuration configuration = Utils.getContext().getResources().getConfiguration();
            language = getLanguageCode(configuration.getLocales().isEmpty()
                    ? Locale.getDefault()
                    : configuration.getLocales().get(0));
        }
        return switch (language.toLowerCase(Locale.ROOT)) {
            case "fil" -> "tl";
            case "nb", "nn" -> "no";
            case "in" -> "id";
            case "iw" -> "he";
            case "ji" -> "yi";
            case "kmr" -> "ku";
            default -> language;
        };
    }

    private static String getLanguageCode(Locale locale) {
        String language = locale.getLanguage();
        if ("zh".equals(language)) {
            String country = locale.getCountry();
            return "Hant".equals(locale.getScript()) || "TW".equals(country)
                    || "HK".equals(country) || "MO".equals(country) ? "zh-TW" : "zh-CN";
        }
        if ("pt".equals(language) && "PT".equals(locale.getCountry())) {
            return "pt-PT";
        }
        return language.isEmpty() ? "en" : language;
    }

    /**
     * Splits lines into batches that each stay within {@link #MAXIMUM_BATCH_CHARACTERS}.
     * A single line longer than the budget is kept in a batch of its own.
     *
     * @param budget Maximum characters per batch.
     */
    @NonNull
    public static List<List<String>> splitByCharacterBudget(@NonNull List<String> lines, int budget) {
        List<List<String>> batches = new ArrayList<>();
        List<String> current = new ArrayList<>();
        int currentLength = 0;

        for (String line : lines) {
            final int length = line.length() + 1;
            if (!current.isEmpty() && currentLength + length > budget) {
                batches.add(current);
                current = new ArrayList<>();
                currentLength = 0;
            }
            current.add(line);
            currentLength += length;
        }

        if (!current.isEmpty()) {
            batches.add(current);
        }
        return batches;
    }

    /**
     * Lines as a service translated them, along with the language it read them as.
     */
    public static final class Translated {
        public final List<String> lines;

        /**
         * The language the service says it recognised, or null when it did not say.
         */
        @Nullable
        public final String sourceLanguage;

        public Translated(List<String> lines, @Nullable String sourceLanguage) {
            this.lines = lines;
            this.sourceLanguage = sourceLanguage;
        }
    }

    /**
     * Translates one batch of lines, through the paid endpoint when a key was given and the free
     * one otherwise. Always call off the main thread.
     *
     * @param apiKey A Google Cloud Translation key, or null to use the free endpoint.
     */
    public static List<String> translate(List<String> lines, String targetLanguage,
                                         @Nullable String apiKey) throws Exception {
        return apiKey == null || apiKey.isEmpty()
                ? translate(lines, targetLanguage)
                : translateWithKey(lines, targetLanguage, apiKey).lines;
    }

    /**
     * Translates one batch of lines through the endpoint a key pays for.
     *
     * @param apiKey A Google Cloud Translation key.
     */
    public static Translated translateWithKey(List<String> lines, String targetLanguage,
                                              String apiKey) throws Exception {
        Utils.verifyOffMainThread();
        final long startTime = System.currentTimeMillis();

        StringBuilder body = new StringBuilder(100 * lines.size());
        body.append("target=").append(encode(targetLanguage)).append("&format=text");
        for (String line : lines) {
            body.append("&q=").append(encode(line));
        }

        HttpURLConnection connection = Requester.openConnection(GOOGLE_TRANSLATE_KEYED_URL
                + encode(apiKey));
        connection.setRequestMethod("POST");
        connection.setConnectTimeout(CONNECT_TIMEOUT_MILLISECONDS);
        connection.setReadTimeout(READ_TIMEOUT_MILLISECONDS);
        connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        connection.setDoOutput(true);

        byte[] encoded = body.toString().getBytes(StandardCharsets.UTF_8);
        connection.setFixedLengthStreamingMode(encoded.length);
        try (OutputStream stream = connection.getOutputStream()) {
            stream.write(encoded);
        }

        final int code = connection.getResponseCode();
        if (code != 200) {
            throw new TranslationHttpException(code, "Translation HTTP status: " + code
                    + " language: " + targetLanguage
                    + " response: " + Requester.parseString(connection));
        }

        JSONArray translations = new JSONObject(Requester.parseString(connection))
                .getJSONObject("data")
                .getJSONArray("translations");

        List<String> translated = new ArrayList<>(translations.length());
        String sourceLanguage = null;
        for (int i = 0, length = translations.length(); i < length; i++) {
            JSONObject translation = translations.getJSONObject(i);
            translated.add(unescape(translation.optString("translatedText", "")));

            if (sourceLanguage == null) {
                String detected = translation.optString("detectedSourceLanguage", "");
                if (!detected.isEmpty()) {
                    sourceLanguage = detected;
                }
            }
        }

        String read = sourceLanguage;
        Logger.printDebug(() -> "Translation complete with a key: " + targetLanguage
                + " lines: " + lines.size()
                + " read as: " + read
                + " fetchTime: " + (System.currentTimeMillis() - startTime) + "ms");
        return new Translated(translated, sourceLanguage);
    }

    /**
     * Undoes the few entities the endpoint writes even when asked for plain text, so that an
     * apostrophe reads as one rather than as {@code &#39;}.
     */
    private static String unescape(String text) {
        if (text.indexOf('&') < 0) {
            return text;
        }
        return text.replace("&#39;", "'")
                .replace("&quot;", "\"")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&nbsp;", " ")
                // Last, so that an escaped ampersand does not turn the text after it into an
                // entity that was never there.
                .replace("&amp;", "&");
    }

    private static String encode(String value) throws Exception {
        //noinspection CharsetObjectCanBeUsed
        return URLEncoder.encode(value, StandardCharsets.UTF_8.name());
    }

    /**
     * Translates one batch of lines. Always call off the main thread.
     *
     * @param targetLanguage Language code such as {@code uk}.
     * @return Translated lines, in the order they were given.
     */
    @NonNull
    public static List<String> translate(@NonNull List<String> lines, @NonNull String targetLanguage)
            throws Exception {
        return requestLines(lines, GOOGLE_TRANSLATE_URL + targetLanguage,
                GOOGLE_TRANSLATE_FALLBACK_URL + targetLanguage, false, false, "\n");
    }

    /**
     * Translates texts in one request with the endpoint of the website translator, and reports
     * the language each was written in. The endpoint answers bursts of requests, so the requests
     * do not need to be paced. Always call off the main thread.
     *
     * @param targetLanguage Language code such as {@code uk}.
     * @return The translations, in the order the texts were given.
     * @see #translateTextsWithGtx(List, String)
     */
    public static List<Translation> translateTexts(List<String> texts, String targetLanguage) throws Exception {
        // The endpoint takes a list of HTML texts, so the texts are escaped to keep characters
        // such as < as they are, and the escaped results are decoded again.
        // Request: [[[texts], source, target], "wt_lib"]
        JSONArray encoded = new JSONArray();
        for (String text : texts) {
            encoded.put(TextUtils.htmlEncode(text));
        }
        JSONArray request = new JSONArray()
                .put(encoded)
                .put("auto")
                .put(targetLanguage);
        JSONArray body = new JSONArray().put(request).put("wt_lib");

        // Response: [[translated texts], [detected languages]]
        JSONArray response = new JSONArray(post(GOOGLE_TRANSLATE_HTML_URL,
                "application/json+protobuf", body.toString(),
                "X-Goog-API-Key", GOOGLE_TRANSLATE_HTML_API_KEY, "Website translation"));
        JSONArray translated = response.getJSONArray(0);
        if (translated.length() != texts.size()) {
            throw new JSONException("Translated " + translated.length() + " texts instead of " + texts.size());
        }
        JSONArray detected = response.optJSONArray(1);
        List<Translation> translations = new ArrayList<>(texts.size());
        for (int i = 0, length = translated.length(); i < length; i++) {
            String text = Html.fromHtml(translated.getString(i), Html.FROM_HTML_MODE_LEGACY).toString();
            String language = detected == null || detected.isNull(i) ? null : detected.getString(i);
            translations.add(new Translation(text, language == null || language.isEmpty() ? null : language));
        }
        return translations;
    }

    /**
     * Same as {@link #translateTexts(List, String)} with the gtx endpoint, which answers 429 above
     * about one request per second, so the caller must pace the requests.
     * The texts are sent joined by newlines, and the language is only reported for a single text.
     */
    public static List<Translation> translateTextsWithGtx(List<String> texts, String targetLanguage) throws Exception {
        StringBuilder joined = new StringBuilder();
        for (String text : texts) {
            if (joined.length() > 0) {
                joined.append('\n');
            }
            joined.append(text.replace('\n', ' '));
        }
        return request(joined.toString(), GOOGLE_TRANSLATE_URL + targetLanguage,
                GOOGLE_TRANSLATE_FALLBACK_URL + targetLanguage, false, response -> {
                    String[] lines = joinSentences(response.getJSONArray(0)).split("\n", -1);
                    if (lines.length != texts.size()) {
                        throw new JSONException("Translated " + lines.length + " lines instead of " + texts.size());
                    }
                    // Index 2 of the response holds the detected language of all the texts.
                    String detected = texts.size() > 1 || response.isNull(2) ? null : response.getString(2);
                    List<Translation> translations = new ArrayList<>(lines.length);
                    for (String line : lines) {
                        translations.add(new Translation(line,
                                detected == null || detected.isEmpty() ? null : detected));
                    }
                    return translations;
                });
    }

/**
 * Romanizes one batch of lines. Always call off the main thread.
 *
 * @param targetLanguage Language code such as {@code yue}, or {@code DEFAULT} for the
 *                       language the lyrics are written in.
 */
    @NonNull
    public static List<String> romanize(@NonNull List<String> lines,
                                        @NonNull String targetLanguage) throws Exception {
        final String url = GOOGLE_ROMANIZE_URL + targetCode(targetLanguage);
        final String fallbackUrl = GOOGLE_ROMANIZE_FALLBACK_URL + targetCode(targetLanguage);
        List<String> romanized = requestLines(lines, url, fallbackUrl, true,
                preferTranslated(targetLanguage), "\n");
        if (romanized.size() == lines.size() || containsSeparator(lines)) {
            return romanized;
        }

        // A count that does not match leaves the caller nothing to map, so the bar is worth one more request.
        List<String> split = requestLines(lines, url, fallbackUrl, true,
                preferTranslated(targetLanguage), LINE_FALLBACK_SEPARATOR);
        return split.size() == lines.size() ? split : romanized;
    }

    @NonNull
    private static String targetCode(@NonNull String targetLanguage) {
        return isDefault(targetLanguage)
                ? DEFAULT_ROMANIZATION_TARGET
                : targetLanguage.toLowerCase(Locale.ROOT);
    }

    /** A chosen language is transcribed in the translation, which Google keeps in the other field. */
    private static boolean preferTranslated(@NonNull String targetLanguage) {
        return !isDefault(targetLanguage);
    }

    private static boolean isDefault(@NonNull String targetLanguage) {
        return "DEFAULT".equalsIgnoreCase(targetLanguage);
    }

    /** Whether a line already holds a bar, which would make the fallback split it wrongly. */
    private static boolean containsSeparator(@NonNull List<String> lines) {
        for (String line : lines) {
            if (line.contains(LINE_FALLBACK_SEPARATOR) || line.contains("|")) {
                return true;
            }
        }
        return false;
    }

/**
 * Sends one batch and returns the per-line result. A rate limit outlives a short backoff,
 * so moving on to the other client is only worth trying once the retries are spent.
 */
    @NonNull
    private static List<String> requestLines(@NonNull List<String> lines,
                                             @NonNull String url,
                                             @NonNull String fallbackUrl,
                                             boolean romanize,
                                             boolean preferTranslatedRomanization,
                                             @NonNull String lineSeparator) throws Exception {
        StringBuilder joined = new StringBuilder(100 * lines.size());
        for (String line : lines) {
            if (Utils.isNotEmpty(joined)) {
                joined.append(lineSeparator);
            }
            joined.append(line);
        }

        return request(joined.toString(), url, fallbackUrl, romanize, response -> {
            // Response: [[["translated","original",null,"romanized",...],...],...]
            JSONArray sentences = response.getJSONArray(0);
            return romanize
                    ? extractRomanizedLines(sentences, preferTranslatedRomanization, lineSeparator)
                    : Arrays.asList(joinSentences(sentences).split("\n", -1));
        });
    }

    /**
     * Sends one text and parses the response, with the retries described in {@link #requestLines}.
     */
    private static <T> T request(String text, String url, String fallbackUrl, boolean romanize,
                                 ResponseParser<T> parser) throws Exception {
        Exception lastFailure = null;
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            if (attempt > 0) {
                try {
                    Thread.sleep(INITIAL_BACKOFF_MILLISECONDS * attempt);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }

            try {
                return send(text, url, romanize, parser);
            } catch (TranslationHttpException ex) {
                lastFailure = ex;
                // Only these errors can go away when the request is sent again.
                final int code = ex.statusCode;
                if (code != 403 && code != 404 && code != 429 && (code < 500 || code > 599)) break;
            } catch (IOException ex) {
                lastFailure = ex;
            }
        }

        try {
            return send(text, fallbackUrl, romanize, parser);
        } catch (Exception fallbackFailure) {
            Logger.printDebug(() -> "The fallback client failed as well", fallbackFailure);
        }

        throw lastFailure;
    }

    private static <T> T send(String text, String url, boolean romanize,
                              ResponseParser<T> parser) throws Exception {
        //noinspection CharsetObjectCanBeUsed
        String body = "q=" + URLEncoder.encode(text, "UTF-8");
        String response = post(url, "application/x-www-form-urlencoded", body, null, null,
                romanize ? "Romanization" : "Translation");
        return parser.parse(new JSONArray(response));
    }

    /**
     * Sends a POST request. Always call off the main thread.
     *
     * @param headerName  Name of an extra header such as the API key, or null for none.
     * @param requestName Name of the request in the error message.
     * @return The response body.
     * @throws TranslationHttpException If the status code is not 200.
     */
    static String post(String url, String contentType, String body,
                       @Nullable String headerName, @Nullable String headerValue,
                       String requestName) throws Exception {
        Utils.verifyOffMainThread();

        HttpURLConnection connection = null;
        try {
            connection = Requester.openConnection(url);
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(CONNECT_TIMEOUT_MILLISECONDS);
            connection.setReadTimeout(READ_TIMEOUT_MILLISECONDS);
            connection.setRequestProperty("Content-Type", contentType);
            connection.setRequestProperty("User-Agent", "Mozilla/5.0");
            if (headerName != null) {
                connection.setRequestProperty(headerName, headerValue);
            }
            connection.setDoOutput(true);

            byte[] payload = body.getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(payload.length);
            try (OutputStream stream = connection.getOutputStream()) {
                stream.write(payload);
            }

            final int code = connection.getResponseCode();
            if (code == Requester.HTTP_STATUS_CODE_SUCCESS) {
                return Requester.parseString(connection);
            }

            // A non-2xx response: read the body through the error stream, because
            // parseString() would throw on the error stream and hide the real status.
            String response = Requester.parseErrorString(connection);
            String responseStart = response.substring(0,
                    Math.min(response.length(), MAXIMUM_ERROR_CHARACTERS));
            throw new TranslationHttpException(code,
                    requestName + " HTTP status: " + code + " response: " + responseStart);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static String joinSentences(JSONArray sentences) throws JSONException {
        StringBuilder result = new StringBuilder();
        for (int i = 0, length = sentences.length(); i < length; i++) {
            result.append(sentences.getJSONArray(i).getString(0));
        }
        return result.toString();
    }

    /**
     * One romanization covers the whole batch and arrives after the per-line segments: index 3
     * holds the source, index 2 the translation, and only one of them is ever asked for.
     */
    @NonNull
    private static List<String> extractRomanizedLines(@NonNull JSONArray sentences,
                                                      boolean preferTranslated,
                                                      @NonNull String lineSeparator) {
        final JSONArray last = sentences.optJSONArray(sentences.length() - 1);
        final String source = last != null ? last.optString(3) : "";
        final String translated = last != null ? last.optString(2) : "";
        final String first = preferTranslated ? translated : source;
        final String second = preferTranslated ? source : translated;
        String romanized = first.isEmpty() ? second : first;
        if ("null".equals(romanized)) {
            romanized = "";
        }
        return splitRomanized(romanized, lineSeparator);
    }

    /** Cuts the batch romanization back into the lines that were sent. */
    @NonNull
    private static List<String> splitRomanized(@NonNull String romanized,
                                              @NonNull String lineSeparator) {
        if (LINE_FALLBACK_SEPARATOR.equals(lineSeparator)) {
            List<String> lines = new ArrayList<>();
            for (String line : romanized.split("\\|", -1)) {
                lines.add(line.trim());
            }
            return lines;
        }
        return Arrays.asList(romanized.split("\n", -1));
    }
}
