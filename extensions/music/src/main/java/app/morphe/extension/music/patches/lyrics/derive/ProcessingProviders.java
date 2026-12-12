/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3877
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.derive;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Utils;

/**
 * Translation and romanization provider ids, and the AI request path they share. Provider
 * settings are comma separated priority lists; a leading {@code -} disables an entry.
 */
public final class ProcessingProviders {

    /** Translation and romanization already included in the lyrics source. */
    public static final String EMBEDDED = "embedded";
    public static final String GOOGLE = "google";
    public static final String LOCAL = "local";
    /** The Rime word tables, the user's own lists included. Named "Rime Wordlist" in the settings. */
    public static final String RIME = "rime";
    /** The system ICU transliterator, a fallback that needs no download. Named "ICU Transliterator". */
    public static final String ICU = "icu";
    public static final String OPENAI_COMPATIBLE = "openai_compatible";
    public static final String DEEPL = "deepl";
    /** On-device Gemini Nano through Android ML Kit. Used only when the model is installed. */
    public static final String GEMINI_NANO = "gemini_nano";

    /** Brand names, kept out of the string resources so no translation can restate them. */
    public static final String EMBEDDED_LABEL = "Embedded";
    public static final String GOOGLE_LABEL = "Google Translate";
    public static final String OPENAI_COMPATIBLE_LABEL = "OpenAI Compatible";
    public static final String DEEPL_LABEL = "DeepL";
    public static final String GEMINI_NANO_LABEL = "Gemini Nano (On-device)";

    public static final List<String> TRANSLATION_ORDER =
            List.of(EMBEDDED, GOOGLE, OPENAI_COMPATIBLE, DEEPL, GEMINI_NANO);
    public static final List<String> ROMANIZATION_ORDER =
            List.of(EMBEDDED, GOOGLE, LOCAL, RIME, ICU, OPENAI_COMPATIBLE, GEMINI_NANO);

    public static final String DEFAULT_TRANSLATION_ORDER =
            "embedded,google,-openai_compatible,-deepl,-gemini_nano";
    public static final String DEFAULT_ROMANIZATION_ORDER =
            "embedded,google,-local,-rime,icu,-openai_compatible,-gemini_nano";
    /** Endpoints offered by name, in the order they are listed. */
    public static final List<EndpointPreset> ENDPOINT_PRESETS = List.of(
            EndpointPreset.of("OpenAI", "https://api.openai.com/v1"),
            EndpointPreset.of("Anthropic Claude (OpenAI Compatible)", "https://api.anthropic.com/v1"),
            // Its compatibility layer wants the "models/" form. The -latest alias follows the
            // newest Flash model, so the preset does not end on a retired one.
            EndpointPreset.of("Gemini (OpenAI Compatible)",
                    "https://generativelanguage.googleapis.com/v1beta/openai",
                    "models/gemini-flash-latest"),
            EndpointPreset.of("OpenRouter", "https://openrouter.ai/api/v1"),
            EndpointPreset.of("DeepSeek", "https://api.deepseek.com/v1"),
            EndpointPreset.of("Groq", "https://api.groq.com/openai/v1"),
            EndpointPreset.of("Mistral", "https://api.mistral.ai/v1"),
            EndpointPreset.of("xAI Grok", "https://api.x.ai/v1"),
            EndpointPreset.of("Together AI", "https://api.together.xyz/v1"),
            EndpointPreset.of("Qwen (DashScope)",
                    "https://dashscope.aliyuncs.com/compatible-mode/v1"),
            EndpointPreset.of("Z.AI (GLM)", "https://open.bigmodel.cn/api/paas/v4"),
            EndpointPreset.of("Moonshot (Kimi)", "https://api.moonshot.cn/v1"),
            EndpointPreset.of("Pollinations (free)", "https://text.pollinations.ai/openai"),
            EndpointPreset.nativeOf("Gemini",
                    "https://generativelanguage.googleapis.com/v1beta",
                    AiProtocol.GEMINI.defaultModel,
                    AiProtocol.GEMINI),
            EndpointPreset.nativeOf("Anthropic Claude",
                    "https://api.anthropic.com/v1",
                    AiProtocol.ANTHROPIC.defaultModel,
                    AiProtocol.ANTHROPIC));

    private ProcessingProviders() {
    }

    /** Parse the stored list; a provider missing from it is enabled by default. */
    public static List<ProviderEntry> parseOrder(@Nullable String stored, List<String> known) {
        List<ProviderEntry> entries = new ArrayList<>(known.size());
        Set<String> seen = new HashSet<>(known.size());

        if (stored != null) {
            for (String raw : stored.split(",")) {
                String token = raw.trim();
                if (token.isEmpty()) {
                    continue;
                }
                boolean enabled = true;
                if (token.startsWith("-")) {
                    enabled = false;
                    token = token.substring(1).trim();
                }
                if (token.isEmpty() || !known.contains(token) || !seen.add(token)) {
                    continue;
                }
                entries.add(new ProviderEntry(token, enabled));
            }
        }

        for (String id : known) {
            if (!seen.contains(id)) {
                // Embedded readings used to be unconditional, so keep them ahead of older lists.
                if (EMBEDDED.equals(id)) {
                    entries.add(0, new ProviderEntry(id, true));
                } else if (RIME.equals(id)) {
                    // Rime Wordlist fetches word lists; leave it off for stored lists that predate
                    // it rather than downloading data an upgrade did not ask for.
                    entries.add(afterLocal(entries), new ProviderEntry(id, false));
                } else if (GEMINI_NANO.equals(id)) {
                    // Gemini Nano needs a model installed by Android AICore; leave it off for
                    // stored lists that predate it rather than relying on a model that may be
                    // missing. The user opts in explicitly once it is available.
                    entries.add(new ProviderEntry(id, false));
                } else {
                    entries.add(new ProviderEntry(id, true));
                }
            }
        }
        return entries;
    }

    /** Where a provider the stored list never named belongs: just after the local dictionaries. */
    private static int afterLocal(List<ProviderEntry> entries) {
        for (int i = 0; i < entries.size(); i++) {
            if (LOCAL.equals(entries.get(i).id())) {
                return i + 1;
            }
        }
        return entries.size();
    }

    public static List<String> enabledProviders(@Nullable String stored, List<String> known) {
        List<String> enabled = new ArrayList<>();
        for (ProviderEntry entry : parseOrder(stored, known)) {
            if (entry.enabled()) {
                enabled.add(entry.id());
            }
        }
        return enabled;
    }

    public static String serializeOrder(List<ProviderEntry> entries) {
        StringBuilder sb = new StringBuilder();
        for (ProviderEntry entry : entries) {
            if (Utils.isNotEmpty(sb)) {
                sb.append(',');
            }
            if (!entry.enabled()) {
                sb.append('-');
            }
            sb.append(entry.id());
        }
        return sb.toString();
    }

    /** Rewrites one provider's flag, returning {@code stored} untouched when it already matches. */
    public static String withProviderEnabled(@Nullable String stored, List<String> known,
                                             String id, boolean enabled) {
        final List<ProviderEntry> entries = parseOrder(stored, known);
        boolean changed = false;
        final List<ProviderEntry> updated = new ArrayList<>(entries.size());
        for (ProviderEntry entry : entries) {
            if (entry.id().equals(id) && entry.enabled() != enabled) {
                updated.add(new ProviderEntry(id, enabled));
                changed = true;
            } else {
                updated.add(entry);
            }
        }
        return changed ? serializeOrder(updated) : stored;
    }

    public static boolean isAi(@Nullable String provider) {
        return OPENAI_COMPATIBLE.equals(provider);
    }

    /**
     * The on-device provider is kept separate from {@link #isAi(String)} so callers that only
     * handle cloud AI (notably ruby generation) do not pick it up by accident.
     */
    public static boolean isOnDevice(@Nullable String provider) {
        return GEMINI_NANO.equals(provider);
    }

    /**
     * Generates a reply with on-device Gemini Nano if it is installed. Null when it is missing
     * or failed, so the caller can treat this provider as having answered nothing.
     */
    @Nullable
    private static Result onDeviceMapLines(String prompt, List<String> lines) {
        if (!OpenAIClient.fitsOneRequest(lines)) {
            return null;
        }
        final String response = app.morphe.extension.assistant.LyricsGenerativeAiBridge.generate(
                app.morphe.extension.shared.Utils.getContext(), prompt);
        if (response == null) {
            return null;
        }
        final String model = app.morphe.extension.assistant.LyricsGenerativeAiBridge.modelName();
        if (OpenAIClient.skipsEveryLine(response, lines)) {
            return new Result(null, model, true);
        }
        final List<String> mapped = OpenAIClient.mapResponse(response, lines);
        return mapped == null ? null : new Result(mapped, model);
    }

    /** Null when the provider cannot answer, so the caller can try the next one. */
    @Nullable
    public static Result mapLines(String provider, LyricsAiEndpointConfig.Endpoint config,
                                  String prompt, List<String> lines) {
        if (GEMINI_NANO.equals(provider)) {
            return onDeviceMapLines(prompt, lines);
        }
        if (!OPENAI_COMPATIBLE.equals(provider)) {
            return null;
        }
        final String model = config.model();
        if (!OpenAIClient.fitsOneRequest(lines)) {
            return null;
        }
        final String response = OpenAIClient.request(config, prompt);
        if (OpenAIClient.skipsEveryLine(response, lines)) {
            return new Result(null, model, true);
        }
        final List<String> mapped = OpenAIClient.mapResponse(response, lines);
        return mapped == null ? null : new Result(mapped, model);
    }

    public record ProviderEntry(String id, boolean enabled) {
    }

    /** A service offered by name; the URL is stored as the client will call it. */
    public record EndpointPreset(String label, String baseUrl, String model,
                                 @Nullable AiProtocol protocol) {
        public static EndpointPreset of(String label, String baseUrl) {
            return new EndpointPreset(label, OpenAIClient.chatUrl(baseUrl), "",
                    AiProtocol.OPENAI_COMPATIBLE);
        }

        public static EndpointPreset of(String label, String baseUrl, String model) {
            return new EndpointPreset(label, OpenAIClient.chatUrl(baseUrl), model,
                    AiProtocol.OPENAI_COMPATIBLE);
        }

        /** A native-protocol preset; its URL must NOT be rewritten to OpenAI's /chat/completions. */
        public static EndpointPreset nativeOf(String label, String baseUrl, String model,
                                              AiProtocol protocol) {
            return new EndpointPreset(label, baseUrl, model, protocol);
        }
    }

    /**
     * @param skipsEveryLine The model answered SKIP for every line, so the task has nothing to do
     *                       for these lyrics. {@code lines} is then null.
     */
    public record Result(@Nullable List<String> lines, String model, boolean skipsEveryLine) {
        public Result(List<String> lines, String model) {
            this(lines, model, false);
        }
    }
}
