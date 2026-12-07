/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.derive;

import androidx.annotation.Nullable;

/**
 * Wire protocol used by a single {@code openai_compatible} endpoint slot.
 * The provider id in settings stays {@code openai_compatible}; only the request protocol changes.
 */
public enum AiProtocol {
    OPENAI_COMPATIBLE(
            "openai_compatible",
            "OpenAI Compatible",
            "https://api.openai.com/v1",
            "gpt-4o-mini",
            true,
            true),
    GEMINI(
            "gemini",
            "Gemini native",
            "https://generativelanguage.googleapis.com/v1beta",
            "gemini-flash-latest",
            false,
            false),
    ANTHROPIC(
            "anthropic",
            "Anthropic Claude native",
            "https://api.anthropic.com/v1",
            "claude-sonnet-4-5",
            false,
            false);

    /** Value persisted in settings JSON. */
    public final String persistedId;
    /** Human-readable label shown in dialogs and provider rows. */
    public final String label;
    /** Default endpoint used when switching to this protocol. */
    public final String defaultBaseUrl;
    /** Default model used when switching to this protocol. */
    public final String defaultModel;
    /** Whether generic OpenAI-style extra request headers are shown and applied. */
    public final boolean supportsExtraHeaders;
    /** Whether generic OpenAI-style extra request body fields are shown and applied. */
    public final boolean supportsExtraBody;

    AiProtocol(String persistedId, String label, String defaultBaseUrl, String defaultModel,
               boolean supportsExtraHeaders, boolean supportsExtraBody) {
        this.persistedId = persistedId;
        this.label = label;
        this.defaultBaseUrl = defaultBaseUrl;
        this.defaultModel = defaultModel;
        this.supportsExtraHeaders = supportsExtraHeaders;
        this.supportsExtraBody = supportsExtraBody;
    }

    /** Unknown or missing values fall back to {@link #OPENAI_COMPATIBLE}. */
    public static AiProtocol fromPersisted(@Nullable String value) {
        if (value != null) {
            for (AiProtocol protocol : values()) {
                if (protocol.persistedId.equalsIgnoreCase(value.trim())
                        || protocol.name().equalsIgnoreCase(value.trim())) {
                    return protocol;
                }
            }
        }
        return OPENAI_COMPATIBLE;
    }
}
