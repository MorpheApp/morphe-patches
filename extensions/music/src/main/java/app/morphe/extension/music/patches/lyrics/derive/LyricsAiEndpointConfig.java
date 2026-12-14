/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5757
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.derive;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.Map;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;

/**
 * One endpoint slot per AI feature. A saved slot takes precedence over the shared endpoint
 * settings, so each feature can point at a different service without changing the others.
 */
public final class LyricsAiEndpointConfig {

    public static final String DEFAULT_SLOTS_JSON = "{}";

    public enum Feature {
        TRANSLATION("translation"),
        ROMANIZATION("romanization"),
        SECTION("section"),
        SHARE("share"),
        ASK_MUSIC("ask_music");

        public final String key;

        Feature(String key) {
            this.key = key;
        }
    }

    public record Endpoint(String baseUrl, String apiToken, String model,
                           String extraHeaders, String extraBody, String reasoningEffort,
                           AiProtocol protocol) {

        /** Returns a copy with only the wire protocol changed. */
        public Endpoint withProtocol(AiProtocol protocol) {
            return new Endpoint(baseUrl, apiToken, model, extraHeaders, extraBody,
                    reasoningEffort, protocol == null ? AiProtocol.OPENAI_COMPATIBLE : protocol);
        }

        /** Compatibility constructor; unknown old slots default to OpenAI-compatible. */
        public Endpoint(String baseUrl, String apiToken, String model,
                        String extraHeaders, String extraBody, String reasoningEffort) {
            this(baseUrl, apiToken, model, extraHeaders, extraBody, reasoningEffort,
                    AiProtocol.OPENAI_COMPATIBLE);
        }

        /** The values of the shared form, used when a feature has no saved slot. */
        public static Endpoint shared() {
            return new Endpoint(
                    Settings.LYRICS_AI_BASE_URL.get(),
                    Settings.LYRICS_AI_API_TOKEN.get(),
                    Settings.LYRICS_AI_MODEL.get(),
                    Settings.LYRICS_AI_EXTRA_HEADERS.get(),
                    Settings.LYRICS_AI_EXTRA_BODY.get(),
                    Settings.LYRICS_AI_REASONING_EFFORT.get(),
                    AiProtocol.fromPersisted(Settings.LYRICS_AI_PROTOCOL.get()));
        }

        private JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                obj.put("baseUrl", baseUrl);
                obj.put("apiToken", apiToken);
                obj.put("model", model);
                obj.put("extraHeaders", extraHeaders);
                obj.put("extraBody", extraBody);
                obj.put("reasoningEffort", reasoningEffort);
                // Appended field; old slots without it are read as OPENAI_COMPATIBLE.
                obj.put("protocol", protocol == null
                        ? AiProtocol.OPENAI_COMPATIBLE.persistedId
                        : protocol.persistedId);
            } catch (JSONException ex) {
                Logger.printException(() -> "Could not serialize an AI endpoint slot", ex);
            }
            return obj;
        }

        private static Endpoint fromJson(JSONObject obj) {
            return new Endpoint(
                    obj.optString("baseUrl", ""),
                    obj.optString("apiToken", ""),
                    obj.optString("model", ""),
                    obj.optString("extraHeaders", ""),
                    obj.optString("extraBody", ""),
                    obj.optString("reasoningEffort", ""),
                    AiProtocol.fromPersisted(obj.optString("protocol", "")));
        }
    }

    private LyricsAiEndpointConfig() {
    }

    /** The endpoint a feature actually uses: its slot when saved, otherwise the shared one. */
    public static Endpoint effective(Feature feature) {
        final Endpoint saved = saved(feature);
        return saved == null ? Endpoint.shared() : saved;
    }

    /** The saved slot of a feature, or null when it never saved one. */
    @Nullable
    public static Endpoint saved(Feature feature) {
        final String raw = Settings.LYRICS_AI_ENDPOINT_SLOTS.get();
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        try {
            final String entry = new JSONObject(raw).optString(feature.key, "");
            return entry.isEmpty() ? null : Endpoint.fromJson(new JSONObject(entry));
        } catch (JSONException ex) {
            Logger.printDebug(() -> "Invalid AI endpoint slots", ex);
            return null;
        }
    }

    public static void save(Feature feature, Endpoint endpoint) {
        final Map<String, Endpoint> all = loadAll();
        all.put(feature.key, endpoint);
        storeAll(all);
    }

    /** Removes a feature's slot so it falls back to the shared endpoint again. */
    public static void clear(Feature feature) {
        final Map<String, Endpoint> all = loadAll();
        if (all.remove(feature.key) != null) {
            storeAll(all);
        }
    }

    private static void storeAll(Map<String, Endpoint> all) {
        final JSONObject obj = new JSONObject();
        for (Map.Entry<String, Endpoint> entry : all.entrySet()) {
            try {
                obj.put(entry.getKey(), entry.getValue().toJson());
            } catch (JSONException ex) {
                Logger.printException(() -> "Could not save AI endpoint slot " + entry.getKey(), ex);
            }
        }
        Settings.LYRICS_AI_ENDPOINT_SLOTS.save(obj.toString());
    }

    private static Map<String, Endpoint> loadAll() {
        final Map<String, Endpoint> all = new LinkedHashMap<>();
        final String raw = Settings.LYRICS_AI_ENDPOINT_SLOTS.get();
        if (raw == null || raw.trim().isEmpty()) {
            return all;
        }
        try {
            final JSONObject obj = new JSONObject(raw);
            for (Feature feature : Feature.values()) {
                final String entry = obj.optString(feature.key, "");
                if (!entry.isEmpty()) {
                    all.put(feature.key, Endpoint.fromJson(new JSONObject(entry)));
                }
            }
        } catch (JSONException ex) {
            Logger.printDebug(() -> "Invalid AI endpoint slots", ex);
        }
        return all;
    }
}
