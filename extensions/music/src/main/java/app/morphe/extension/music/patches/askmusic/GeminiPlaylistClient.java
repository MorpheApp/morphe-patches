package app.morphe.extension.music.patches.askmusic;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.settings.preference.AskMusicConfigPreference;

public final class GeminiPlaylistClient {

    public static final String DEFAULT_MODEL = "gemini-3.5-flash-lite";
    private static final String GEMINI_ENDPOINT_TEMPLATE =
            "https://generativelanguage.googleapis.com/v1beta/models/%s:generateContent";
    private static final int TIMEOUT_MS = 35_000;

    public static final class ChatTurn {
        public final String role;
        public final String text;
        @Nullable public final String imageBase64;

        public ChatTurn(String role, String text) {
            this(role, text, null);
        }

        public ChatTurn(String role, String text, @Nullable String imageBase64) {
            this.role = role;
            this.text = text;
            this.imageBase64 = imageBase64;
        }
    }

    public static final class ChatReply {
        public final String assistantMessage;
        @Nullable public final PlaylistPlan playlistPlan;
        @Nullable public final AskMorpheLyricsBridge.LyricsCardData lyricsCard;
        public final String rawModelJson;
        public final String memoryToSave;

        public ChatReply(String assistantMessage,
                         @Nullable PlaylistPlan playlistPlan,
                         @Nullable AskMorpheLyricsBridge.LyricsCardData lyricsCard,
                         String rawModelJson,
                         String memoryToSave) {
            this.assistantMessage = assistantMessage;
            this.playlistPlan = playlistPlan;
            this.lyricsCard = lyricsCard;
            this.rawModelJson = rawModelJson;
            this.memoryToSave = memoryToSave == null ? "" : memoryToSave.trim();
        }
    }

    private final String providerMode;
    private final String modelId;
    private final String thinkingEffort;

    public GeminiPlaylistClient() {
        this(
                Settings.ASK_MUSIC_PROVIDER_MODE.get(),
                getActiveModelStatic(),
                Settings.ASK_MUSIC_THINKING_EFFORT.get()
        );
    }

    public GeminiPlaylistClient(String modelId) {
        this(Settings.ASK_MUSIC_PROVIDER_MODE.get(), modelId, Settings.ASK_MUSIC_THINKING_EFFORT.get());
    }

    public GeminiPlaylistClient(String providerMode, String modelId, String thinkingEffort) {
        this.providerMode = "openai".equalsIgnoreCase(providerMode) ? "openai" : "gemini";
        this.modelId = (modelId == null || modelId.trim().isEmpty()) ? DEFAULT_MODEL : modelId.trim();
        this.thinkingEffort = normalizeEffort(thinkingEffort);
    }

    public static boolean isOpenAiMode() {
        return "openai".equalsIgnoreCase(Settings.ASK_MUSIC_PROVIDER_MODE.get());
    }

    public static String getActiveModelStatic() {
        String m = isOpenAiMode() ? Settings.ASK_MUSIC_OPENAI_MODEL.get() : Settings.ASK_MUSIC_GEMINI_MODEL.get();
        return (m == null || m.trim().isEmpty()) ? (isOpenAiMode() ? "gpt-4o-mini" : DEFAULT_MODEL) : m.trim();
    }

    public static String getActiveApiKeyStatic() {
        return (isOpenAiMode() ? Settings.ASK_MUSIC_OPENAI_API_KEY.get() : Settings.ASK_MUSIC_GEMINI_API_KEY.get()).trim();
    }

    public static String getTierDisplayTitle() {
        String model = getActiveModelStatic();
        if (!supportsThinking(model)) {
            return "✦ Ask Music";
        }
        String eff = normalizeEffort(Settings.ASK_MUSIC_THINKING_EFFORT.get());
        switch (eff) {
            case "medium": return "✦ Ask Music Plus";
            case "high": return "✦ Ask Music Pro";
            case "xhigh": return "✦ Ask Music Ultra";
            default: return "✦ Ask Music";
        }
    }

    public static boolean supportsThinking(String model) {
        if (model == null) return false;
        String m = model.toLowerCase(Locale.US);
        if (m.contains("tts") || m.contains("lyria") || m.contains("embedding") || m.contains("imagen")) {
            return false;
        }
        return m.contains("gemini-2.5") || m.contains("gemini-3") || m.contains("gemini-4")
                || m.contains("antigravity") || m.contains("thinking") || m.contains("reasoner")
                || m.contains("deepseek-r1") || m.contains("o1") || m.contains("o3") || m.contains("o4")
                || m.contains("gpt-5") || m.contains("claude-3-7") || m.contains("claude-sonnet-4")
                || m.contains("claude-opus-4");
    }

    public static boolean supportsExtraHigh(String model) {
        if (model == null) return false;
        String m = model.toLowerCase(Locale.US);
        return m.contains("gemini-4") || m.contains("antigravity") || m.contains("o3")
                || m.contains("o4") || m.contains("gpt-5") || m.contains("opus-4");
    }

    private static String normalizeEffort(String raw) {
        if (raw == null) return "low";
        String e = raw.trim().toLowerCase(Locale.US);
        if (e.equals("medium") || e.equals("high") || e.equals("xhigh") || e.equals("eh")) {
            return e.equals("eh") ? "xhigh" : e;
        }
        return "low";
    }

    public ChatReply chat(String apiKey, List<ChatTurn> history, int defaultTrackCount, String personalMemoryBlock)
            throws IOException, JSONException {

        if (!"openai".equals(providerMode) && (apiKey == null || apiKey.trim().isEmpty())) {
            throw new IllegalArgumentException("Gemini API key is missing.");
        }
        if (history == null || history.isEmpty()) {
            throw new IllegalArgumentException("Message cannot be empty.");
        }

        int safeCount = Math.max(5, Math.min(defaultTrackCount, 30));
        String todayDate = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());

        ChatTurn lastTurn = history.get(history.size() - 1);
        AskMorpheLyricsBridge.LyricsCardData groundedLyrics = null;
        String hiddenGroundingContext = "";

        if ("user".equals(lastTurn.role)) {
            if (isLyricsOrMeaningRequest(lastTurn.text)) {
                String[] songAndArtist = extractSongAndArtist(apiKey, history, lastTurn.text);
                if (!songAndArtist[0].isEmpty()) {
                    groundedLyrics = AskMorpheLyricsBridge.fetchVerifiedLyrics(songAndArtist[0], songAndArtist[1]);
                }
                if (groundedLyrics != null) {
                    String clippedLyrics = groundedLyrics.lyricsText.length() > 4000
                            ? groundedLyrics.lyricsText.substring(0, 4000) + "\n..."
                            : groundedLyrics.lyricsText;
                    hiddenGroundingContext = "Verified Lyrics from Morphe Provider (" + groundedLyrics.provider + ") "
                            + "for '" + groundedLyrics.title + "' by " + groundedLyrics.artist + ":\n"
                            + clippedLyrics;
                } else {
                    hiddenGroundingContext = "Morphe third-party lyrics providers did NOT find verified lyrics for '"
                            + songAndArtist[0] + "'. Do NOT invent or fabricate song lyrics. "
                            + "Politely inform the user that verified lyrics were not found on the enabled providers.";
                }
            } else if (shouldRunGrounding(lastTurn.text, history.size())) {
                String searchQuery = resolveSearchQuery(apiKey, history, lastTurn.text);
                hiddenGroundingContext = gatherParallelGrounding(apiKey, history, searchQuery, todayDate);
            }
        }

        String memorySection = (personalMemoryBlock == null || personalMemoryBlock.trim().isEmpty())
                ? ""
                : "\n[User Personal Memory — always apply these saved tastes, preferences, and facts:\n"
                + personalMemoryBlock.trim() + "\n]";

        String systemText = "You are Ask Morphe, an accurate and personalized AI music assistant inside YouTube Music. "
                + "Internal reference date (do not mention unless asked): " + todayDate + ". "
                + memorySection
                + "\nCRITICAL ACCURACY RULE: NEVER invent, guess, or hallucinate song titles, artists, or lyrics. "
                + "When asked about a specific movie, album, OST, or soundtrack, ONLY include real songs verified in the search/catalog context or that you are 100% certain belong to that exact movie/album. "
                + "\nLYRICS & MEANING RULE: When verified lyrics from Morphe's providers are supplied in the context, "
                + "do NOT repeat the entire lyrics inside assistantMessage (the UI renders a dedicated Lyrics Card below your message). "
                + "Instead, write a concise 1-2 sentence introduction in assistantMessage, and put a rich, clear overall meaning/story/emotional explanation of those verified lyrics in lyricsMeaning (matching the user's language, e.g. Sinhala or English). "
                + "Set showMeaningFirst=true if the user asked for the meaning/explanation/story, or false if they primarily asked for the lyrics. "
                + "\nTEXT-ONLY LIST RULE: If the user asks for ONLY a name list / text list (e.g. 'only name list', 'just names', 'list only', 'without playlist'), "
                + "set hasPlaylist=false, tracks=[], and put the clean numbered list of verified songs in assistantMessage. "
                + "\nPLAYLIST MODE: Otherwise, when creating or updating a playable playlist (default around " + safeCount + " songs unless asking for a specific movie/album or count), "
                + "set hasPlaylist=true and return the curated tracks. "
                + "\nPERSONAL MEMORY RULE: If the user tells you a preference, taste, favorite artist/language, exclusion rule, or notable note to remember, "
                + "summarize it in 1 short sentence in memoryToSave (otherwise empty string).";

        String jsonText = "openai".equals(providerMode)
                ? callOpenAiCompatible(apiKey, systemText, history, hiddenGroundingContext)
                : callGeminiNative(apiKey, systemText, history, hiddenGroundingContext);

        JSONObject parsed = new JSONObject(extractJsonObject(jsonText));
        String assistantMessage = parsed.optString("assistantMessage", "Here is what I found.");
        String memoryToSave = parsed.optString("memoryToSave", "").trim();
        String lyricsMeaning = parsed.optString("lyricsMeaning", "").trim();
        boolean showMeaningFirst = parsed.optBoolean("showMeaningFirst", false);
        boolean hasPlaylist = parsed.optBoolean("hasPlaylist", false);
        JSONArray tracksArr = parsed.optJSONArray("tracks");

        PlaylistPlan plan = null;
        if (hasPlaylist && tracksArr != null && tracksArr.length() > 0) {
            List<PlaylistPlan.TrackSuggestion> tracks = new ArrayList<>();
            for (int i = 0; i < tracksArr.length(); i++) {
                JSONObject item = tracksArr.optJSONObject(i);
                if (item == null) continue;
                String song = item.optString("title", "").trim();
                String artist = item.optString("artist", "").trim();
                String query = item.optString("searchQuery", song + " " + artist).trim();
                if (!song.isEmpty()) {
                    tracks.add(new PlaylistPlan.TrackSuggestion(song, artist, query, ""));
                }
            }
            if (!tracks.isEmpty()) {
                plan = new PlaylistPlan(
                        parsed.optString("playlistTitle", "Ask Music Mix"),
                        parsed.optString("playlistDescription", ""),
                        parsed.optString("accentColorHex", "#A855F7"),
                        tracks
                );
            }
        }

        AskMorpheLyricsBridge.LyricsCardData finalLyricsCard = null;
        if (groundedLyrics != null) {
            finalLyricsCard = new AskMorpheLyricsBridge.LyricsCardData(
                    groundedLyrics.title,
                    groundedLyrics.artist,
                    groundedLyrics.provider,
                    groundedLyrics.lyricsText,
                    lyricsMeaning,
                    groundedLyrics.videoId,
                    showMeaningFirst
            );
        }

        return new ChatReply(assistantMessage, plan, finalLyricsCard, jsonText, memoryToSave);
    }

    private static boolean isLyricsOrMeaningRequest(String prompt) {
        if (prompt == null) return false;
        String p = prompt.toLowerCase(Locale.US);
        if (p.contains("playlist") && !p.contains("lyric")) {
            return false;
        }
        String[] triggers = {
                "lyric", "lyrics", "meaning", "explain", "interpret", "story of",
                "story behind", "what does", "translate", "words of",
                "තේරුම", "අර්ථය", "පද", "වචන", "ලිරික්ස්", "සාරාංශය"
        };
        for (String t : triggers) {
            if (p.contains(t)) return true;
        }
        return false;
    }

    /**
     * Converts raw JSON model turns into clean readable text so open/small models
     * easily extract song/movie names on follow-up prompts like "ඒකෙ lyrics දෙන්න".
     */
    private static String toPlainContextTurn(ChatTurn turn) {
        String text = turn.text == null ? "" : turn.text.trim();
        if (!"model".equals(turn.role) || !text.startsWith("{")) {
            return text;
        }
        try {
            JSONObject obj = new JSONObject(extractJsonObject(text));
            StringBuilder sb = new StringBuilder();
            String msg = obj.optString("assistantMessage", "").trim();
            if (!msg.isEmpty()) sb.append(msg);
            JSONArray tracks = obj.optJSONArray("tracks");
            if (tracks != null && tracks.length() > 0) {
                sb.append(" [Tracks: ");
                for (int i = 0; i < Math.min(5, tracks.length()); i++) {
                    JSONObject t = tracks.optJSONObject(i);
                    if (t != null) {
                        if (i > 0) sb.append(", ");
                        sb.append(t.optString("title", "")).append(" by ").append(t.optString("artist", ""));
                    }
                }
                sb.append("]");
            }
            return sb.length() > 0 ? sb.toString() : text;
        } catch (Exception ignored) {
            return text;
        }
    }

    private String[] extractSongAndArtist(String apiKey, List<ChatTurn> history, String latestPrompt) {
        try {
            String sys = "Identify the exact song title and artist name the user wants lyrics or meaning for "
                    + "(resolving pronouns like 'that song' or 'ඒකෙ' from earlier chat turns). "
                    + "Respond ONLY with a valid JSON object: {\"title\": \"Song Title\", \"artist\": \"Artist Name\"}";

            String raw;
            if ("openai".equals(providerMode)) {
                JSONArray msgs = new JSONArray().put(new JSONObject().put("role", "system").put("content", sys));
                int start = Math.max(0, history.size() - 4);
                for (int i = start; i < history.size(); i++) {
                    ChatTurn t = history.get(i);
                    msgs.put(new JSONObject()
                            .put("role", "model".equals(t.role) ? "assistant" : "user")
                            .put("content", toPlainContextTurn(t)));
                }
                JSONObject req = new JSONObject()
                        .put("model", modelId)
                        .put("messages", msgs)
                        .put("response_format", new JSONObject().put("type", "json_object"));
                try {
                    raw = extractOpenAiText(new JSONObject(executeOpenAiPost(apiKey, req.toString()))).trim();
                } catch (IOException ex) {
                    req.remove("response_format");
                    raw = extractOpenAiText(new JSONObject(executeOpenAiPost(apiKey, req.toString()))).trim();
                }
            } else {
                JSONArray qContents = new JSONArray();
                int start = Math.max(0, history.size() - 4);
                for (int i = start; i < history.size(); i++) {
                    ChatTurn t = history.get(i);
                    qContents.put(new JSONObject()
                            .put("role", t.role)
                            .put("parts", new JSONArray().put(new JSONObject().put("text", toPlainContextTurn(t)))));
                }
                JSONObject req = new JSONObject();
                req.put("systemInstruction", new JSONObject().put("parts",
                        new JSONArray().put(new JSONObject().put("text", sys))));
                req.put("contents", qContents);
                req.put("generationConfig", new JSONObject().put("responseMimeType", "application/json"));
                raw = extractAllGeminiText(new JSONObject(executeGeminiPost(apiKey, req.toString()))).trim();
            }

            String jsonSlice = extractJsonObject(raw);
            if (jsonSlice.startsWith("{")) {
                JSONObject obj = new JSONObject(jsonSlice);
                String t = obj.optString("title", "").trim();
                String a = obj.optString("artist", "").trim();
                if (!t.isEmpty()) {
                    return new String[]{t, a};
                }
            }
            if (raw.contains("|")) {
                String[] parts = raw.split("\\|", 2);
                return new String[]{parts[0].trim(), parts[1].trim()};
            }
        } catch (Exception ignored) {
        }
        return new String[]{latestPrompt, ""};
    }

    public String summarizeMemory(String apiKey, List<String> memories) throws IOException, JSONException {
        if (memories == null || memories.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String m : memories) sb.append("- ").append(m).append("\n");

        String sys = "Summarize the user's music preferences and personal memory notes into 2-3 concise, clear sentences in plain text. Keep every important artist, language, genre, and exclusion rule.";
        String usr = "Saved notes:\n" + sb;

        if ("openai".equals(providerMode)) {
            JSONObject req = new JSONObject();
            req.put("model", modelId);
            req.put("messages", new JSONArray()
                    .put(new JSONObject().put("role", "system").put("content", sys))
                    .put(new JSONObject().put("role", "user").put("content", usr)));
            String body = executeOpenAiPost(apiKey, req.toString());
            return extractOpenAiText(new JSONObject(body)).trim();
        } else {
            JSONObject req = new JSONObject();
            req.put("systemInstruction", new JSONObject().put("parts",
                    new JSONArray().put(new JSONObject().put("text", sys))));
            req.put("contents", new JSONArray().put(new JSONObject()
                    .put("role", "user")
                    .put("parts", new JSONArray().put(new JSONObject().put("text", usr)))));
            String body = executeGeminiPost(apiKey, req.toString());
            return extractAllGeminiText(new JSONObject(body)).trim();
        }
    }

    public static List<String> fetchAvailableModels() throws IOException, JSONException {
        String mode = Settings.ASK_MUSIC_PROVIDER_MODE.get();
        List<String> recommended = new ArrayList<>();
        List<String> others = new ArrayList<>();

        if ("openai".equalsIgnoreCase(mode)) {
            String urlStr = AskMusicConfigPreference.toModelsUrl(Settings.ASK_MUSIC_OPENAI_BASE_URL.get());
            String key = Settings.ASK_MUSIC_OPENAI_API_KEY.get().trim();
            String extraHeaders = Settings.ASK_MUSIC_OPENAI_EXTRA_HEADERS.get().trim();

            HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
            try {
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(12_000);
                conn.setReadTimeout(12_000);
                if (!key.isEmpty()) conn.setRequestProperty("Authorization", "Bearer " + key);
                applyExtraHeaders(conn, extraHeaders);

                int status = conn.getResponseCode();
                String body = readStream(status >= 200 && status < 300 ? conn.getInputStream() : conn.getErrorStream());
                if (status < 200 || status >= 300) {
                    throw new IOException("Failed to fetch models (" + status + "): " + body);
                }

                JSONObject root = new JSONObject(body);
                JSONArray data = root.has("data") ? root.optJSONArray("data") : root.optJSONArray("models");
                if (data != null) {
                    for (int i = 0; i < data.length(); i++) {
                        JSONObject item = data.optJSONObject(i);
                        if (item == null) continue;
                        String id = item.optString("id", item.optString("name", "")).trim();
                        if (id.isEmpty()) continue;
                        if (isNoiseModel(id)) others.add(id);
                        else recommended.add(id);
                    }
                }
            } finally {
                conn.disconnect();
            }
        } else {
            String key = Settings.ASK_MUSIC_GEMINI_API_KEY.get().trim();
            if (key.isEmpty()) {
                throw new IllegalArgumentException("Set your Gemini API key first to fetch models.");
            }
            HttpURLConnection conn = (HttpURLConnection) new URL(
                    "https://generativelanguage.googleapis.com/v1beta/models?pageSize=100").openConnection();
            try {
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(12_000);
                conn.setReadTimeout(12_000);
                conn.setRequestProperty("x-goog-api-key", key);

                int status = conn.getResponseCode();
                String body = readStream(status >= 200 && status < 300 ? conn.getInputStream() : conn.getErrorStream());
                if (status < 200 || status >= 300) {
                    throw new IOException("Failed to fetch Gemini models (" + status + "): " + body);
                }

                JSONArray models = new JSONObject(body).optJSONArray("models");
                if (models != null) {
                    for (int i = 0; i < models.length(); i++) {
                        JSONObject item = models.optJSONObject(i);
                        if (item == null) continue;
                        JSONArray methods = item.optJSONArray("supportedGenerationMethods");
                        if (!containsString(methods, "generateContent")) continue;
                        String name = item.optString("name", "").trim();
                        if (name.isEmpty()) continue;
                        if (isNoiseModel(name)) others.add(name);
                        else recommended.add(name);
                    }
                }
            } finally {
                conn.disconnect();
            }
        }

        Collections.reverse(recommended);
        recommended.addAll(others);
        return recommended;
    }

    private static boolean isNoiseModel(String name) {
        String n = name.toLowerCase(Locale.US);
        return n.contains("tts") || n.contains("lyria") || n.contains("embedding")
                || n.contains("imagen") || n.contains("robotics")
                || n.contains("computer-use") || n.contains("aqa");
    }

    private static boolean containsString(@Nullable JSONArray arr, String target) {
        if (arr == null) return false;
        for (int i = 0; i < arr.length(); i++) {
            if (target.equals(arr.optString(i))) return true;
        }
        return false;
    }

    private String callGeminiNative(String apiKey, String systemText, List<ChatTurn> history,
                                    String hiddenGroundingContext) throws IOException, JSONException {
        JSONArray contents = new JSONArray();
        for (int i = 0; i < history.size(); i++) {
            ChatTurn turn = history.get(i);
            JSONArray parts = new JSONArray();
            if (turn.imageBase64 != null && !turn.imageBase64.isEmpty()) {
                parts.put(new JSONObject().put("inlineData", new JSONObject()
                        .put("mimeType", "image/jpeg")
                        .put("data", turn.imageBase64)));
            }

            String effectiveText = turn.text;
            if (i == history.size() - 1 && !hiddenGroundingContext.isEmpty()) {
                effectiveText = turn.text + "\n\n[Verified Live Context — use strictly and do NOT invent unverified tracks or lyrics:\n"
                        + hiddenGroundingContext + "\n]";
            }
            parts.put(new JSONObject().put("text", effectiveText));

            contents.put(new JSONObject().put("role", turn.role).put("parts", parts));
        }

        JSONObject genConfig = new JSONObject()
                .put("responseMimeType", "application/json")
                .put("responseSchema", buildChatSchema());

        applyGeminiThinkingConfig(genConfig);

        JSONObject root = new JSONObject();
        root.put("systemInstruction", new JSONObject().put("parts",
                new JSONArray().put(new JSONObject().put("text", systemText))));
        root.put("contents", contents);
        root.put("generationConfig", genConfig);

        String body = executeGeminiPost(apiKey.trim(), root.toString());
        return extractAllGeminiText(new JSONObject(body));
    }

    private void applyGeminiThinkingConfig(JSONObject genConfig) throws JSONException {
        if (!supportsThinking(modelId)) return;
        String m = modelId.toLowerCase(Locale.US);

        if (m.contains("gemini-2.5")) {
            int budget;
            switch (thinkingEffort) {
                case "medium": budget = 8192; break;
                case "high": budget = 16384; break;
                case "xhigh": budget = 24576; break;
                default: budget = 1024; break;
            }
            genConfig.put("thinkingConfig", new JSONObject().put("thinkingBudget", budget));
        } else {
            String level = thinkingEffort;
            if ("xhigh".equals(level) && !supportsExtraHigh(modelId)) {
                level = "high";
            }
            genConfig.put("thinkingConfig", new JSONObject().put("thinkingLevel", level));
        }
    }

    private String callOpenAiCompatible(String apiKey, String systemText, List<ChatTurn> history,
                                        String hiddenGroundingContext) throws IOException, JSONException {
        String jsonPrompt = systemText
                + "\n\nRespond ONLY with a valid JSON object matching this exact schema:\n"
                + "{\"assistantMessage\": string, \"memoryToSave\": string, \"lyricsMeaning\": string, "
                + "\"showMeaningFirst\": boolean, \"hasPlaylist\": boolean, "
                + "\"playlistTitle\": string, \"playlistDescription\": string, \"accentColorHex\": string, "
                + "\"tracks\": [{\"title\": string, \"artist\": string, \"searchQuery\": string}]}";

        JSONArray messages = new JSONArray();
        messages.put(new JSONObject().put("role", "system").put("content", jsonPrompt));

        for (int i = 0; i < history.size(); i++) {
            ChatTurn turn = history.get(i);
            String role = "model".equals(turn.role) ? "assistant" : "user";
            String effectiveText = turn.text;
            if (i == history.size() - 1 && !hiddenGroundingContext.isEmpty()) {
                effectiveText = turn.text + "\n\n[Verified Live Context — use strictly and do NOT invent unverified tracks or lyrics:\n"
                        + hiddenGroundingContext + "\n]";
            }

            if ("user".equals(role) && turn.imageBase64 != null && !turn.imageBase64.isEmpty()) {
                JSONArray contentParts = new JSONArray();
                contentParts.put(new JSONObject().put("type", "text").put("text", effectiveText));
                contentParts.put(new JSONObject().put("type", "image_url").put("image_url",
                        new JSONObject().put("url", "data:image/jpeg;base64," + turn.imageBase64)));
                messages.put(new JSONObject().put("role", role).put("content", contentParts));
            } else {
                messages.put(new JSONObject().put("role", role).put("content", effectiveText));
            }
        }

        JSONObject root = new JSONObject();
        root.put("model", modelId);
        root.put("messages", messages);
        root.put("response_format", new JSONObject().put("type", "json_object"));

        if (supportsThinking(modelId)) {
            String effort = ("xhigh".equals(thinkingEffort) && !supportsExtraHigh(modelId))
                    ? "high" : thinkingEffort;
            root.put("reasoning_effort", effort);
        }

        applyExtraBody(root, Settings.ASK_MUSIC_OPENAI_EXTRA_BODY.get().trim());

        try {
            String body = executeOpenAiPost(apiKey, root.toString());
            return extractOpenAiText(new JSONObject(body));
        } catch (IOException ex) {
            if (root.has("response_format") || root.has("reasoning_effort")) {
                root.remove("response_format");
                root.remove("reasoning_effort");
                String body = executeOpenAiPost(apiKey, root.toString());
                return extractOpenAiText(new JSONObject(body));
            }
            throw ex;
        }
    }

    private String resolveSearchQuery(String apiKey, List<ChatTurn> history, String rawLatest) {
        if (history.size() <= 1 && rawLatest.length() <= 45) {
            return rawLatest;
        }
        try {
            String sys = "Extract ONLY a concise 2-6 word music/movie/artist search query representing what the latest user message is asking about. Return plain words only.";
            if ("openai".equals(providerMode)) {
                JSONArray msgs = new JSONArray().put(new JSONObject().put("role", "system").put("content", sys));
                int start = Math.max(0, history.size() - 4);
                for (int i = start; i < history.size(); i++) {
                    ChatTurn t = history.get(i);
                    msgs.put(new JSONObject()
                            .put("role", "model".equals(t.role) ? "assistant" : "user")
                            .put("content", toPlainContextTurn(t)));
                }
                JSONObject req = new JSONObject().put("model", modelId).put("messages", msgs);
                String extracted = extractOpenAiText(new JSONObject(executeOpenAiPost(apiKey, req.toString()))).trim();
                if (!extracted.isEmpty() && extracted.length() < 80) return extracted;
            } else {
                JSONArray qContents = new JSONArray();
                int start = Math.max(0, history.size() - 4);
                for (int i = start; i < history.size(); i++) {
                    ChatTurn t = history.get(i);
                    qContents.put(new JSONObject()
                            .put("role", t.role)
                            .put("parts", new JSONArray().put(new JSONObject().put("text", toPlainContextTurn(t)))));
                }
                JSONObject req = new JSONObject();
                req.put("systemInstruction", new JSONObject().put("parts",
                        new JSONArray().put(new JSONObject().put("text", sys))));
                req.put("contents", qContents);
                String extracted = extractAllGeminiText(new JSONObject(executeGeminiPost(apiKey, req.toString()))).trim();
                if (!extracted.isEmpty() && extracted.length() < 80) return extracted;
            }
        } catch (Exception ignored) {
        }
        return rawLatest;
    }

    private String gatherParallelGrounding(String apiKey, List<ChatTurn> history, String searchQuery, String todayDate) {
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            Future<List<String>> itunesFuture = pool.submit(() ->
                    YouTubeMusicResolver.searchITunesCatalog(searchQuery, 20));
            Future<List<String>> ytmFuture = pool.submit(() ->
                    YouTubeMusicResolver.searchLiveCandidates(searchQuery, 15));
            Future<String> webFuture = pool.submit(() ->
                    "gemini".equals(providerMode)
                            ? runGoogleSearchGrounding(apiKey, history, searchQuery, todayDate)
                            : "");

            StringBuilder sb = new StringBuilder();
            try {
                String web = webFuture.get();
                if (web != null && !web.isEmpty()) {
                    sb.append("Google Web Search verified facts:\n").append(web).append("\n\n");
                }
            } catch (Exception ignored) {}

            try {
                List<String> itunes = itunesFuture.get();
                if (itunes != null && !itunes.isEmpty()) {
                    sb.append("Official Music Catalog (iTunes) results for '").append(searchQuery).append("':\n");
                    for (String s : itunes) sb.append("- ").append(s).append("\n");
                    sb.append("\n");
                }
            } catch (Exception ignored) {}

            try {
                List<String> ytm = ytmFuture.get();
                if (ytm != null && !ytm.isEmpty()) {
                    sb.append("Live YouTube Music results for '").append(searchQuery).append("':\n");
                    for (String s : ytm) sb.append("- ").append(s).append("\n");
                }
            } catch (Exception ignored) {}

            return sb.toString().trim();
        } finally {
            pool.shutdownNow();
        }
    }

    private String runGoogleSearchGrounding(String apiKey, List<ChatTurn> history, String searchQuery, String todayDate) {
        try {
            JSONArray searchContents = new JSONArray();
            int startIdx = Math.max(0, history.size() - 4);
            for (int i = startIdx; i < history.size(); i++) {
                ChatTurn t = history.get(i);
                String text = (i == history.size() - 1)
                        ? "Today is " + todayDate + ". Using Google Search, list ALL real verified songs and singers for: "
                        + searchQuery + " (User asked: " + t.text + "). Only list real songs."
                        : toPlainContextTurn(t);
                searchContents.put(new JSONObject()
                        .put("role", t.role)
                        .put("parts", new JSONArray().put(new JSONObject().put("text", text))));
            }

            JSONObject searchReq = new JSONObject();
            searchReq.put("contents", searchContents);
            searchReq.put("tools", new JSONArray().put(new JSONObject().put("google_search", new JSONObject())));

            String searchResp = executeGeminiPost(apiKey, searchReq.toString());
            return extractAllGeminiText(new JSONObject(searchResp)).trim();
        } catch (Exception ignored) {
            return "";
        }
    }

    private static boolean shouldRunGrounding(String prompt, int historySize) {
        if (prompt == null) return false;
        String p = prompt.trim().toLowerCase(Locale.US);
        if (p.equals("hi") || p.equals("hello") || p.equals("hey")) {
            return false;
        }
        return historySize > 1 || p.length() > 4;
    }

    private String executeGeminiPost(String apiKey, String jsonBody) throws IOException {
        String cleanModel = modelId.startsWith("models/") ? modelId.substring("models/".length()) : modelId;
        URL url = new URL(String.format(GEMINI_ENDPOINT_TEMPLATE, cleanModel));
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("x-goog-api-key", apiKey);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(jsonBody.getBytes(StandardCharsets.UTF_8));
            }

            int status = conn.getResponseCode();
            InputStream stream = (status >= 200 && status < 300) ? conn.getInputStream() : conn.getErrorStream();
            String body = readStream(stream);
            if (status < 200 || status >= 300) {
                throw new IOException("Gemini API error (" + status + "): " + body);
            }
            return body;
        } finally {
            conn.disconnect();
        }
    }

    private String executeOpenAiPost(String apiKey, String jsonBody) throws IOException {
        String baseUrl = Settings.ASK_MUSIC_OPENAI_BASE_URL.get().trim();
        if (baseUrl.isEmpty()) baseUrl = "https://api.openai.com/v1/chat/completions";

        HttpURLConnection conn = (HttpURLConnection) new URL(baseUrl).openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            if (apiKey != null && !apiKey.trim().isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
            }
            applyExtraHeaders(conn, Settings.ASK_MUSIC_OPENAI_EXTRA_HEADERS.get().trim());

            try (OutputStream os = conn.getOutputStream()) {
                os.write(jsonBody.getBytes(StandardCharsets.UTF_8));
            }

            int status = conn.getResponseCode();
            InputStream stream = (status >= 200 && status < 300) ? conn.getInputStream() : conn.getErrorStream();
            String body = readStream(stream);
            if (status < 200 || status >= 300) {
                throw new IOException("API error (" + status + "): " + body);
            }
            return body;
        } finally {
            conn.disconnect();
        }
    }

    private static void applyExtraHeaders(HttpURLConnection conn, String headersJson) {
        if (headersJson == null || headersJson.isEmpty()) return;
        try {
            JSONObject hdrs = new JSONObject(headersJson);
            Iterator<String> keys = hdrs.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                String v = hdrs.optString(k, "");
                if (!v.isEmpty()) conn.setRequestProperty(k, v);
            }
        } catch (Exception ignored) {}
    }

    private static void applyExtraBody(JSONObject root, String extraBodyJson) {
        if (extraBodyJson == null || extraBodyJson.isEmpty()) return;
        try {
            JSONObject extra = new JSONObject(extraBodyJson);
            Iterator<String> keys = extra.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                if ("model".equals(k) || "messages".equals(k)) continue;
                root.put(k, extra.get(k));
            }
        } catch (Exception ignored) {}
    }

    private static String extractAllGeminiText(JSONObject resp) throws JSONException {
        JSONArray candidates = resp.optJSONArray("candidates");
        if (candidates == null || candidates.length() == 0) return "";
        JSONObject content = candidates.getJSONObject(0).optJSONObject("content");
        if (content == null) return "";
        JSONArray parts = content.optJSONArray("parts");
        if (parts == null) return "";

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length(); i++) {
            JSONObject part = parts.optJSONObject(i);
            if (part != null && part.has("text")) {
                sb.append(part.getString("text"));
            }
        }
        return sb.toString();
    }

    private static String extractOpenAiText(JSONObject resp) throws JSONException {
        JSONArray choices = resp.optJSONArray("choices");
        if (choices == null || choices.length() == 0) return "";
        JSONObject msg = choices.getJSONObject(0).optJSONObject("message");
        if (msg == null) return "";
        return msg.optString("content", "");
    }

    private static String extractJsonObject(String raw) {
        if (raw == null) return "{}";
        String trimmed = raw.trim();
        int start = trimmed.indexOf('{');
        int end = trimmed.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return trimmed.substring(start, end + 1);
        }
        return trimmed;
    }

    private static JSONObject buildChatSchema() throws JSONException {
        JSONObject trackProps = new JSONObject()
                .put("title", new JSONObject().put("type", "STRING"))
                .put("artist", new JSONObject().put("type", "STRING"))
                .put("searchQuery", new JSONObject().put("type", "STRING"));

        JSONObject trackSchema = new JSONObject()
                .put("type", "OBJECT")
                .put("properties", trackProps)
                .put("required", new JSONArray().put("title").put("artist").put("searchQuery"));

        JSONObject props = new JSONObject()
                .put("assistantMessage", new JSONObject().put("type", "STRING"))
                .put("memoryToSave", new JSONObject().put("type", "STRING"))
                .put("lyricsMeaning", new JSONObject().put("type", "STRING"))
                .put("showMeaningFirst", new JSONObject().put("type", "BOOLEAN"))
                .put("hasPlaylist", new JSONObject().put("type", "BOOLEAN"))
                .put("playlistTitle", new JSONObject().put("type", "STRING"))
                .put("playlistDescription", new JSONObject().put("type", "STRING"))
                .put("accentColorHex", new JSONObject().put("type", "STRING"))
                .put("tracks", new JSONObject().put("type", "ARRAY").put("items", trackSchema));

        return new JSONObject()
                .put("type", "OBJECT")
                .put("properties", props)
                .put("required", new JSONArray()
                        .put("assistantMessage")
                        .put("memoryToSave")
                        .put("lyricsMeaning")
                        .put("showMeaningFirst")
                        .put("hasPlaylist")
                        .put("playlistTitle")
                        .put("playlistDescription")
                        .put("tracks"));
    }

    private static String readStream(InputStream stream) throws IOException {
        if (stream == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line);
            }
        }
        return sb.toString();
    }
}
