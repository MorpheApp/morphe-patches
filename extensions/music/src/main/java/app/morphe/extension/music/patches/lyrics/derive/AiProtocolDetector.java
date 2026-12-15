/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.derive;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.music.patches.lyrics.derive.LyricsAiEndpointConfig.Endpoint;

/**
 * Lightweight URL inference plus active probing. No UI protocol selector is needed.
 * <p>
 * A full standard URL is strong evidence, not proof. The protocol is still validated,
 * schema-checked, and fallback-capable.
 */
public final class AiProtocolDetector {

    private AiProtocolDetector() {
    }

    /** How much evidence supports a guess. */
    public enum Confidence {
        HIGH,
        MEDIUM,
        LOW,
        UNKNOWN
    }

    /**
     * A protocol guess. {@code locked} means strong full-URL evidence;
     * it is not a guarantee that the server supports the protocol or that validation will succeed.
     */
    public record ProtocolGuess(
            AiProtocol protocol,
            boolean locked,
            Confidence confidence,
            @Nullable String suggestedModel,
            String reason
    ) {
        public boolean uncertain() {
            return !locked || confidence != Confidence.HIGH;
        }
    }

    /** Result of a test/save probe. */
    public record ValidationResult(
            @Nullable String error,
            AiProtocol protocol,
            boolean locked,
            Confidence confidence,
            String reason
    ) {
        public static ValidationResult success(AiProtocol protocol, boolean locked,
                                               Confidence confidence, String reason) {
            return new ValidationResult(null, protocol, locked, confidence, reason);
        }

        public static ValidationResult failure(String error, AiProtocol protocol,
                                               boolean locked, Confidence confidence, String reason) {
            return new ValidationResult(error, protocol, locked, confidence, reason);
        }

        /** Never claims 100% certainty. */
        public boolean uncertain() {
            return !locked || confidence != Confidence.HIGH || error != null;
        }
    }

    /**
     * Synchronous, network-free inference from a URL.
     * Returns null when the URL alone is not enough; call {@link #validateAndDetect(Endpoint)}.
     */
    @Nullable
    public static AiProtocol detectFromUrl(@Nullable String baseUrl) {
        ProtocolGuess guess = detectGuessFromUrl(baseUrl);
        return guess == null ? null : guess.protocol();
    }

    /** Full-URL guess, including confidence and suggested model. */
    @Nullable
    public static ProtocolGuess detectGuessFromUrl(@Nullable String baseUrl) {
        if (baseUrl == null) return null;
        String base = trimBase(baseUrl);
        String lower = stripQueryAndFragment(base.toLowerCase(Locale.ROOT));

        // Explicit endpoint paths first. These are strong but not absolute proof.
        if (lower.endsWith("/chat/completions")) {
            return guess(AiProtocol.OPENAI_COMPATIBLE, true, Confidence.HIGH,
                    null, "explicit /chat/completions");
        }
        if (lower.endsWith("/completions")) {
            return guess(AiProtocol.OPENAI_COMPATIBLE, true, Confidence.HIGH,
                    null, "explicit /completions");
        }
        if (lower.endsWith("/messages")) {
            boolean officialAnthropic = lower.contains("api.anthropic.com");
            return guess(AiProtocol.ANTHROPIC, true, Confidence.HIGH,
                    null, officialAnthropic ? "Anthropic /v1/messages" : "explicit /messages");
        }
        if (lower.endsWith(":generatecontent")) {
            return guess(AiProtocol.GEMINI, true, Confidence.HIGH,
                    extractGeminiModel(base), "Gemini :generateContent");
        }

        // Gemini OpenAI-compatible layer must not become native Gemini.
        if (lower.contains("generativelanguage.googleapis.com")) {
            if (lower.contains("/v1beta/openai")) {
                boolean fullChat = lower.endsWith("/chat/completions");
                return guess(AiProtocol.OPENAI_COMPATIBLE, fullChat, Confidence.HIGH,
                        null, "Gemini OpenAI-compatible /v1beta/openai");
            }
            if (lower.contains("/v1beta")) {
                return guess(AiProtocol.GEMINI, false, Confidence.MEDIUM,
                        null, "Gemini native /v1beta base");
            }
        }

        // Anthropic OpenAI-compatible layer must not become native Claude.
        if (lower.contains("api.anthropic.com")) {
            if (lower.contains("/chat/completions")) {
                return guess(AiProtocol.OPENAI_COMPATIBLE, true, Confidence.HIGH,
                        null, "Anthropic OpenAI-compatible /chat/completions");
            }
            if (lower.endsWith("/v1/messages") || lower.endsWith("/messages")) {
                return guess(AiProtocol.ANTHROPIC, true, Confidence.HIGH,
                        null, "Anthropic native /v1/messages");
            }
            // https://api.anthropic.com/v1 alone is ambiguous; probe it.
        }

        return null;
    }

    /** Probe the endpoint and choose a protocol. Never requires a UI selector. */
    public static ValidationResult validateAndDetect(Endpoint endpoint) {
        ProtocolGuess urlGuess = detectGuessFromUrl(endpoint.baseUrl());
        AiProtocol current = endpoint.protocol() == null
                ? AiProtocol.OPENAI_COMPATIBLE : endpoint.protocol();
        AiProtocol preferred = urlGuess != null ? urlGuess.protocol() : current;
        boolean urlLocked = urlGuess != null && urlGuess.locked();
        Confidence urlConfidence = urlGuess != null ? urlGuess.confidence() : Confidence.UNKNOWN;
        String urlReason = urlGuess != null ? urlGuess.reason() : "probe";

        List<AiProtocol> candidates = new ArrayList<>();
        addCandidate(candidates, preferred);
        addCandidate(candidates, AiProtocol.OPENAI_COMPATIBLE);
        addCandidate(candidates, AiProtocol.GEMINI);
        addCandidate(candidates, AiProtocol.ANTHROPIC);

        String lastError = "Could not detect protocol";
        String preferredError = null;

        for (AiProtocol candidate : candidates) {
            String error = probe(endpoint.withProtocol(candidate), candidate);
            if (error == null) {
                boolean locked = urlLocked && candidate == preferred;
                Confidence confidence = locked ? Confidence.HIGH : Confidence.MEDIUM;
                String reason = locked ? urlReason : "probe + response schema";
                return ValidationResult.success(candidate, locked, confidence, reason);
            }
            lastError = error;
            if (candidate == preferred) {
                preferredError = error;
            }
        }

        // Keep uncertainty on failure; do not silently switch protocol. Show why the
        // protocol the URL/feature pointed at failed, not which probe happened to run last.
        final String reportedError = preferredError != null ? preferredError : lastError;
        return ValidationResult.failure(reportedError, preferred, urlLocked, urlConfidence, urlReason);
    }

    private static String probe(Endpoint endpoint, AiProtocol protocol) {
        return switch (protocol) {
            case OPENAI_COMPATIBLE -> OpenAIClient.validationError(endpoint);
            case GEMINI -> GeminiNativeClient.validationError(
                    endpoint.baseUrl(), endpoint.apiToken(), endpoint.model(), endpoint.reasoningEffort());
            case ANTHROPIC -> AnthropicNativeClient.validationError(
                    endpoint.baseUrl(), endpoint.apiToken(), endpoint.model(), endpoint.reasoningEffort());
        };
    }

    private static ProtocolGuess guess(AiProtocol protocol, boolean locked, Confidence confidence,
                                       @Nullable String suggestedModel, String reason) {
        return new ProtocolGuess(protocol, locked, confidence, suggestedModel, reason);
    }

    private static void addCandidate(List<AiProtocol> candidates, @Nullable AiProtocol protocol) {
        if (protocol != null && !candidates.contains(protocol)) {
            candidates.add(protocol);
        }
    }

    @Nullable
    private static String extractGeminiModel(String base) {
        String value = stripQueryAndFragment(base);
        int models = value.toLowerCase(Locale.ROOT).indexOf("/models/");
        if (models < 0) return null;
        int start = models + "/models/".length();
        int end = value.indexOf(':', start);
        if (end < 0 || end <= start) return null;
        String model = value.substring(start, end).trim();
        return model.isEmpty() ? null : model;
    }

    private static String stripQueryAndFragment(String value) {
        int q = value.indexOf('?');
        if (q >= 0) value = value.substring(0, q);
        int f = value.indexOf('#');
        if (f >= 0) value = value.substring(0, f);
        return value;
    }

    /**
     * @return The base URL without its query, its fragment and its trailing slashes.
     */
    static String trimBaseUrl(String base) {
        return trimBase(stripQueryAndFragment(base.trim()));
    }

    private static String trimBase(String base) {
        String result = base.trim();
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }
}
