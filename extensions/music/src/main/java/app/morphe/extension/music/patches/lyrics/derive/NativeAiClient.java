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

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.music.patches.lyrics.derive.LyricsAiEndpointConfig.Endpoint;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.utils.JsonUtils;

/**
 * Client of an AI endpoint that does not use the OpenAI protocol.
 */
abstract class NativeAiClient {

    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 45_000;
    private static final int VALIDATION_READ_TIMEOUT_MS = 20_000;

    /**
     * Name of the protocol, for logs and errors.
     */
    private final String name;

    NativeAiClient(String name) {
        this.name = name;
    }

    /**
     * @return The client of the endpoint, or null if it uses the OpenAI protocol.
     */
    @Nullable
    static NativeAiClient of(Endpoint endpoint) {
        if (endpoint.protocol() == AiProtocol.GEMINI) return GeminiNativeClient.INSTANCE;
        if (endpoint.protocol() == AiProtocol.ANTHROPIC) return AnthropicNativeClient.INSTANCE;
        return null;
    }

    /**
     * @return The reasoning efforts that the model takes.
     */
    abstract String[] reasoningEfforts(@Nullable String model);

    /**
     * @return The model as it is sent, or an empty text if there is none.
     */
    abstract String cleanModel(@Nullable String model);

    abstract void setHeaders(HttpURLConnection connection, String apiToken);

    abstract String requestUrl(@Nullable String baseUrl, String model);

    abstract String modelsUrl(@Nullable String baseUrl);

    /**
     * @param imageJpegBase64 A JPEG image sent with the prompt, or null for none.
     * @param includeThinking If the effort is sent.
     */
    abstract JSONObject buildRequestBody(String model, String prompt, @Nullable String imageJpegBase64,
                                         @Nullable String effort, boolean includeThinking) throws JSONException;

    /**
     * @param error The error of the endpoint in lower case.
     */
    abstract boolean isThinkingRefused(String error);

    /**
     * @return The parts of the answer, or null if the response has none.
     */
    @Nullable
    abstract JSONArray answerParts(JSONObject response) throws JSONException;

    /**
     * @return If the part is text of the answer, and not of the reasoning.
     */
    abstract boolean isAnswerText(JSONObject part);

    /**
     * What is missing if a response has no answer.
     */
    abstract String missingAnswerDescription();

    /**
     * Name of the array in the list of the models.
     */
    abstract String modelsKey();

    /**
     * @return The name of the listed model, or an empty text if it cannot be used.
     */
    abstract String listedModel(JSONObject model);

    /**
     * @param imageJpegBase64 A JPEG image sent with the prompt, or null for none.
     * @return The text of the answer, or null if the request failed or the answer is empty.
     */
    @Nullable
    final String request(Endpoint endpoint, String prompt, @Nullable String imageJpegBase64) {
        if (isIncomplete(endpoint)) {
            return null;
        }

        Response response = send(endpoint, prompt, imageJpegBase64, READ_TIMEOUT_MS);
        if (response.code != HttpURLConnection.HTTP_OK) {
            Logger.printDebug(() -> name + " request failed: " + response.code + " " + response.body);
            return null;
        }

        try {
            return parseAnswer(response.body);
        } catch (JSONException ex) {
            Logger.printDebug(() -> name + " response parse failed", ex);
            return null;
        }
    }

    /**
     * @return Null when the endpoint answers, otherwise why it did not.
     */
    @Nullable
    final String validationError(Endpoint endpoint) {
        if (isIncomplete(endpoint)) {
            return "Invalid or missing API key or model";
        }

        Response response = send(endpoint, "hi", null, VALIDATION_READ_TIMEOUT_MS);
        if (response.code != HttpURLConnection.HTTP_OK) {
            String message = response.body.trim();
            return message.isEmpty() ? name + " request failed (HTTP " + response.code + ")" : message;
        }

        try {
            return parseAnswer(response.body) == null
                    ? name + " HTTP 200 but " + missingAnswerDescription()
                    : null;
        } catch (JSONException ex) {
            Logger.printDebug(() -> name + " response parse failed", ex);
            return name + " HTTP 200 but unexpected response schema";
        }
    }

    final List<String> fetchModels(Endpoint endpoint) {
        List<String> models = new ArrayList<>();
        if (isBlank(endpoint.apiToken())) {
            return models;
        }

        HttpURLConnection connection = null;
        try {
            connection = openConnection("GET", modelsUrl(endpoint.baseUrl()), endpoint, READ_TIMEOUT_MS);
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                return models;
            }
            JSONArray items = new JSONObject(OpenAIClient.readResponse(connection)).optJSONArray(modelsKey());
            if (items == null) {
                return models;
            }
            for (JSONObject item : JsonUtils.objects(items)) {
                String model = item == null ? "" : listedModel(item);
                if (!model.isEmpty()) {
                    models.add(model);
                }
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not fetch models of " + name, ex);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
        return models;
    }

    private boolean isIncomplete(Endpoint endpoint) {
        return isBlank(endpoint.apiToken()) || cleanModel(endpoint.model()).isEmpty();
    }

    private static boolean isBlank(@Nullable String text) {
        return text == null || text.trim().isEmpty();
    }

    /**
     * Sends the prompt, and again without the effort if the endpoint refuses it.
     */
    private Response send(Endpoint endpoint, String prompt, @Nullable String imageJpegBase64, int readTimeoutMs) {
        Response response = send(endpoint, prompt, imageJpegBase64, true, readTimeoutMs);
        if (response.code == HttpURLConnection.HTTP_BAD_REQUEST
                && isThinkingRefused(response.body.toLowerCase(Locale.ROOT))) {
            Logger.printDebug(() -> "Retrying " + name + " request without thinking");
            return send(endpoint, prompt, imageJpegBase64, false, readTimeoutMs);
        }
        return response;
    }

    private Response send(Endpoint endpoint, String prompt, @Nullable String imageJpegBase64,
                          boolean includeThinking, int readTimeoutMs) {
        HttpURLConnection connection = null;
        try {
            String model = cleanModel(endpoint.model());
            byte[] body = buildRequestBody(model, prompt, imageJpegBase64, endpoint.reasoningEffort(), includeThinking)
                    .toString().getBytes(StandardCharsets.UTF_8);

            connection = openConnection("POST", requestUrl(endpoint.baseUrl(), model), endpoint, readTimeoutMs);
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setDoOutput(true);
            Requester.writeBody(connection, body);

            final int code = connection.getResponseCode();
            return new Response(code, code == HttpURLConnection.HTTP_OK
                    ? OpenAIClient.readResponse(connection)
                    : OpenAIClient.readErrorBody(connection));
        } catch (Exception ex) {
            Logger.printDebug(() -> name + " connection error", ex);
            return new Response(-1, ex.getClass().getSimpleName());
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private HttpURLConnection openConnection(String method, String url, Endpoint endpoint,
                                             int readTimeoutMs) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setRequestMethod(method);
        connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
        connection.setReadTimeout(readTimeoutMs);
        setHeaders(connection, endpoint.apiToken().trim());
        return connection;
    }

    @Nullable
    private String parseAnswer(String response) throws JSONException {
        JSONArray parts = answerParts(new JSONObject(response));
        if (parts == null) {
            return null;
        }

        StringBuilder answer = new StringBuilder();
        for (JSONObject part : JsonUtils.objects(parts)) {
            if (part != null && isAnswerText(part)) {
                answer.append(part.optString("text", ""));
            }
        }
        return answer.length() == 0 ? null : answer.toString();
    }

    /**
     * @param body The answer, or the error if the code is not 200.
     */
    private record Response(int code, String body) {
    }
}
