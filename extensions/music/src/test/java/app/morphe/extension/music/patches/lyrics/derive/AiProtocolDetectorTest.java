/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.derive;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import app.morphe.extension.shared.requests.LocalHttpServer;

public class AiProtocolDetectorTest {

    @Test
    public void explicitOpenAiPathsWin() {
        assertEquals(AiProtocol.OPENAI_COMPATIBLE,
                AiProtocolDetector.detectFromUrl("https://api.openai.com/v1/chat/completions"));
        assertEquals(AiProtocol.OPENAI_COMPATIBLE,
                AiProtocolDetector.detectFromUrl("https://api.openai.com/v1/completions"));
        assertEquals(AiProtocol.OPENAI_COMPATIBLE,
                AiProtocolDetector.detectFromUrl(
                        "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions"));
        assertEquals(AiProtocol.OPENAI_COMPATIBLE,
                AiProtocolDetector.detectFromUrl("https://api.anthropic.com/v1/chat/completions"));
    }

    @Test
    public void geminiOpenAiCompatibleIsNotNativeGemini() {
        assertEquals(AiProtocol.OPENAI_COMPATIBLE,
                AiProtocolDetector.detectFromUrl("https://generativelanguage.googleapis.com/v1beta/openai"));
    }

    @Test
    public void nativeGeminiUrl() {
        assertEquals(AiProtocol.GEMINI,
                AiProtocolDetector.detectFromUrl("https://generativelanguage.googleapis.com/v1beta"));
        assertEquals(AiProtocol.GEMINI,
                AiProtocolDetector.detectFromUrl(
                        "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent"));
    }

    @Test
    public void nativeAnthropicUrl() {
        assertEquals(AiProtocol.ANTHROPIC,
                AiProtocolDetector.detectFromUrl("https://api.anthropic.com/v1/messages"));
    }

    @Test
    public void ambiguousUrlsReturnNull() {
        assertNull(AiProtocolDetector.detectFromUrl("https://api.openai.com/v1"));
        assertNull(AiProtocolDetector.detectFromUrl("https://api.anthropic.com/v1"));
        assertNull(AiProtocolDetector.detectFromUrl("https://example.test"));
        assertNull(AiProtocolDetector.detectFromUrl(null));
    }

    @Test
    public void fullStandardUrlsAreStrongButNotCertain() {
        AiProtocolDetector.ProtocolGuess openAi = AiProtocolDetector.detectGuessFromUrl(
                "https://api.openai.com/v1/chat/completions");
        assertEquals(AiProtocol.OPENAI_COMPATIBLE, openAi.protocol());
        assertTrue(openAi.locked());
        assertEquals(AiProtocolDetector.Confidence.HIGH, openAi.confidence());
        // A URL guess still is not a validation result; validateAndDetect performs schema checks.

        AiProtocolDetector.ProtocolGuess claude = AiProtocolDetector.detectGuessFromUrl(
                "https://api.anthropic.com/v1/messages");
        assertEquals(AiProtocol.ANTHROPIC, claude.protocol());
        assertTrue(claude.locked());
    }

    @Test
    public void geminiNativeFullUrlExtractsModelAndStripsQuery() {
        AiProtocolDetector.ProtocolGuess guess = AiProtocolDetector.detectGuessFromUrl(
                "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=secret");
        assertEquals(AiProtocol.GEMINI, guess.protocol());
        assertTrue(guess.locked());
        assertEquals("gemini-2.5-flash", guess.suggestedModel());
    }

    @Test
    public void allProbesFailReportsPreferredProtocolErrorNotLastProbe() throws Exception {
        try (LocalHttpServer server = new LocalHttpServer()) {
            for (int request = 1; request <= 4; request++) {
                server.addResponse(404, "failed " + request);
            }
            LyricsAiEndpointConfig.Endpoint endpoint = new LyricsAiEndpointConfig.Endpoint(
                    server.getUrl() + "/v1beta", "key", "gemini-flash-latest", "", "", "", AiProtocol.GEMINI);

            AiProtocolDetector.ValidationResult result = AiProtocolDetector.validateAndDetect(endpoint);

            assertEquals(AiProtocol.GEMINI, result.protocol());
            assertEquals("failed 1", result.error());
        }
    }

    @Test
    public void baseUrlsRemainUncertain() {
        AiProtocolDetector.ProtocolGuess guess = AiProtocolDetector.detectGuessFromUrl(
                "https://generativelanguage.googleapis.com/v1beta");
        assertEquals(AiProtocol.GEMINI, guess.protocol());
        assertFalse(guess.locked());
        assertNull(AiProtocolDetector.detectGuessFromUrl("https://api.anthropic.com/v1"));
    }

}
