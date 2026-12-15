/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2269
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.derive;

import static app.morphe.extension.shared.StringRef.str;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.Logger;

public final class OpenAIClient {

    /**
     * The prompt template sent to the AI endpoint. One template covers both tasks;
     * {@link #renderPrompt} fills in its variables:
     * <ul>
     *   <li>{@code {task}} - "translation" or "romanization"</li>
     *   <li>{@code {language}} - the target language</li>
     *   <li>{@code {title}}, {@code {artist}} - the song</li>
     *   <li>{@code {count}} - the number of lines</li>
     *   <li>{@code {lines}} - the lyric lines, one per line</li>
     * </ul>
     * Unknown variables are left as typed.
     */
    public static final String DEFAULT_PROMPT = """
            You are a professional lyrics {task} engine. Perform {task} on every line below for {language}, keeping the original meaning, tone and punctuation.
            Song: {title} by {artist}
            
            Output format: Number every result on its own line, like:
            1. first result
            2. second result
            
            CRITICAL RULES:
            - Output exactly {count} numbered lines (same as input count)
            - Number format: "N. text" (number, period, space, text)
            - Do NOT include the original lines in your output
            - Do NOT use "Line N:" format
            - Follow the standard {language} conventions for {task}; no annotations, notes or tone marks
            - If a line already needs no {task}, output one "SKIP" for it
            - Output ONLY the {task}. No reasoning, no explanations, no step-by-step thinking.
            
            {lines}""";
    /**
     * The prompt template for the section task. Where {@link #DEFAULT_PROMPT} rewrites each line,
     * this one labels it: only the line opening a section is named, every other line is skipped,
     * so the returned list maps onto {@code LyricsLine.songPart()} without any post-processing.
     */
    public static final String SECTION_PROMPT = """
            You are a music structure analyst. Analyze the lyrics below and label the song structure.
            Song: {title} by {artist}
            
            For every line, output the section that line opens. Only the FIRST line of a section carries its name; every other line that continues the same section is output as "SKIP".
            
            Use these exact section names:
            Intro, Verse, Pre-Chorus, Chorus, Hook, Refrain, Bridge, Instrumental, Transition, False-Chorus, Outro, Reprise
            
            CRITICAL RULES:
            - Output exactly {count} numbered lines (same as input count)
            - Number format: "N. text" (number, period, space, text)
            - First line of a section: its name. All other lines: literally just "SKIP" (do NOT repeat or append the lyric text)
            - Repeated sections are numbered in order: Verse 1, Verse 2, Chorus 1, Chorus 2
            - Pick the most specific name from the list above
            - Output ONLY the labels. No reasoning, no explanations.
            
            {lines}""";
    /**
     * The prompt template for ruby. Each line comes back as it was, with the reading of every
     * kanji word in brackets right after it, which {@code RubyGenerator} then reads.
     */
    public static final String RUBY_PROMPT = """
            You are a professional reading engine. Add the {language} reading of every word written with kanji to each lyric line below.
            Song: {title} by {artist}
            
            Write the reading in square brackets right after the word, including its okurigana, like:
            1. 深く[ふかく]沈む[しずむ]
            2. 君[きみ]の名前[なまえ]
            
            CRITICAL RULES:
            - Output exactly {count} numbered lines (same as input count)
            - Number format: "N. text" (number, period, space, text)
            - Keep every line exactly as written, adding only the bracketed readings
            - Do not add readings to words written only in kana or Latin letters
            - If a line has no kanji, output one "SKIP" for it
            - Output ONLY the lines. No reasoning, no explanations.
            
            {lines}""";
    /** Story-card summary prompt; placeholders are filled by {@link #renderPrompt}. */
    public static final String STORY_PROMPT = """
            You are a senior music editor and critic. Using the [METADATA], [EXTERNAL REFERENCES]
            (possibly empty) and [FULL LYRICS] below, write a concise single-song story card for a
             listener. Write everything in {language}, except "one_line_hook": keep it in the song's
             original language, quoted verbatim from [FULL LYRICS], and never translate it.
             All three long fields ("lyric_story", "background" and "key_metaphor") must be complete
             passages of at most 80 words.


            STRICT RULES:
            1. Separate facts from interpretation. Only put creation background, real events or
               sampling sources into "background" when [EXTERNAL REFERENCES] explicitly state them.
               If references are empty or say nothing usable, "background" MUST be null. Never
               invent the artist's motives or gossip. Keep it one complete passage of at most 80
               words; never cut it short or append an ellipsis.
            2. "lyric_story": using the lyrics together with the references, write ONE complete,
               self-contained narrative of what the song tells and what it feels like, in at most
               80 words. Never cut a sentence short or append an ellipsis.
            3. "key_metaphor": point out one or two core metaphors, double meanings or cultural
               references in one complete passage of at most 120 words, or null when there is none.
               Never cut it short or append an ellipsis.
            4. "mood_tags": 2-3 precise atmosphere words.
            5. "one_line_hook": ONE short line under 30 characters, copied verbatim from [FULL LYRICS]
               in the song's original language. Do not translate, paraphrase or write it in
               {language}; if no line fits, use an empty string.
            6. "has_verified_bg": true only when a reference explicitly provides verified background.

            Return ONLY the following JSON, with no markdown fence and no extra text:
            {
              "has_verified_bg": true/false,
              "one_line_hook": "hook text",
              "background": "objective background and release story, or null",
              "lyric_story": "lyric-based story and emotional core",
              "key_metaphor": "core imagery or double meaning, or null",
              "mood_tags": ["tag1", "tag2"]
            }

            [METADATA]
            Song: {title} by {artist}
            {facts}

            [FULL LYRICS]
            {lines}""";
    /** Word-cloud keyword prompt; placeholders are filled by {@link #renderPrompt}. */
    public static final String KEYWORD_PROMPT = """
            You are a music analyst. Extract the key themes, imagery and emotion keywords from the lyrics below.
            Song: {title} by {artist}

            Write every keyword in {language}. Output ONLY a numbered list of keyword and weight, one per line, like:
            1. keyword|5
            2. another keyword|3

            The weight must be an integer from 5 (most important) down to 1 (least important), assigned in descending order. Aim for 5-12 items. Prefer vivid, meaningful words over filler. No reasoning, no explanations, no sentences.

            {lines}""";

    private static final int CONNECT_TIMEOUT_MS = 20_000;
    /** For the connection test and the model list. */
    private static final int READ_TIMEOUT_MS = 45_000;
    /** A reasoning model can think for minutes before it answers, more so at a higher effort. */
    private static final int READ_TIMEOUT_LOW_MS = 75_000;
    private static final int READ_TIMEOUT_MEDIUM_MS = 120_000;
    private static final int READ_TIMEOUT_HIGH_MS = 180_000;
    private static final int READ_TIMEOUT_XHIGH_MS = 240_000;
    private static final int MAX_CHARS = 10_000;
    private static final String EFFORT_MEDIUM = "medium";
    private static final String EFFORT_HIGH = "high";
    public static final String EFFORT_XHIGH = "xhigh";
    private static final String MODELS_PATH_SUFFIX = "/models";
    private static final String CHAT_PATH = "/chat/completions";
    private static final String COMPLETIONS_PATH = "/completions";
    /** "/v1", "/v1beta/openai", "/compatible-mode/v1" and the like. */
    private static final Pattern VERSION_SEGMENT =
            Pattern.compile("(?:/[^/]+)*/v\\d+(?:[a-z]+)?(?:/[^/]+)*");
    /** A leading "1." or "1)" a model may put before a line it does not number fully. */
    private static final Pattern LINE_NUMBER_PREFIX = Pattern.compile("^\\d+[.)\\]:\\-]\\s*");
    private static final Pattern NUMBERED_LINE_PATTERN =
            Pattern.compile("^(?:Line\\s+)?(\\d{1,4})[.)\\]:\\-]\\s*(.*)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern SKIP_TOKEN_PATTERN = Pattern.compile(
            "^(?:\\[SKIP]|<SKIP>|\\(SKIP\\))(?:\\s.*|\\s*[:.\\-–—|].*)?$|"
                    + "^SKIP(?:\\s*[:.\\-–—|].*)?$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PROMPT_VARIABLE = Pattern.compile("\\{(\\w+)\\}");

    /**
     * Why the last {@link #request} on this thread failed, or null if it did not or the reason
     * is unknown. Kept per thread, since requests run on several background threads at once.
     */
    private static final ThreadLocal<String> LAST_ERROR = new ThreadLocal<>();

    private OpenAIClient() {
    }

    /** Why the last {@link #request} on this thread failed, cleared once read. */
    @Nullable
    public static String consumeLastError() {
        final String error = LAST_ERROR.get();
        LAST_ERROR.remove();
        return error;
    }

    private static int readTimeoutForEffort(String effort) {
        return switch (effort.toLowerCase(Locale.ROOT)) {
            case EFFORT_XHIGH -> READ_TIMEOUT_XHIGH_MS;
            case EFFORT_HIGH -> READ_TIMEOUT_HIGH_MS;
            case EFFORT_MEDIUM -> READ_TIMEOUT_MEDIUM_MS;
            default -> READ_TIMEOUT_LOW_MS;
        };
    }

    /** Validates with the stored extra headers and body. */
    public static boolean validateConfig(String baseUrl, String apiToken, String model) {
        return validationError(baseUrl, apiToken, model, Settings.LYRICS_AI_EXTRA_HEADERS.get(),
                Settings.LYRICS_AI_EXTRA_BODY.get(), reasoningEffort()) == null;
    }

    /** Validates the endpoint's own headers, body and effort. */
    public static boolean validateConfig(LyricsAiEndpointConfig.Endpoint config) {
        return validationError(config) == null;
    }

    /** Validate and detect protocol; no UI protocol selector required. */
    public static AiProtocolDetector.ValidationResult validateAndDetect(LyricsAiEndpointConfig.Endpoint config) {
        return AiProtocolDetector.validateAndDetect(config);
    }

    /** Null when the endpoint answers, otherwise why it did not. Native protocols dispatch here. */
    @Nullable
    public static String validationError(LyricsAiEndpointConfig.Endpoint config) {
        final String baseUrl = config.baseUrl();
        final String apiToken = config.apiToken();
        final String model = config.model();
        if (baseUrl == null || baseUrl.trim().isEmpty()
                || model == null || model.trim().isEmpty()) {
            return str("morphe_music_lyrics_ai_config_status_invalid");
        }
        final AiProtocol protocol = config.protocol() == null
                ? AiProtocol.OPENAI_COMPATIBLE : config.protocol();
        if (protocol == AiProtocol.GEMINI) {
            return GeminiNativeClient.validationError(baseUrl, apiToken, model, config.reasoningEffort());
        }
        if (protocol == AiProtocol.ANTHROPIC) {
            return AnthropicNativeClient.validationError(baseUrl, apiToken, model, config.reasoningEffort());
        }
        return validationError(baseUrl, apiToken, model, config.extraHeaders(), config.extraBody(),
                effortOf(config));
    }

    /** The endpoint effort as a request field, never null. */
    private static String effortOf(LyricsAiEndpointConfig.Endpoint config) {
        final String effort = config.reasoningEffort();
        return effort == null ? "" : effort.trim();
    }

    /**
     * @param extraHeaders The headers to send, which may not be saved yet.
     * @param extraBody    The body keys to send, which may not be saved yet.
     * @param effort       The reasoning effort to send, which may not be saved yet.
     * @return Null when the endpoint answers, otherwise why it did not. An endpoint that explains
     *         its refusal is quoted, so a retired model or a rejected key says so.
     */
    @Nullable
    public static String validationError(String baseUrl, String apiToken, String model,
                                         String extraHeaders, String extraBody, String effort) {
        if (baseUrl == null || baseUrl.trim().isEmpty()
                || model == null || model.trim().isEmpty()) {
            return str("morphe_music_lyrics_ai_config_status_invalid");
        }
        // The body the feature sends, so a parameter the model refuses fails here and not
        // at playback. A token limit is left out for the same reason: reasoning models
        // refuse max_tokens, and the feature never sends it.
        final ChatResult result = sendChatWithEffortFallback(baseUrl, apiToken, model, "hi", null,
                extraHeaders, extraBody, effort.trim(), READ_TIMEOUT_MS);
        if (result.ok()) {
            // HTTP 200 alone is not protocol proof; require OpenAI-compatible content.
            try {
                if (parseContentFromChoices(result.body()) == null) {
                    return "HTTP 200 but no OpenAI-compatible content";
                }
            } catch (JSONException e) {
                return "HTTP 200 but the response is not OpenAI-compatible";
            }
            return null;
        }
        Logger.printDebug(() -> "AI endpoint validation failed with " + result.code()
                + ": " + result.body(), result.exception());
        return result.failureReason();
    }

    /**
     * Whether a 400 answer refuses the reasoning effort. Endpoints word this differently, and some
     * refuse any parameter they do not know.
     */
    private static boolean isEffortRejected(String errorBody) {
        final String lower = errorBody.toLowerCase(Locale.ROOT);
        return lower.contains("reasoning")
                || lower.contains(EFFORT_XHIGH)
                || lower.contains("unsupported")
                || lower.contains("unknown field")
                || lower.contains("extra inputs are not permitted");
    }

    public static String[] fetchReasoningEfforts(String baseUrl, String apiToken, String model) {
        return fetchReasoningEfforts(baseUrl, apiToken, model,
                Settings.LYRICS_AI_EXTRA_HEADERS.get());
    }

    private static String[] fetchReasoningEfforts(String baseUrl, String apiToken, String model,
                                                  @Nullable String extraHeaders) {
        final String models = listModels(baseUrl, apiToken, extraHeaders);
        if (models == null) {
            return new String[0];
        }
        try {
            return parseSupportedEfforts(models, model);
        } catch (JSONException e) {
            Logger.printDebug(() -> "Could not read supported reasoning efforts", e);
            return new String[0];
        }
    }

    public static String[] fetchReasoningEfforts(LyricsAiEndpointConfig.Endpoint config) {
        final AiProtocol protocol = config.protocol() == null
                ? AiProtocol.OPENAI_COMPATIBLE : config.protocol();
        if (protocol == AiProtocol.GEMINI) {
            return GeminiNativeClient.reasoningEfforts(config.model());
        }
        if (protocol == AiProtocol.ANTHROPIC) {
            return AnthropicNativeClient.REASONING_EFFORTS.clone();
        }
        return fetchReasoningEfforts(config.baseUrl(), config.apiToken(), config.model(),
                config.extraHeaders());
    }

    /** The ids of the models the endpoint lists, empty when it lists none. */
    public static List<String> fetchModels(String baseUrl, @Nullable String apiToken) {
        return fetchModels(baseUrl, apiToken, Settings.LYRICS_AI_EXTRA_HEADERS.get());
    }

    private static List<String> fetchModels(String baseUrl, @Nullable String apiToken,
                                            @Nullable String extraHeaders) {
        List<String> ids = new ArrayList<>();
        final String models = listModels(baseUrl, apiToken, extraHeaders);
        if (models == null) {
            return ids;
        }
        try {
            JSONArray data = new JSONObject(models).optJSONArray("data");
            if (data != null) {
                for (int i = 0; i < data.length(); i++) {
                    String id = data.getJSONObject(i).optString("id", "");
                    if (!id.isEmpty()) {
                        ids.add(id);
                    }
                }
            }
        } catch (JSONException e) {
            Logger.printDebug(() -> "Could not read the model list", e);
        }
        return ids;
    }

    /** Endpoint-aware model list; native protocols use their own listing. */
    public static List<String> fetchModels(LyricsAiEndpointConfig.Endpoint config) {
        final AiProtocol protocol = config.protocol() == null
                ? AiProtocol.OPENAI_COMPATIBLE : config.protocol();
        if (protocol == AiProtocol.GEMINI) {
            return GeminiNativeClient.fetchModels(config.baseUrl(), config.apiToken());
        }
        if (protocol == AiProtocol.ANTHROPIC) {
            return AnthropicNativeClient.fetchModels(config.baseUrl(), config.apiToken());
        }
        return fetchModels(config.baseUrl(), config.apiToken(), config.extraHeaders());
    }

    /** The raw response of the endpoint's model list, or null if it has none. */
    @Nullable
    private static String listModels(String baseUrl, @Nullable String apiToken,
                                     @Nullable String extraHeaders) {
        final String url = modelsUrl(chatUrl(baseUrl));
        if (url == null) {
            return null;
        }
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            try {
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(READ_TIMEOUT_MS);
                if (apiToken != null && !apiToken.isEmpty()) {
                    conn.setRequestProperty("Authorization", "Bearer " + apiToken);
                }
                applyExtraHeaders(conn, extraHeaders);
                if (conn.getResponseCode() != 200) {
                    return null;
                }
                return readResponse(conn);
            } finally {
                conn.disconnect();
            }
        } catch (Exception e) {
            Logger.printDebug(() -> "Could not list the models of " + url, e);
            return null;
        }
    }

    /**
     * The address to call, whether the user gave the endpoint or the service root. A path ending in
     * a version segment gets the rest of the endpoint appended; any other path is left alone.
     */
    static String chatUrl(@Nullable String baseUrl) {
        if (baseUrl == null) {
            return null;
        }
        String base = baseUrl.trim();
        if (base.isEmpty()) {
            return null;
        }
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        if (base.endsWith(CHAT_PATH) || base.endsWith(COMPLETIONS_PATH)) {
            return base;
        }
        final int scheme = base.indexOf("://");
        final int slash = base.indexOf('/', scheme + 3);
        if (slash < 0) {
            return base + CHAT_PATH;
        }
        final String path = base.substring(slash);
        if (path.isEmpty() || VERSION_SEGMENT.matcher(path).matches()) {
            return base + CHAT_PATH;
        }
        return base;
    }

    private static String modelsUrl(@Nullable String chatUrl) {
        if (chatUrl == null) {
            return null;
        }
        String path = chatUrl;
        for (String suffix : new String[]{CHAT_PATH, COMPLETIONS_PATH}) {
            if (path.endsWith(suffix)) {
                path = path.substring(0, path.length() - suffix.length());
                break;
            }
        }
        while (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        return path.endsWith(MODELS_PATH_SUFFIX) ? path : path + MODELS_PATH_SUFFIX;
    }

    private static String[] parseSupportedEfforts(String json, String model) throws JSONException {
        final String trimmed = json.trim();
        JSONArray entries;
        if (trimmed.startsWith("[")) {
            entries = new JSONArray(trimmed);
        } else {
            final JSONObject root = new JSONObject(trimmed);
            entries = root.optJSONArray("data");
            if (entries == null) {
                entries = root.optJSONArray("models");
            }
        }
        if (entries == null) {
            return new String[0];
        }
        for (int i = 0; i < entries.length(); i++) {
            final JSONObject entry = entries.optJSONObject(i);
            if (entry == null || !describesSameModel(entry, model)) {
                continue;
            }
            final Object reasoning = entry.opt("reasoning");
            if (!(reasoning instanceof JSONObject detail)) {
                // A plain true/false says the model reasons but not how hard, so there is nothing
                // to choose from and the parameter is not worth offering.
                return new String[0];
            }
            final JSONArray efforts = detail.optJSONArray("supported_efforts");
            if (efforts == null || efforts.length() == 0) {
                return new String[0];
            }
            final List<String> values = new ArrayList<>(efforts.length());
            for (int j = 0; j < efforts.length(); j++) {
                final String value = efforts.optString(j, "").trim();
                if (!value.isEmpty() && !values.contains(value)) {
                    values.add(value);
                }
            }
            return values.toArray(new String[0]);
        }
        return new String[0];
    }

    private static boolean describesSameModel(JSONObject entry, String model) {
        if (model == null) {
            return false;
        }
        final String wanted = model.trim();
        for (String key : new String[]{"id", "name", "canonical_slug"}) {
            final String candidate = entry.optString(key, "").trim();
            if (candidate.isEmpty()) {
                continue;
            }
            if (candidate.equalsIgnoreCase(wanted)
                    || stripVariant(candidate).equalsIgnoreCase(stripVariant(wanted))) {
                return true;
            }
        }
        final JSONArray aliases = entry.optJSONArray("aliases");
        if (aliases != null) {
            for (int i = 0; i < aliases.length(); i++) {
                if (aliases.optString(i, "").equalsIgnoreCase(wanted)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String stripVariant(String id) {
        final int colon = id.indexOf(':');
        return colon > 0 ? id.substring(0, colon) : id;
    }

    /** The stored effort, sent as typed, or empty when nothing is stored. */
    @SuppressWarnings("ConstantValue")
    public static String reasoningEffort() {
        final String configured = Settings.LYRICS_AI_REASONING_EFFORT.get();
        if (configured != null && !configured.trim().isEmpty()) {
            return configured.trim();
        }
        return "";
    }

    /** An array or a bare value has no keys to lay over a body, so neither counts as one. */
    public static boolean isValidExtraBody(@Nullable String body) {
        if (body == null) return true;
        final String trimmed = body.trim();
        if (trimmed.isEmpty()) return true;
        try {
            new JSONObject(trimmed);
            return true;
        } catch (JSONException e) {
            return false;
        }
    }

    /**
     * A header list has the same shape as a body, but a value has to fit on one line and a name
     * cannot be blank, so those are refused here rather than left to fail when a request is made.
     */
    public static boolean isValidExtraHeaders(@Nullable String headers) {
        if (headers == null) return true;
        final String trimmed = headers.trim();
        if (trimmed.isEmpty()) return true;
        try {
            final JSONObject parsed = new JSONObject(trimmed);
            final Iterator<String> keys = parsed.keys();
            while (keys.hasNext()) {
                final String key = keys.next();
                final Object value = parsed.get(key);
                if (key.trim().isEmpty() || !(value instanceof String text)
                        || text.indexOf('\r') >= 0 || text.indexOf('\n') >= 0) {
                    return false;
                }
            }
            return true;
        } catch (JSONException e) {
            return false;
        }
    }

    /**
     * Adds the headers the endpoint asks for. An empty value removes a header we would otherwise
     * send, so an endpoint that wants its own key instead of a bearer token can drop ours.
     */
    private static void applyExtraHeaders(HttpURLConnection conn, String extra) {
        if (extra == null) return;
        final String trimmed = extra.trim();
        if (trimmed.isEmpty()) return;

        try {
            final JSONObject overlay = new JSONObject(trimmed);
            final Iterator<String> keys = overlay.keys();
            while (keys.hasNext()) {
                final String key = keys.next();
                final String value = overlay.optString(key, "");
                if (value.isEmpty()) {
                    conn.setRequestProperty(key, null);
                } else {
                    conn.setRequestProperty(key, value);
                }
            }
        } catch (JSONException e) {
            // A header list that will not parse is ignored; it must not take the feature down.
            Logger.printDebug(() -> "The extra request headers are not valid JSON");
        }
    }

    /**
     * Two keys stay ours: the model, which has a setting the endpoint was validated against, and the
     * messages, whose length decides where the answer is cut into lines.
     */
    private static void applyExtraBody(JSONObject body, String extra) {
        final String trimmed = extra.trim();
        if (trimmed.isEmpty()) return;

        try {
            final JSONObject overlay = new JSONObject(trimmed);
            final Iterator<String> keys = overlay.keys();
            while (keys.hasNext()) {
                final String key = keys.next();
                if (key.equals("model") || key.equals("messages")) continue;
                // get rather than opt, so an explicit null is sent as the null it was written as.
                body.put(key, overlay.get(key));
            }
        } catch (JSONException e) {
            // An invalid stored body is ignored; it must not take the feature down.
            Logger.printDebug(() -> "The extra request body is not valid JSON");
        }
    }

    /** The chat request body, shared by the feature and the connection test. */
    private static JSONObject chatBody(String model, String userPrompt,
                                       @Nullable String imageJpegBase64, String extraBody,
                                       String effort) throws JSONException {
        JSONObject body = new JSONObject();
        body.put("model", model);
        if (!effort.isEmpty()) {
            body.put("reasoning_effort", effort);
        }

        JSONArray messages = new JSONArray();
        Object content = userPrompt;
        if (imageJpegBase64 != null) {
            content = new JSONArray()
                    .put(new JSONObject().put("type", "text").put("text", userPrompt))
                    .put(new JSONObject().put("type", "image_url").put("image_url",
                            new JSONObject().put("url", "data:image/jpeg;base64," + imageJpegBase64)));
        }
        messages.put(new JSONObject()
                .put("role", "user")
                .put("content", content));
        body.put("messages", messages);

        // Applied last, so user body wins even where it disagrees with the effort.
        applyExtraBody(body, extraBody);
        return body;
    }

    /**
     * Sends a prompt with the stored effort, headers and body.
     *
     * @return The answer, or null with the reason left for {@link #consumeLastError}.
     */
    @Nullable
    static String request(String baseUrl, String apiToken, String model,
                          String userPrompt) {
        final String effort = reasoningEffort();
        return request(baseUrl, apiToken, model,
                Settings.LYRICS_AI_EXTRA_HEADERS.get(), Settings.LYRICS_AI_EXTRA_BODY.get(),
                effort, userPrompt);
    }

    /** Sends a prompt with an explicit effort, headers and body. */
    @Nullable
    static String request(String baseUrl, String apiToken, String model,
                          String extraHeaders, String extraBody, String effort,
                          String userPrompt) {
        return request(baseUrl, apiToken, model, extraHeaders, extraBody, effort, userPrompt, null);
    }

    @Nullable
    private static String request(String baseUrl, String apiToken, String model,
                                  String extraHeaders, String extraBody, String effort,
                                  String userPrompt, @Nullable String imageJpegBase64) {
        LAST_ERROR.remove();
        final String trimmedEffort = effort == null ? "" : effort.trim();
        final ChatResult result = sendChatWithEffortFallback(baseUrl, apiToken, model, userPrompt,
                imageJpegBase64, extraHeaders, extraBody, trimmedEffort, readTimeoutForEffort(trimmedEffort));
        if (!result.ok()) {
            Logger.printDebug(() -> "OpenAI request failed with " + result.code()
                    + ": " + result.body(), result.exception());
            LAST_ERROR.set(result.failureReason());
            return null;
        }
        try {
            return parseContentFromChoices(result.body());
        } catch (JSONException e) {
            Logger.printDebug(() -> "OpenAI response parse failed", e);
            return null;
        }
    }

    /** Endpoint-aware request that dispatches native Gemini/Claude and OpenAI-compatible. */
    @Nullable
    static String request(LyricsAiEndpointConfig.Endpoint config, String userPrompt) {
        return request(config, userPrompt, null);
    }

    /**
     * Endpoint-aware request that dispatches native Gemini/Claude and OpenAI-compatible.
     *
     * @param imageJpegBase64 A JPEG image sent with the prompt, or null for none.
     */
    @Nullable
    public static String request(LyricsAiEndpointConfig.Endpoint config, String userPrompt,
                                 @Nullable String imageJpegBase64) {
        final AiProtocol protocol = config.protocol() == null
                ? AiProtocol.OPENAI_COMPATIBLE : config.protocol();
        if (protocol == AiProtocol.GEMINI) {
            return GeminiNativeClient.request(config.baseUrl(), config.apiToken(),
                    config.model(), config.reasoningEffort(), userPrompt, imageJpegBase64);
        }
        if (protocol == AiProtocol.ANTHROPIC) {
            return AnthropicNativeClient.request(config.baseUrl(), config.apiToken(),
                    config.model(), config.reasoningEffort(), userPrompt, imageJpegBase64);
        }
        return request(config.baseUrl(), config.apiToken(), config.model(),
                config.extraHeaders(), config.extraBody(), effortOf(config), userPrompt, imageJpegBase64);
    }

    /**
     * Sends a chat request. An endpoint that refuses the effort is asked again with "high" in
     * place of "xhigh", then with no effort, since many models take only some levels or none.
     */
    private static ChatResult sendChatWithEffortFallback(
            String baseUrl, @Nullable String apiToken, String model, String userPrompt,
            @Nullable String imageJpegBase64, String extraHeaders, String extraBody, String effort,
            int readTimeoutMs) {
        ChatResult result = sendChat(baseUrl, apiToken, model, userPrompt, imageJpegBase64,
                extraHeaders, extraBody, effort, readTimeoutMs);
        if (effort.isEmpty() || result.code() != HttpURLConnection.HTTP_BAD_REQUEST
                || !isEffortRejected(result.body())) {
            return result;
        }
        if (EFFORT_XHIGH.equalsIgnoreCase(effort)) {
            Logger.printDebug(() -> "Reasoning effort xhigh refused, trying high");
            result = sendChat(baseUrl, apiToken, model, userPrompt, imageJpegBase64,
                    extraHeaders, extraBody, EFFORT_HIGH, readTimeoutMs);
            if (result.ok()) {
                return result;
            }
        }
        Logger.printDebug(() -> "Reasoning effort " + effort + " refused, trying without one");
        return sendChat(baseUrl, apiToken, model, userPrompt, imageJpegBase64,
                extraHeaders, extraBody, "", readTimeoutMs);
    }

    private static ChatResult sendChat(String baseUrl, @Nullable String apiToken, String model,
                                       String userPrompt, @Nullable String imageJpegBase64,
                                       String extraHeaders, String extraBody,
                                       String effort, int readTimeoutMs) {
        HttpURLConnection conn = null;
        try {
            byte[] payload = chatBody(model, userPrompt, imageJpegBase64, extraBody, effort)
                    .toString().getBytes(StandardCharsets.UTF_8);

            conn = (HttpURLConnection) new URL(chatUrl(baseUrl)).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(readTimeoutMs);
            conn.setRequestProperty("Content-Type", "application/json");
            if (apiToken != null && !apiToken.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + apiToken);
            }
            // Applied last, so user headers override defaults.
            applyExtraHeaders(conn, extraHeaders);
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(payload.length);
            try (OutputStream stream = conn.getOutputStream()) {
                stream.write(payload);
            }

            final int code = conn.getResponseCode();
            return new ChatResult(code,
                    code == HttpURLConnection.HTTP_OK ? readResponse(conn) : readErrorBody(conn),
                    null);
        } catch (Exception ex) {
            return new ChatResult(-1, "", ex);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    /**
     * @param body The answer when the request succeeded, otherwise the error body.
     */
    private record ChatResult(int code, String body, @Nullable Exception exception) {
        boolean ok() {
            return code == HttpURLConnection.HTTP_OK;
        }

        /** Why the request failed, quoting the endpoint when it explains. */
        String failureReason() {
            if (exception != null) {
                final String message = exception.getMessage();
                return message == null ? exception.getClass().getSimpleName() : message;
            }
            return errorMessage(code, body);
        }
    }

    /**
     * The message of an error body, or the status code when the body has none. OpenAI-style
     * endpoints answer {"error": {"message": ...}}, Gemini wraps that in an array, and some
     * services put a plain message at the top level.
     */
    private static String errorMessage(int code, String body) {
        final String fallback = "HTTP " + code;
        if (body.trim().isEmpty()) {
            return fallback;
        }
        String message = "";
        try {
            Object root = new JSONTokener(body).nextValue();
            if (root instanceof JSONArray array && array.length() > 0) {
                root = array.opt(0);
            }
            if (root instanceof JSONObject object) {
                final Object error = object.opt("error");
                if (error instanceof JSONObject detail) {
                    message = detail.optString("message", "");
                } else if (error instanceof String text) {
                    message = text;
                } else {
                    message = object.optString("message", "");
                }
            }
        } catch (JSONException ex) {
            Logger.printDebug(() -> "The error body is not JSON", ex);
        }
        message = message.trim();
        return message.isEmpty() ? fallback : message;
    }

    /** The error body of a failed request, or empty when there is none. */
    private static String readErrorBody(HttpURLConnection conn) {
        final InputStream stream = conn.getErrorStream();
        if (stream == null) {
            return "";
        }
        try {
            return readStream(stream);
        } catch (IOException ex) {
            Logger.printDebug(() -> "Could not read the error body", ex);
            return "";
        }
    }

    static String readResponse(HttpURLConnection conn) throws IOException {
        return readStream(conn.getInputStream());
    }

    private static String readStream(InputStream stream) throws IOException {
        StringBuilder sb = new StringBuilder(512);
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }
        }
        return sb.toString();
    }

    @Nullable
    private static String parseContentFromChoices(String jsonResponse) throws JSONException {
        JSONObject json = new JSONObject(jsonResponse);
        JSONArray choices = json.optJSONArray("choices");
        if (choices == null || choices.length() == 0) {
            return null;
        }

        JSONObject choice = choices.getJSONObject(0);
        JSONObject message = choice.optJSONObject("message");
        if (message == null) {
            // Legacy OpenAI /v1/completions returns choices[0].text instead of a message object.
            String legacyText = choice.optString("text", "");
            return legacyText.isEmpty() ? null : legacyText;
        }

        String content = message.optString("content", "");
        if (!content.isEmpty()) {
            return content;
        }

        String reasoning = message.optString("reasoning", "");
        if (!reasoning.isEmpty()) {
            String extracted = extractLastNumberedBlock(reasoning);
            return Objects.requireNonNullElse(extracted, reasoning);
        }

        return null;
    }

    @Nullable
    static String extractLastNumberedBlock(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        String[] lines = text.split("\n", -1);
        int blockEnd = -1;
        for (int i = lines.length - 1; i >= 0; i--) {
            String trimmed = lines[i].trim();
            if (trimmed.isEmpty() || trimmed.startsWith("Line")) {
                break;
            }
            if (trimmed.matches("\\d+\\..+")) {
                if (blockEnd == -1) {
                    blockEnd = i;
                }
            } else if (blockEnd != -1) {
                break;
            }
        }
        if (blockEnd == -1) {
            return null;
        }
        return joinNumberedBlock(blockEnd, lines).toString();
    }

    private static StringBuilder joinNumberedBlock(int blockEnd, String[] lines) {
        int blockStart = blockEnd;
        while (blockStart > 0 && lines[blockStart - 1].trim().matches("\\d+\\..+")) {
            blockStart--;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = blockStart; i <= blockEnd; i++) {
            String line = lines[i].trim();
            int dot = line.indexOf('.');
            if (dot >= 0 && dot + 1 < line.length()) {
                line = line.substring(dot + 1).trim();
            }
            if (Utils.isNotEmpty(sb)) {
                sb.append('\n');
            }
            sb.append(line);
        }
        return sb;
    }

    public static boolean isSkipToken(@Nullable String s) {
        if (s == null) return true;
        String t = s.trim();
        return t.isEmpty() || SKIP_TOKEN_PATTERN.matcher(t).matches();
    }

    /**
     * Whether a response is one SKIP for each source line and nothing else. The prompt asks for
     * SKIP on a line that needs no work, so this answer means the task has nothing to do.
     */
    static boolean skipsEveryLine(@Nullable String response, List<String> sourceLines) {
        if (response == null || sourceLines.isEmpty()) {
            return false;
        }
        int skips = 0;
        for (String raw : response.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            line = LINE_NUMBER_PREFIX.matcher(line).replaceFirst("").trim();
            if (line.isEmpty() || !isSkipToken(line)) {
                return false;
            }
            skips++;
        }
        return skips == sourceLines.size();
    }

    @Nullable
    private static List<String> parseNumberedLines(String text, int expectedCount) {
        if (text == null || expectedCount <= 0) return null;
        String[] raw = text.split("\n", -1);
        int end = raw.length;
        while (end > 0 && raw[end - 1].trim().isEmpty()) {
            end--;
        }
        if (end == 0) return null;

        String[] byIndex = new String[expectedCount];
        int matchedNumberedCount = 0;
        boolean anyIndexedNonEmpty = false;

        for (int i = 0; i < end; i++) {
            String line = raw[i].trim();
            if (line.isEmpty()) continue;
            Matcher m = NUMBERED_LINE_PATTERN.matcher(line);
            if (m.matches()) {
                int idx = Integer.parseInt(Objects.requireNonNull(m.group(1))) - 1;
                if (idx >= 0 && idx < expectedCount) {
                    matchedNumberedCount++;
                    String val = Objects.requireNonNull(m.group(2)).trim();
                    if (isSkipToken(val)) {
                        byIndex[idx] = "";
                    } else {
                        byIndex[idx] = val;
                        if (!val.isEmpty()) {
                            anyIndexedNonEmpty = true;
                        }
                    }
                }
            }
        }

        if (matchedNumberedCount >= Math.max(1, expectedCount / 2)) {
            if (!anyIndexedNonEmpty) {
                return null;
            }
            List<String> indexedList = new ArrayList<>(expectedCount);
            for (int i = 0; i < expectedCount; i++) {
                indexedList.add(byIndex[i] != null ? byIndex[i] : "");
            }
            return indexedList;
        }

        List<String> list = new ArrayList<>(expectedCount);
        boolean anyNonEmpty = false;
        for (int i = 0; i < end && list.size() < expectedCount; i++) {
            String line = raw[i].trim();
            if (line.isEmpty()) continue;
            line = LINE_NUMBER_PREFIX.matcher(line).replaceFirst("").trim();
            if (isSkipToken(line)) {
                line = "";
            } else {
                anyNonEmpty = true;
            }
            list.add(line);
        }

        if (!anyNonEmpty) {
            return null;
        }

        while (list.size() < expectedCount) {
            list.add("");
        }
        return list;
    }

    static boolean isNoteOrEmptyLine(@Nullable String text) {
        if (text == null) return true;
        String trimmed = text.trim();
        if (trimmed.isEmpty()) return true;
        return !trimmed.matches(".*\\p{L}.*");
    }

    /** Parses {@code "N. word"} lines into keywords capped at {@code maxItems}, without padding. */
    @Nullable
    public static List<String> parseKeywordList(@Nullable String response, int maxItems) {
        if (response == null || maxItems <= 0) {
            return null;
        }
        String[] raw = response.split("\n", -1);
        List<String> out = new ArrayList<>(maxItems);
        for (String line : raw) {
            String t = line == null ? "" : line.trim();
            if (t.isEmpty()) {
                continue;
            }
            Matcher m = NUMBERED_LINE_PATTERN.matcher(t);
            if (m.matches()) {
                t = m.group(2) == null ? "" : m.group(2).trim();
            }
            t = t.replaceFirst("^[-*•]\\s*", "").trim();
            if (isSkipToken(t)) {
                continue;
            }
            out.add(t);
            if (out.size() >= maxItems) {
                break;
            }
        }
        return out.isEmpty() ? null : out;
    }

    /** Parses JSON from a fenced model reply; plain prose falls back to lyric_story. */
    @Nullable
    public static StoryAiResult parseStoryJson(@Nullable String response, int maxChars) {
        if (response == null || response.trim().isEmpty()) {
            return null;
        }
        String text = response.trim();
        int first = text.indexOf('{');
        int last = text.lastIndexOf('}');
        if (first >= 0 && last > first) {
            String candidate = text.substring(first, last + 1);
            try {
                JSONObject obj = new JSONObject(candidate);
                String hook = StoryAiResult.limitHook(obj.optString("one_line_hook", ""));
                String background = StoryAiResult.normalizeOrNull(
                        obj.optString("background", ""));
                String story = StoryAiResult.limitStoryWords(obj.optString("lyric_story", ""));
                String metaphor = StoryAiResult.normalizeOrNull(
                        obj.optString("key_metaphor", ""));
                List<String> moods = new ArrayList<>();
                JSONArray tags = obj.optJSONArray("mood_tags");
                if (tags != null) {
                    for (int i = 0; i < tags.length() && moods.size() < 4; i++) {
                        String tag = clip(tags.optString(i, ""), 16);
                        if (!tag.isEmpty()) {
                            moods.add(tag);
                        }
                    }
                }
                if (!story.isEmpty() || !hook.isEmpty() || !moods.isEmpty()) {
                    boolean verified = obj.optBoolean("has_verified_bg", false);
                    return new StoryAiResult(verified, hook, background,
                            story, metaphor, moods, null);
                }
            } catch (JSONException ex) {
                Logger.printDebug(() -> "Story reply is not JSON, using it as plain text", ex);
            }
        }
        // Plain-text fallback: keep the legacy prose prompt usable.
        String plain = StoryAiResult.limitStoryWords(text);
        if (plain.isEmpty()) {
            return null;
        }
        return new StoryAiResult(false, "", null, plain, null, List.of(), null);
    }

    private static String clip(String value, int maxChars) {
        String t = value == null ? "" : value.trim();
        return t.length() > maxChars ? t.substring(0, maxChars).trim() : t;
    }

    @Nullable
    private static String clipOrNull(String value, int maxChars) {
        String t = value == null ? "" : value.trim();
        if (t.isEmpty() || "null".equalsIgnoreCase(t) || "none".equalsIgnoreCase(t)) {
            return null;
        }
        return t.length() > maxChars ? t.substring(0, maxChars).trim() : t;
    }

    /** Sends a raw user prompt to the shared endpoint and returns the assistant content, or null. */
    @Nullable
    public static String complete(String baseUrl, String apiToken, String model, String userPrompt) {
        return request(baseUrl, apiToken, model, userPrompt);
    }

    @Nullable
    public static String complete(LyricsAiEndpointConfig.Endpoint config, String userPrompt) {
        return request(config, userPrompt);
    }

    @Nullable
    public static List<String> extractKeywords(String baseUrl, String apiToken, String model,
                                               String prompt, int maxItems) {
        return parseKeywordList(request(baseUrl, apiToken, model, prompt), maxItems);
    }

    @Nullable
    public static List<String> extractKeywords(LyricsAiEndpointConfig.Endpoint config,
                                               String prompt, int maxItems) {
        return parseKeywordList(request(config, prompt), maxItems);
    }

    @Nullable
    public static List<WeightedWord> extractWeightedKeywords(String baseUrl, String apiToken,
                                                             String model, String prompt,
                                                             int maxItems) {
        return WordCloudBuilder.parseWeightedKeywords(
                request(baseUrl, apiToken, model, prompt), maxItems);
    }

    @Nullable
    public static List<WeightedWord> extractWeightedKeywords(LyricsAiEndpointConfig.Endpoint config,
                                                             String prompt, int maxItems) {
        return WordCloudBuilder.parseWeightedKeywords(request(config, prompt), maxItems);
    }

    @Nullable
    public static List<String> mapLines(String baseUrl, String apiToken, String model,
                                        String prompt, List<String> sourceLines) {
        if (!fitsOneRequest(sourceLines)) {
            return null;
        }
        return mapResponse(request(baseUrl, apiToken, model, prompt), sourceLines);
    }

    @Nullable
    public static List<String> mapLines(LyricsAiEndpointConfig.Endpoint config, String prompt,
                                        List<String> sourceLines) {
        if (!fitsOneRequest(sourceLines)) {
            return null;
        }
        return mapResponse(request(config, prompt), sourceLines);
    }

    static boolean fitsOneRequest(List<String> sourceLines) {
        int totalChars = 0;
        for (String line : sourceLines) {
            totalChars += line.length() + 1;
        }
        return totalChars <= MAX_CHARS;
    }

    /** Lines up a numbered model response with the source lines, or null if it says nothing. */
    @Nullable
    static List<String> mapResponse(@Nullable String response, List<String> sourceLines) {
        if (response == null) {
            return null;
        }
        List<String> parsed = parseNumberedLines(response, sourceLines.size());
        if (parsed == null) {
            return null;
        }
        List<String> out = new ArrayList<>(sourceLines.size());
        boolean anyValid = false;
        for (int i = 0; i < sourceLines.size(); i++) {
            String trimmed = parsed.get(i).trim();
            if (isSkipToken(trimmed) || isNoteOrEmptyLine(sourceLines.get(i))) {
                out.add("");
            } else {
                out.add(trimmed);
                anyValid = true;
            }
        }
        return anyValid ? out : null;
    }

    public static String renderPrompt(String template, String task, String language,
                                      String title, String artist, List<String> lines) {
        if (template == null || template.isEmpty()) {
            template = DEFAULT_PROMPT;
        }
        StringBuilder linesText = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            String line = Objects.requireNonNullElse(lines.get(i), "").trim();
            if (!line.matches("^\\d+\\.\\s.*")) {
                linesText.append(i + 1).append(". ");
            }
            linesText.append(line.isEmpty() ? "SKIP" : line).append('\n');
        }
        String count = String.valueOf(lines.size());
        Matcher matcher = PROMPT_VARIABLE.matcher(template);

        // Use StringBuffer instead of StringBuilder for Matcher.appendReplacement
        // to maintain compatibility with API levels below 34.
        @SuppressWarnings("StringBufferMayBeStringBuilder")
        StringBuffer out = new StringBuffer(template.length() + 256);
        while (matcher.find()) {
            String name = matcher.group(1);
            String value = promptValue(name, task, language, title, artist, count,
                    linesText.toString());
            matcher.appendReplacement(out,
                    Matcher.quoteReplacement(Objects.requireNonNullElse(value, matcher.group())));
        }
        matcher.appendTail(out);
        return out.toString();
    }

    @Nullable
    private static String promptValue(String name, String task, String language,
                                      String title, String artist, String count, String lines) {
        if ("task".equals(name)) {
            return task;
        }
        if ("language".equals(name)) {
            return language;
        }
        if ("title".equals(name)) {
            return Objects.requireNonNullElse(title, "");
        }
        if ("artist".equals(name)) {
            return Objects.requireNonNullElse(artist, "");
        }
        if ("count".equals(name)) {
            return count;
        }
        if ("lines".equals(name)) {
            return lines;
        }
        return null;
    }
}
