/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.derive;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.shared.Logger;

/**
 * Native Anthropic Claude {@code /v1/messages} protocol adapter.
 */
public final class AnthropicNativeClient {

    public static final String LABEL = "Anthropic Claude native";
    public static final String DEFAULT_BASE_URL = "https://api.anthropic.com/v1";
    public static final String DEFAULT_MODEL = "claude-sonnet-4-5";
    public static final String ANTHROPIC_VERSION = "2023-06-01";
    public static final String[] REASONING_EFFORTS = {"off", "low", "medium", "high", "xhigh"};

    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 45_000;
    private static final int DEFAULT_MAX_TOKENS = 4096;

    private AnthropicNativeClient() {
    }

    /** @return assistant text, or null on transport/HTTP/parse/empty response. */
    @Nullable
    public static String request(@Nullable String baseUrl,
                                 @Nullable String apiToken,
                                 @Nullable String model,
                                 @Nullable String effort,
                                 String userPrompt) {
        return request(baseUrl, apiToken, model, effort, userPrompt, null);
    }

    /**
     * @param imageJpegBase64 A JPEG image sent with the prompt, or null for none.
     * @return assistant text, or null on transport/HTTP/parse/empty response.
     */
    @Nullable
    public static String request(@Nullable String baseUrl,
                                 @Nullable String apiToken,
                                 @Nullable String model,
                                 @Nullable String effort,
                                 String userPrompt,
                                 @Nullable String imageJpegBase64) {
        if (apiToken == null || apiToken.trim().isEmpty() || model == null || model.trim().isEmpty()) {
            return null;
        }
        String cleanModel = model.trim();

        AnthropicResponse first = executeMessages(
                baseUrl, apiToken.trim(), cleanModel, userPrompt, imageJpegBase64, effort, true, READ_TIMEOUT_MS);
        AnthropicResponse result = first;
        if (shouldRetryWithoutThinking(first.code, first.errorBody)) {
            Logger.printDebug(() -> "Retrying Anthropic native request without thinking");
            result = executeMessages(
                    baseUrl, apiToken.trim(), cleanModel, userPrompt, imageJpegBase64, effort, false, READ_TIMEOUT_MS);
        }

        final AnthropicResponse outcome = result;
        if (outcome.code != 200 || outcome.body == null) {
            Logger.printDebug(() -> "Anthropic native request failed: "
                    + outcome.code + " " + outcome.errorBody);
            return null;
        }

        try {
            return extractText(outcome.body);
        } catch (JSONException ex) {
            Logger.printDebug(() -> "Anthropic native response parse failed", ex);
            return null;
        }
    }

    @Nullable
    public static String validationError(@Nullable String baseUrl,
                                         @Nullable String apiToken,
                                         @Nullable String model,
                                         @Nullable String effort) {
        if (apiToken == null || apiToken.trim().isEmpty() || model == null || model.trim().isEmpty()) {
            return "Invalid or missing API key or model";
        }
        AnthropicResponse first = executeMessages(
                baseUrl, apiToken.trim(), model.trim(), "hi", null, effort, true, 20_000);
        AnthropicResponse result = first;
        if (shouldRetryWithoutThinking(first.code, first.errorBody)) {
            result = executeMessages(baseUrl, apiToken.trim(), model.trim(), "hi", null, effort, false, 20_000);
        }
        if (result.code == 200) {
            try {
                if (result.body == null || extractText(result.body) == null) {
                    return "Anthropic native HTTP 200 but no text content";
                }
                return null;
            } catch (JSONException ex) {
                return "Anthropic native HTTP 200 but unexpected response schema";
            }
        }
        String message = result.errorBody == null ? "" : result.errorBody.trim();
        return message.isEmpty() ? "Anthropic native request failed (HTTP " + result.code + ")" : message;
    }

    public static List<String> fetchModels(@Nullable String baseUrl, @Nullable String apiToken) {
        List<String> ids = new ArrayList<>();
        if (apiToken == null || apiToken.trim().isEmpty()) {
            return ids;
        }

        HttpURLConnection conn = null;
        try {
            URL url = new URL(modelsUrl(baseUrl));
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("x-api-key", apiToken.trim());
            conn.setRequestProperty("anthropic-version", ANTHROPIC_VERSION);

            if (conn.getResponseCode() != 200) {
                return ids;
            }
            String raw = readStream(conn.getInputStream());
            JSONArray data = new JSONObject(raw).optJSONArray("data");
            if (data == null) {
                return ids;
            }
            for (int i = 0; i < data.length(); i++) {
                JSONObject item = data.optJSONObject(i);
                if (item == null) continue;
                String id = item.optString("id", "").trim();
                if (!id.isEmpty()) {
                    ids.add(id);
                }
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not fetch Anthropic models", ex);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
        return ids;
    }

    private static AnthropicResponse executeMessages(@Nullable String baseUrl,
                                                     String apiToken,
                                                     String cleanModel,
                                                     String prompt,
                                                     @Nullable String imageJpegBase64,
                                                     @Nullable String effort,
                                                     boolean includeThinking,
                                                     int readTimeoutMs) {
        HttpURLConnection conn = null;
        try {
            JSONObject body = buildRequestBody(cleanModel, prompt, imageJpegBase64, effort, includeThinking);
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);

            conn = (HttpURLConnection) new URL(messagesUrl(baseUrl)).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(readTimeoutMs);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("x-api-key", apiToken);
            conn.setRequestProperty("anthropic-version", ANTHROPIC_VERSION);
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(payload.length);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
            }

            int code = conn.getResponseCode();
            if (code == 200) {
                return new AnthropicResponse(200, readStream(conn.getInputStream()), "");
            }
            String error = readErrorBody(conn);
            return new AnthropicResponse(code, null, error);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Anthropic native connection error", ex);
            return new AnthropicResponse(-1, null, ex.getClass().getSimpleName());
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static JSONObject buildRequestBody(String cleanModel,
                                               String userPrompt,
                                               @Nullable String imageJpegBase64,
                                               @Nullable String effort,
                                               boolean includeThinking) throws JSONException {
        JSONObject thinking = includeThinking ? thinkingFor(effort) : null;
        int maxTokens = DEFAULT_MAX_TOKENS;
        if (thinking != null) {
            int budget = thinking.optInt("budget_tokens", 1024);
            maxTokens = Math.max(maxTokens, budget + 2048);
        }

        JSONObject body = new JSONObject();
        body.put("model", cleanModel);
        body.put("max_tokens", maxTokens);
        Object content = userPrompt;
        if (imageJpegBase64 != null) {
            content = new JSONArray()
                    .put(new JSONObject()
                            .put("type", "image")
                            .put("source", new JSONObject()
                                    .put("type", "base64")
                                    .put("media_type", "image/jpeg")
                                    .put("data", imageJpegBase64)))
                    .put(new JSONObject().put("type", "text").put("text", userPrompt));
        }
        body.put("messages", new JSONArray()
                .put(new JSONObject()
                        .put("role", "user")
                        .put("content", content)));

        if (thinking != null) {
            body.put("thinking", thinking);
            // Extended thinking does not allow temperature/top_p/top_k; we never send them here.
        }
        return body;
    }

    @Nullable
    private static JSONObject thinkingFor(@Nullable String effort) throws JSONException {
        if (effort == null) return null;
        String clean = effort.trim().toLowerCase(Locale.ROOT);
        if (clean.isEmpty() || clean.equals("off") || clean.equals("none")
                || clean.equals("default") || clean.equals("disabled")) {
            return null;
        }
        int budget = switch (clean) {
            case "medium" -> 4096;
            case "high" -> 8192;
            case "xhigh" -> 16384;
            default -> 1024;
        };
        return new JSONObject()
                .put("type", "enabled")
                .put("budget_tokens", budget);
    }

    private static boolean shouldRetryWithoutThinking(int code, @Nullable String errorBody) {
        if (code != 400 || errorBody == null) {
            return false;
        }
        String lower = errorBody.toLowerCase(Locale.ROOT);
        return lower.contains("thinking") || lower.contains("budget_tokens") || lower.contains("max_tokens");
    }

    @Nullable
    private static String extractText(String jsonResponse) throws JSONException {
        JSONObject json = new JSONObject(jsonResponse);
        JSONArray content = json.optJSONArray("content");
        if (content == null || content.length() == 0) {
            return null;
        }

        StringBuilder out = new StringBuilder();
        for (int i = 0; i < content.length(); i++) {
            JSONObject block = content.optJSONObject(i);
            if (block == null || !"text".equals(block.optString("type", ""))) {
                continue;
            }
            String text = block.optString("text", "");
            if (!text.isEmpty()) {
                out.append(text);
            }
        }
        return out.length() > 0 ? out.toString() : null;
    }

    private static String messagesUrl(@Nullable String baseUrl) {
        String base = trimBase(baseUrl == null || baseUrl.trim().isEmpty() ? DEFAULT_BASE_URL : baseUrl);
        if (base.endsWith("/messages")) {
            return base;
        }
        if (base.endsWith("/v1")) {
            return base + "/messages";
        }
        return base + "/v1/messages";
    }

    private static String modelsUrl(@Nullable String baseUrl) {
        String base = trimBase(baseUrl == null || baseUrl.trim().isEmpty() ? DEFAULT_BASE_URL : baseUrl);
        if (base.endsWith("/models")) {
            return base;
        }
        if (base.endsWith("/v1")) {
            return base + "/models";
        }
        return base + "/v1/models";
    }

    private static String trimBase(String base) {
        String result = base.trim();
        int q = result.indexOf('?');
        if (q >= 0) result = result.substring(0, q);
        int f = result.indexOf('#');
        if (f >= 0) result = result.substring(0, f);
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    private static String readErrorBody(HttpURLConnection conn) {
        InputStream stream = conn.getErrorStream();
        if (stream == null) {
            return "";
        }
        try {
            return readStream(stream);
        } catch (IOException ex) {
            return "";
        }
    }

    private static String readStream(InputStream stream) throws IOException {
        StringBuilder sb = new StringBuilder(512);
        try (BufferedReader br = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }
        }
        return sb.toString();
    }

    private record AnthropicResponse(int code, @Nullable String body, String errorBody) {
    }
}
