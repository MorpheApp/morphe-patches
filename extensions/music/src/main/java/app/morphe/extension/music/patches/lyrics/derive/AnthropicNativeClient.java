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

/**
 * Native Anthropic Claude {@code /v1/messages} protocol adapter.
 */
final class AnthropicNativeClient extends NativeAiClient {

    static final AnthropicNativeClient INSTANCE = new AnthropicNativeClient();

    private static final String DEFAULT_BASE_URL = "https://api.anthropic.com/v1";
    private static final String ANTHROPIC_VERSION = "2023-06-01";
    private static final String[] REASONING_EFFORTS = {"off", "low", "medium", "high", "xhigh"};
    private static final int DEFAULT_MAX_TOKENS = 4096;

    private AnthropicNativeClient() {
        super("Anthropic native");
    }

    @Override
    String[] reasoningEfforts(@Nullable String model) {
        return REASONING_EFFORTS.clone();
    }

    @Override
    String cleanModel(@Nullable String model) {
        return model == null ? "" : model.trim();
    }

    @Override
    void setHeaders(HttpURLConnection connection, String apiToken) {
        connection.setRequestProperty("x-api-key", apiToken);
        connection.setRequestProperty("anthropic-version", ANTHROPIC_VERSION);
    }

    @Override
    String requestUrl(@Nullable String baseUrl, String model) {
        return endpointUrl(baseUrl, "/messages");
    }

    @Override
    String modelsUrl(@Nullable String baseUrl) {
        return endpointUrl(baseUrl, "/models");
    }

    private static String endpointUrl(@Nullable String baseUrl, String path) {
        String base = AiProtocolDetector.trimBaseUrl(
                baseUrl == null || baseUrl.trim().isEmpty() ? DEFAULT_BASE_URL : baseUrl);
        if (base.endsWith(path)) {
            return base;
        }
        return base.endsWith("/v1") ? base + path : base + "/v1" + path;
    }

    @Override
    JSONObject buildRequestBody(String model, String prompt, @Nullable String imageJpegBase64,
                                @Nullable String effort, boolean includeThinking) throws JSONException {
        JSONObject thinking = includeThinking ? thinkingFor(effort) : null;
        int maxTokens = DEFAULT_MAX_TOKENS;
        if (thinking != null) {
            final int budget = thinking.getInt("budget_tokens");
            maxTokens = Math.max(maxTokens, budget + 2048);
        }

        Object content = prompt;
        if (imageJpegBase64 != null) {
            content = new JSONArray()
                    .put(new JSONObject()
                            .put("type", "image")
                            .put("source", new JSONObject()
                                    .put("type", "base64")
                                    .put("media_type", "image/jpeg")
                                    .put("data", imageJpegBase64)))
                    .put(new JSONObject().put("type", "text").put("text", prompt));
        }

        JSONObject body = new JSONObject()
                .put("model", model)
                .put("max_tokens", maxTokens)
                .put("messages", new JSONArray()
                        .put(new JSONObject()
                                .put("role", "user")
                                .put("content", content)));
        if (thinking != null) {
            // Extended thinking does not allow temperature/top_p/top_k; we never send them here.
            body.put("thinking", thinking);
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

    @Override
    boolean isThinkingRefused(String error) {
        return error.contains("thinking") || error.contains("budget_tokens") || error.contains("max_tokens");
    }

    @Nullable
    @Override
    JSONArray answerParts(JSONObject response) {
        return response.optJSONArray("content");
    }

    @Override
    boolean isAnswerText(JSONObject part) {
        return "text".equals(part.optString("type", ""));
    }

    @Override
    String missingAnswerDescription() {
        return "no text content";
    }

    @Override
    String modelsKey() {
        return "data";
    }

    @Override
    String listedModel(JSONObject model) {
        return model.optString("id", "").trim();
    }
}
