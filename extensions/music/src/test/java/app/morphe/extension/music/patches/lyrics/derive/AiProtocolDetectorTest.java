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

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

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
        try (ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))) {
            AtomicInteger requestNumber = new AtomicInteger();
            Thread serverThread = new Thread(() -> {
                for (int request = 0; request < 4; request++) {
                    try (Socket socket = server.accept()) {
                        socket.setSoTimeout(5000);
                        BufferedReader reader = new BufferedReader(
                                new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                        reader.readLine(); // request line
                        int contentLength = 0;
                        String line;
                        while ((line = reader.readLine()) != null && !line.isEmpty()) {
                            int colon = line.indexOf(':');
                            if (colon > 0 && "Content-Length".equalsIgnoreCase(line.substring(0, colon))) {
                                contentLength = Integer.parseInt(line.substring(colon + 1).trim());
                            }
                        }
                        if (contentLength > 0) {
                            reader.skip(contentLength);
                        }

                        byte[] payload = ("failed " + requestNumber.incrementAndGet())
                                .getBytes(StandardCharsets.UTF_8);
                        OutputStream out = socket.getOutputStream();
                        byte[] headers = ("HTTP/1.1 404 Not Found\r\n"
                                + "Content-Length: " + payload.length + "\r\n"
                                + "Content-Type: text/plain\r\n"
                                + "Connection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8);
                        out.write(headers);
                        out.write(payload);
                        out.flush();
                    } catch (Exception ignored) {
                        // The client-side result assertions report which probe went wrong.
                    }
                }
            });
            serverThread.setDaemon(true);
            serverThread.start();

            String baseUrl = "http://127.0.0.1:" + server.getLocalPort() + "/v1beta";
            LyricsAiEndpointConfig.Endpoint endpoint = new LyricsAiEndpointConfig.Endpoint(
                    baseUrl, "key", "gemini-flash-latest", "", "", "", AiProtocol.GEMINI);

            try {
                AiProtocolDetector.ValidationResult result = AiProtocolDetector.validateAndDetect(endpoint);

                assertEquals(AiProtocol.GEMINI, result.protocol());
                assertEquals("failed 1", result.error());
            } finally {
                server.close();
                serverThread.join(2000);
            }
        }
    }

    @Test
    public void baseUrlsRemainUncertain() {
        AiProtocolDetector.ProtocolGuess guess = AiProtocolDetector.detectGuessFromUrl(
                "https://generativelanguage.googleapis.com/v1beta");
        assertEquals(AiProtocol.GEMINI, guess.protocol());
        assertFalse(guess.locked());
        assertTrue(guess.uncertain());
        assertNull(AiProtocolDetector.detectGuessFromUrl("https://api.anthropic.com/v1"));
    }

}
