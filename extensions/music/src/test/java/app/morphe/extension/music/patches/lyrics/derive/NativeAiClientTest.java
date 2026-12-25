/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.derive;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.patches.lyrics.derive.LyricsAiEndpointConfig.Endpoint;
import app.morphe.extension.shared.requests.LocalHttpServer;
import app.morphe.extension.shared.requests.LocalHttpServer.Request;

/**
 * Requests to the native Gemini and Anthropic endpoints.
 */
public class NativeAiClientTest {

    private static final String GEMINI_ANSWER = """
            {"candidates": [{"content": {"parts": [
                {"text": "a thought", "thought": true}, {"text": "1. one\\n"}, {"text": "2. two"}]}}]}""";
    private static final String ANTHROPIC_ANSWER = """
            {"content": [{"type": "thinking", "thinking": "a thought"},
                {"type": "text", "text": "1. one\\n"}, {"type": "text", "text": "2. two"}]}""";
    private static final String ANSWER_TEXT = "1. one\n2. two";

    private LocalHttpServer server;

    @Before
    public void setUp() throws IOException {
        LyricsTestEnv.bootstrap();
        server = new LocalHttpServer();
    }

    @After
    public void tearDown() throws IOException {
        server.close();
    }

    private Endpoint gemini(String model, String effort) {
        return new Endpoint(server.getUrl() + "/v1beta", " key ", model, "", "", effort, AiProtocol.GEMINI);
    }

    private Endpoint anthropic(String model, String effort) {
        return new Endpoint(server.getUrl() + "/v1/", " key ", model, "", "", effort, AiProtocol.ANTHROPIC);
    }

    private JSONObject sentJson(int request) throws Exception {
        return new JSONObject(server.getRequests().get(request).body());
    }

    private void assertSentJson(int request, String expected) throws Exception {
        assertEquals(toComparable(new JSONObject(expected)), toComparable(sentJson(request)));
    }

    /**
     * @return The value with maps and lists, because JSON objects have no equals method.
     */
    private static Object toComparable(Object value) throws JSONException {
        if (value instanceof JSONObject object) {
            Map<String, Object> map = new HashMap<>();
            for (Iterator<String> keys = object.keys(); keys.hasNext(); ) {
                String key = keys.next();
                map.put(key, toComparable(object.get(key)));
            }
            return map;
        }
        if (value instanceof JSONArray array) {
            List<Object> list = new ArrayList<>();
            for (int i = 0; i < array.length(); i++) {
                list.add(toComparable(array.get(i)));
            }
            return list;
        }
        return value;
    }

    @Test
    public void geminiRequest() throws Exception {
        server.addResponse(200, GEMINI_ANSWER);

        assertEquals(ANSWER_TEXT, OpenAIClient.request(gemini("models/gemini-2.5-flash", "high"), "prompt"));

        Request request = server.getRequests().get(0);
        assertEquals("POST", request.method());
        assertEquals("/v1beta/models/gemini-2.5-flash:generateContent", request.path());
        assertEquals("key", request.headers().get("x-goog-api-key"));
        assertEquals("application/json", request.headers().get("content-type"));
        assertSentJson(0, """
                {"contents": [{"role": "user", "parts": [{"text": "prompt"}]}],
                 "generationConfig": {"thinkingConfig": {"includeThoughts": false, "thinkingBudget": 16384}}}""");
    }

    @Test
    public void anthropicRequest() throws Exception {
        server.addResponse(200, ANTHROPIC_ANSWER);

        assertEquals(ANSWER_TEXT, OpenAIClient.request(anthropic(" some-model ", "high"), "prompt"));

        Request request = server.getRequests().get(0);
        assertEquals("POST", request.method());
        assertEquals("/v1/messages", request.path());
        assertEquals("key", request.headers().get("x-api-key"));
        assertEquals("2023-06-01", request.headers().get("anthropic-version"));
        assertEquals("application/json", request.headers().get("content-type"));
        assertSentJson(0, """
                {"model": "some-model", "max_tokens": 10240,
                 "messages": [{"role": "user", "content": "prompt"}],
                 "thinking": {"type": "enabled", "budget_tokens": 8192}}""");
    }

    @Test
    public void imageIsSentBeforePrompt() throws Exception {
        server.addResponse(200, GEMINI_ANSWER).addResponse(200, ANTHROPIC_ANSWER);

        OpenAIClient.request(gemini("gemini-2.0-flash", ""), "prompt", "SU1H");
        OpenAIClient.request(anthropic("some-model", "off"), "prompt", "SU1H");

        assertSentJson(0, """
                {"contents": [{"role": "user", "parts": [
                    {"inline_data": {"mime_type": "image/jpeg", "data": "SU1H"}}, {"text": "prompt"}]}]}""");
        assertSentJson(1, """
                {"model": "some-model", "max_tokens": 4096, "messages": [{"role": "user", "content": [
                    {"type": "image", "source": {"type": "base64", "media_type": "image/jpeg", "data": "SU1H"}},
                    {"type": "text", "text": "prompt"}]}]}""");
    }

    @Test
    public void refusedThinkingIsLeftOut() throws Exception {
        server.addResponse(400, "Thinking is not supported").addResponse(200, GEMINI_ANSWER)
                .addResponse(400, "max_tokens is too large").addResponse(200, ANTHROPIC_ANSWER);

        assertEquals(ANSWER_TEXT, OpenAIClient.request(gemini("gemini-3-pro", "low"), "prompt"));
        assertEquals(ANSWER_TEXT, OpenAIClient.request(anthropic("some-model", "low"), "prompt"));

        assertTrue(sentJson(0).has("generationConfig"));
        assertFalse(sentJson(1).has("generationConfig"));
        assertTrue(sentJson(2).has("thinking"));
        assertFalse(sentJson(3).has("thinking"));
    }

    @Test
    public void otherErrorsAreNotRetried() {
        server.addResponse(400, "Bad prompt").addResponse(500, "thinking");

        assertNull(OpenAIClient.request(gemini("gemini-3-pro", "low"), "prompt"));
        assertNull(OpenAIClient.request(anthropic("some-model", "low"), "prompt"));

        assertEquals(2, server.getRequests().size());
    }

    @Test
    public void unusableAnswersAreNull() {
        server.addResponse(200, "{}").addResponse(200, "not json")
                .addResponse(200, "{}").addResponse(200, "not json");

        for (int i = 0; i < 2; i++) {
            assertNull(OpenAIClient.request(gemini("gemini-3-pro", "low"), "prompt"));
        }
        for (int i = 0; i < 2; i++) {
            assertNull(OpenAIClient.request(anthropic("some-model", "low"), "prompt"));
        }
    }
}
