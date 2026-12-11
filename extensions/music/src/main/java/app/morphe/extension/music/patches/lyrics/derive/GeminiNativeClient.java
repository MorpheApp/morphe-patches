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
 * Native Gemini {@code generateContent} protocol adapter.
 * Kept separate from the OpenAI-compatible {@code /v1beta/openai} mode.
 */
public final class GeminiNativeClient {

    public static final String LABEL = "Gemini native";
    public static final String DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com/v1beta";
    public static final String DEFAULT_MODEL = "gemini-flash-latest";
    public static final String[] REASONING_EFFORTS = {"low", "medium", "high", "xhigh"};

    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 45_000;

    private GeminiNativeClient() {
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
        String cleanModel = normalizeModel(model);
        if (apiToken == null || apiToken.trim().isEmpty() || cleanModel.isEmpty()) {
            return null;
        }
        String cleanEffort = sanitizeEffort(effort, cleanModel);

        GeminiResponse first = executeGenerate(
                baseUrl, apiToken.trim(), cleanModel, userPrompt, imageJpegBase64, cleanEffort, true);
        GeminiResponse result = first;
        if (shouldRetryWithoutThinking(first.code, first.errorBody)) {
            Logger.printDebug(() -> "Retrying Gemini native request without thinkingConfig");
            result = executeGenerate(
                    baseUrl, apiToken.trim(), cleanModel, userPrompt, imageJpegBase64, cleanEffort, false);
        }

        final GeminiResponse outcome = result;
        if (outcome.code != 200 || outcome.body == null) {
            Logger.printDebug(() -> "Gemini native request failed: "
                    + outcome.code + " " + outcome.errorBody);
            return null;
        }

        try {
            return extractText(outcome.body);
        } catch (JSONException ex) {
            Logger.printDebug(() -> "Gemini native response parse failed", ex);
            return null;
        }
    }

    @Nullable
    public static String validationError(@Nullable String baseUrl,
                                         @Nullable String apiToken,
                                         @Nullable String model,
                                         @Nullable String effort) {
        if (apiToken == null || apiToken.trim().isEmpty() || normalizeModel(model).isEmpty()) {
            return "Invalid or missing API key or model";
        }
        String cleanModel = normalizeModel(model);
        String cleanEffort = sanitizeEffort(effort, cleanModel);
        GeminiResponse first = executeGenerate(
                baseUrl, apiToken.trim(), cleanModel, "hi", null, cleanEffort, true, 20_000);
        GeminiResponse result = first;
        if (shouldRetryWithoutThinking(first.code, first.errorBody)) {
            result = executeGenerate(
                    baseUrl, apiToken.trim(), cleanModel, "hi", null, cleanEffort, false, 20_000);
        }
        if (result.code == 200) {
            try {
                if (result.body == null || extractText(result.body) == null) {
                    return "Gemini native HTTP 200 but no candidates text";
                }
                return null;
            } catch (JSONException ex) {
                return "Gemini native HTTP 200 but unexpected response schema";
            }
        }
        String message = result.errorBody == null ? "" : result.errorBody.trim();
        return message.isEmpty() ? "Gemini native request failed (HTTP " + result.code + ")" : message;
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
            conn.setRequestProperty("x-goog-api-key", apiToken.trim());

            if (conn.getResponseCode() != 200) {
                return ids;
            }
            String raw = readStream(conn.getInputStream());
            JSONArray models = new JSONObject(raw).optJSONArray("models");
            if (models == null) {
                return ids;
            }

            for (int i = 0; i < models.length(); i++) {
                JSONObject item = models.optJSONObject(i);
                if (item == null || !supportsGenerateContent(item)) {
                    continue;
                }
                String name = normalizeModel(item.optString("name", ""));
                if (!name.isEmpty()) {
                    ids.add(name);
                }
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not fetch Gemini models", ex);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
        return ids;
    }

    public static String[] reasoningEfforts(@Nullable String model) {
        List<String> values = new ArrayList<>();
        values.add("low");
        values.add("medium");
        values.add("high");
        if (supportsExtraHigh(model)) {
            values.add("xhigh");
        }
        return values.toArray(new String[0]);
    }

    public static String normalizeModel(@Nullable String model) {
        if (model == null) {
            return "";
        }
        String trimmed = model.trim();
        if (trimmed.startsWith("models/")) {
            trimmed = trimmed.substring("models/".length()).trim();
        }
        return trimmed;
    }

    public static String sanitizeEffort(@Nullable String effort, @Nullable String model) {
        if (effort == null || effort.trim().isEmpty()) {
            return "low";
        }
        String clean = effort.trim().toLowerCase(Locale.ROOT);
        return switch (clean) {
            case "low", "medium", "high" -> clean;
            case "xhigh" -> supportsExtraHigh(model) ? "xhigh" : "high";
            default -> "low";
        };
    }

    public static boolean supportsExtraHigh(@Nullable String model) {
        String clean = normalizeModel(model).toLowerCase(Locale.ROOT);
        return clean.contains("hydrogen") || clean.contains("neon");
    }

    private static GeminiResponse executeGenerate(@Nullable String baseUrl,
                                                  String apiToken,
                                                  String cleanModel,
                                                  String prompt,
                                                  @Nullable String imageJpegBase64,
                                                  String effort,
                                                  boolean includeThinking) {
        return executeGenerate(baseUrl, apiToken, cleanModel, prompt, imageJpegBase64, effort,
                includeThinking, READ_TIMEOUT_MS);
    }

    private static GeminiResponse executeGenerate(@Nullable String baseUrl,
                                                  String apiToken,
                                                  String cleanModel,
                                                  String prompt,
                                                  @Nullable String imageJpegBase64,
                                                  String effort,
                                                  boolean includeThinking,
                                                  int readTimeoutMs) {
        HttpURLConnection conn = null;
        try {
            JSONObject body = buildRequestBody(cleanModel, prompt, imageJpegBase64, effort, includeThinking);
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);

            conn = (HttpURLConnection) new URL(generateContentUrl(baseUrl, cleanModel)).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(readTimeoutMs);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("x-goog-api-key", apiToken);
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(payload.length);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
            }

            int code = conn.getResponseCode();
            if (code == 200) {
                return new GeminiResponse(200, readStream(conn.getInputStream()), "");
            }
            String error = readErrorBody(conn);
            return new GeminiResponse(code, null, error);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Gemini native connection error", ex);
            return new GeminiResponse(-1, null, ex.getClass().getSimpleName());
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static JSONObject buildRequestBody(String cleanModel,
                                               String userPrompt,
                                               @Nullable String imageJpegBase64,
                                               String effort,
                                               boolean includeThinking) throws JSONException {
        JSONArray parts = new JSONArray();
        if (imageJpegBase64 != null) {
            parts.put(new JSONObject().put("inline_data", new JSONObject()
                    .put("mime_type", "image/jpeg")
                    .put("data", imageJpegBase64)));
        }
        parts.put(new JSONObject().put("text", userPrompt));

        JSONObject body = new JSONObject();
        body.put("contents", new JSONArray()
                .put(new JSONObject()
                        .put("role", "user")
                        .put("parts", parts)));

        if (includeThinking) {
            JSONObject thinkingConfig = buildThinkingConfig(cleanModel, effort);
            if (thinkingConfig != null) {
                body.put("generationConfig", new JSONObject()
                        .put("thinkingConfig", thinkingConfig));
            }
        }
        return body;
    }

    @Nullable
    private static JSONObject buildThinkingConfig(String cleanModel, String effort) throws JSONException {
        String lower = cleanModel.toLowerCase(Locale.ROOT);
        if (lower.contains("gemini-1.") || lower.contains("gemini-2.0") || lower.startsWith("gemma")) {
            return null;
        }

        JSONObject config = new JSONObject();
        config.put("includeThoughts", false);

        if (lower.contains("gemini-2.5")) {
            int budget = switch (effort) {
                case "medium" -> 4096;
                case "high", "xhigh" -> 16384;
                default -> 512;
            };
            config.put("thinkingBudget", budget);
            return config;
        }

        String level = switch (effort) {
            case "medium" -> "MEDIUM";
            case "high" -> "HIGH";
            case "xhigh" -> supportsExtraHigh(cleanModel) ? "XHIGH" : "HIGH";
            default -> "LOW";
        };
        config.put("thinkingLevel", level);
        return config;
    }

    private static boolean shouldRetryWithoutThinking(int code, @Nullable String errorBody) {
        if (code != 400 || errorBody == null) {
            return false;
        }
        String lower = errorBody.toLowerCase(Locale.ROOT);
        return lower.contains("thinking")
                || lower.contains("thinkinglevel")
                || lower.contains("thinkingbudget");
    }

    @Nullable
    private static String extractText(String jsonResponse) throws JSONException {
        JSONObject json = new JSONObject(jsonResponse);
        JSONArray candidates = json.optJSONArray("candidates");
        if (candidates == null || candidates.length() == 0) {
            return null;
        }

        JSONObject content = candidates.getJSONObject(0).optJSONObject("content");
        if (content == null) {
            return null;
        }

        JSONArray parts = content.optJSONArray("parts");
        if (parts == null) {
            return null;
        }

        StringBuilder out = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            JSONObject part = parts.optJSONObject(i);
            if (part == null || part.optBoolean("thought", false)) {
                continue;
            }
            String text = part.optString("text", "");
            if (!text.isEmpty()) {
                out.append(text);
            }
        }
        return out.length() > 0 ? out.toString() : null;
    }

    private static boolean supportsGenerateContent(JSONObject item) {
        JSONArray methods = item.optJSONArray("supportedGenerationMethods");
        if (methods == null) {
            return true;
        }
        for (int i = 0; i < methods.length(); i++) {
            if ("generateContent".equalsIgnoreCase(methods.optString(i, ""))) {
                return true;
            }
        }
        return false;
    }

    private static String generateContentUrl(@Nullable String baseUrl, String cleanModel) {
        String base = trimBase(baseUrl == null || baseUrl.trim().isEmpty() ? DEFAULT_BASE_URL : baseUrl);
        if (base.endsWith(":generateContent")) {
            return base;
        }
        return base + "/models/" + cleanModel + ":generateContent";
    }

    private static String modelsUrl(@Nullable String baseUrl) {
        String base = trimBase(baseUrl == null || baseUrl.trim().isEmpty() ? DEFAULT_BASE_URL : baseUrl);
        if (base.endsWith("/models")) {
            return base + "?pageSize=100";
        }
        return base + "/models?pageSize=100";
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

    private record GeminiResponse(int code, @Nullable String body, String errorBody) {
    }
}
