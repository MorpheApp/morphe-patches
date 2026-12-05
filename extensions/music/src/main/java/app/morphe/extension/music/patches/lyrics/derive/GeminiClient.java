/*
 * Copyright 2026 Morphe.
 * Dual-Engine Lyrics Translator - Native Gemini VIP Client
 */

package app.morphe.extension.music.patches.lyrics.derive;

import static app.morphe.extension.shared.StringRef.str;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;

public final class GeminiClient {

    public static final String LABEL = "Gemini Default";
    public static final String DEFAULT_MODEL = "gemini-3-flash-preview";
    public static final String[] REASONING_EFFORTS = {"low", "medium", "high", "xhigh"};

    private static final String API_BASE = "https://generativelanguage.googleapis.com/v1beta";

    private GeminiClient() {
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

    public static boolean supportsExtraHigh(@Nullable String model) {
        String clean = normalizeModel(model).toLowerCase(Locale.ROOT);
        return clean.contains("hydrogen") || clean.contains("neon");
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

    public static String effortLabel(@Nullable String effort) {
        if (effort == null || effort.trim().isEmpty()) {
            return "Low";
        }
        return switch (effort.trim().toLowerCase(Locale.ROOT)) {
            case "medium" -> "Medium";
            case "high" -> "High";
            case "xhigh" -> "Extra High";
            default -> "Low";
        };
    }

    public static boolean validateConfig(String apiToken, String model) {
        return validationError(apiToken, model,
                Settings.LYRICS_AI_GEMINI_REASONING_EFFORT.get()) == null;
    }

    @Nullable
    public static String validationError(String apiToken, String model, String effort) {
        final String cleanModel = normalizeModel(model);
        if (apiToken == null || apiToken.trim().isEmpty() || cleanModel.isEmpty()) {
            return str("morphe_music_lyrics_ai_config_status_invalid");
        }
        final String cleanEffort = sanitizeEffort(effort, cleanModel);
        final int timeoutMs = OpenAIClient.TEST_READ_TIMEOUT_MS;
        final ResponseResult first = executeGenerate(
                apiToken.trim(), cleanModel, "hi", cleanEffort, true, timeoutMs);
        if (first.code == 200) {
            return null;
        }
        if (shouldRetryWithoutThinking(first.code, first.errorBody)) {
            final ResponseResult fallback = executeGenerate(
                    apiToken.trim(), cleanModel, "hi", cleanEffort, false, timeoutMs);
            if (fallback.code == 200) {
                return null;
            }
            return fallback.formattedError();
        }
        return first.formattedError();
    }

    @Nullable
    public static String request(String apiToken, String model, String userPrompt) {
        final String cleanModel = normalizeModel(model);
        if (apiToken == null || apiToken.trim().isEmpty() || cleanModel.isEmpty()) {
            OpenAIClient.setLastError("Invalid or missing API key. Please check your AI settings.");
            return null;
        }
        final String effort = sanitizeEffort(
                Settings.LYRICS_AI_GEMINI_REASONING_EFFORT.get(), cleanModel);
        final int readTimeoutMs = OpenAIClient.readTimeoutForEffort(effort);

        ResponseResult result = executeGenerate(
                apiToken.trim(), cleanModel, userPrompt, effort, true, readTimeoutMs);
        if (shouldRetryWithoutThinking(result.code, result.errorBody)) {
            Logger.printDebug(() -> "Retrying Gemini request without thinkingConfig");
            result = executeGenerate(
                    apiToken.trim(), cleanModel, userPrompt, effort, false, readTimeoutMs);
        }
        if (result.code != 200 || result.body == null) {
            if (result.exception != null) {
                OpenAIClient.recordExceptionError(result.exception);
            } else {
                OpenAIClient.recordHttpError(result.code, result.errorBody);
            }
            return null;
        }
        try {
            String extracted = extractText(result.body);
            if (extracted == null) {
                OpenAIClient.setLastError(
                        "AI returned an empty or blocked response. Please try again.");
            }
            return extracted;
        } catch (JSONException ex) {
            Logger.printDebug(() -> "Failed to parse Gemini response", ex);
            OpenAIClient.setLastError("AI returned an unexpected response format. Try again.");
            return null;
        }
    }

    public static List<String> fetchModels(@Nullable String apiToken) {
        List<String> ids = new ArrayList<>();
        if (apiToken == null || apiToken.trim().isEmpty()) {
            return ids;
        }
        HttpURLConnection conn = null;
        try {
            URL url = new URL(API_BASE + "/models?pageSize=100");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(OpenAIClient.CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(OpenAIClient.TEST_READ_TIMEOUT_MS);
            conn.setRequestProperty("x-goog-api-key", apiToken.trim());
            if (conn.getResponseCode() != 200) {
                return ids;
            }
            String raw = OpenAIClient.readResponse(conn);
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

    private static ResponseResult executeGenerate(String apiToken, String cleanModel,
                                                String prompt, String effort,
                                                boolean includeThinking, int readTimeoutMs) {
        HttpURLConnection conn = null;
        try {
            JSONObject body = buildRequestBody(cleanModel, prompt, effort, includeThinking);
            byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);

            URL url = new URL(API_BASE + "/models/" + cleanModel + ":generateContent");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(OpenAIClient.CONNECT_TIMEOUT_MS);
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
                return new ResponseResult(200, OpenAIClient.readResponse(conn), "", null);
            }
            String errBody = OpenAIClient.readErrorBody(conn);
            Logger.printDebug(() -> "Gemini request failed (" + code + "): " + errBody);
            return new ResponseResult(code, null, errBody, null);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Gemini connection error", ex);
            return new ResponseResult(-1, null, "", ex);
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static JSONObject buildRequestBody(String cleanModel, String userPrompt,
                                               String effort, boolean includeThinking)
            throws JSONException {
        JSONObject body = new JSONObject();

        JSONArray contents = new JSONArray();
        JSONArray parts = new JSONArray();
        parts.put(new JSONObject().put("text", userPrompt));
        contents.put(new JSONObject()
                .put("role", "user")
                .put("parts", parts));
        body.put("contents", contents);

        if (includeThinking) {
            JSONObject thinkingConfig = buildThinkingConfig(cleanModel, effort);
            if (thinkingConfig != null) {
                JSONObject generationConfig = new JSONObject();
                generationConfig.put("thinkingConfig", thinkingConfig);
                body.put("generationConfig", generationConfig);
            }
        }
        return body;
    }

    @Nullable
    private static JSONObject buildThinkingConfig(String cleanModel, String effort)
            throws JSONException {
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
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            JSONObject part = parts.optJSONObject(i);
            if (part == null || part.optBoolean("thought", false)) {
                continue;
            }
            String text = part.optString("text", "");
            if (!text.isEmpty()) {
                sb.append(text);
            }
        }
        return sb.length() > 0 ? sb.toString() : null;
    }

    private record ResponseResult(int code, @Nullable String body,
                                  String errorBody, @Nullable Exception exception) {
        String formattedError() {
            return OpenAIClient.friendlyErrorMessage(code, errorBody, exception);
        }
    }
}
