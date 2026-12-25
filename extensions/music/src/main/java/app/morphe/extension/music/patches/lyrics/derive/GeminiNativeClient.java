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

import java.net.HttpURLConnection;
import java.util.Locale;

import app.morphe.extension.shared.utils.JsonUtils;

/**
 * Native Gemini {@code generateContent} protocol adapter.
 * Kept separate from the OpenAI-compatible {@code /v1beta/openai} mode.
 */
final class GeminiNativeClient extends NativeAiClient {

    static final GeminiNativeClient INSTANCE = new GeminiNativeClient();

    private static final String DEFAULT_BASE_URL = "https://generativelanguage.googleapis.com/v1beta";

    private GeminiNativeClient() {
        super("Gemini native");
    }

    @Override
    String[] reasoningEfforts(@Nullable String model) {
        return supportsExtraHigh(model)
                ? new String[]{"low", "medium", "high", "xhigh"}
                : new String[]{"low", "medium", "high"};
    }

    @Override
    String cleanModel(@Nullable String model) {
        return normalizeModel(model);
    }

    static String normalizeModel(@Nullable String model) {
        if (model == null) {
            return "";
        }
        String trimmed = model.trim();
        if (trimmed.startsWith("models/")) {
            trimmed = trimmed.substring("models/".length()).trim();
        }
        return trimmed;
    }

    static String sanitizeEffort(@Nullable String effort, @Nullable String model) {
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

    static boolean supportsExtraHigh(@Nullable String model) {
        String clean = normalizeModel(model).toLowerCase(Locale.ROOT);
        return clean.contains("hydrogen") || clean.contains("neon");
    }

    @Override
    void setHeaders(HttpURLConnection connection, String apiToken) {
        connection.setRequestProperty("x-goog-api-key", apiToken);
    }

    @Override
    String requestUrl(@Nullable String baseUrl, String model) {
        String base = trimmedBaseUrl(baseUrl);
        return base.endsWith(":generateContent") ? base : base + "/models/" + model + ":generateContent";
    }

    @Override
    String modelsUrl(@Nullable String baseUrl) {
        String base = trimmedBaseUrl(baseUrl);
        return (base.endsWith("/models") ? base : base + "/models") + "?pageSize=100";
    }

    private static String trimmedBaseUrl(@Nullable String baseUrl) {
        return AiProtocolDetector.trimBaseUrl(
                baseUrl == null || baseUrl.trim().isEmpty() ? DEFAULT_BASE_URL : baseUrl);
    }

    @Override
    JSONObject buildRequestBody(String model, String prompt, @Nullable String imageJpegBase64,
                                @Nullable String effort, boolean includeThinking) throws JSONException {
        JSONArray parts = new JSONArray();
        if (imageJpegBase64 != null) {
            parts.put(new JSONObject().put("inline_data", new JSONObject()
                    .put("mime_type", "image/jpeg")
                    .put("data", imageJpegBase64)));
        }
        parts.put(new JSONObject().put("text", prompt));

        JSONObject body = new JSONObject()
                .put("contents", new JSONArray()
                        .put(new JSONObject()
                                .put("role", "user")
                                .put("parts", parts)));
        JSONObject thinkingConfig = includeThinking
                ? buildThinkingConfig(model, sanitizeEffort(effort, model))
                : null;
        if (thinkingConfig != null) {
            body.put("generationConfig", new JSONObject().put("thinkingConfig", thinkingConfig));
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

    @Override
    boolean isThinkingRefused(String error) {
        return error.contains("thinking");
    }

    @Nullable
    @Override
    JSONArray answerParts(JSONObject response) throws JSONException {
        JSONArray candidates = response.optJSONArray("candidates");
        if (candidates == null || candidates.length() == 0) {
            return null;
        }
        JSONObject content = candidates.getJSONObject(0).optJSONObject("content");
        return JsonUtils.findArray(content, "parts");
    }

    @Override
    boolean isAnswerText(JSONObject part) {
        return !part.optBoolean("thought", false);
    }

    @Override
    String missingAnswerDescription() {
        return "no candidates text";
    }

    @Override
    String modelsKey() {
        return "models";
    }

    @Override
    String listedModel(JSONObject model) {
        return supportsGenerateContent(model) ? normalizeModel(model.optString("name", "")) : "";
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
}
