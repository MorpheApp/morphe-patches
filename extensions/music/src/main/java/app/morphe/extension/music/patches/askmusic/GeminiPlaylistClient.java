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
import java.util.Date;
import java.util.List;
import java.util.Locale;

public final class GeminiPlaylistClient {

    public static final String DEFAULT_MODEL = "gemini-3.5-flash-lite";
    private static final String ENDPOINT_TEMPLATE =
            "https://generativelanguage.googleapis.com/v1beta/models/%s:generateContent";
    private static final int TIMEOUT_MS = 30_000;

    public static final class ChatTurn {
        public final String role;
        public final String text;
        @Nullable
        public final String imageBase64;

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
        public final PlaylistPlan playlistPlan;
        public final String rawModelJson;

        public ChatReply(String assistantMessage, PlaylistPlan playlistPlan, String rawModelJson) {
            this.assistantMessage = assistantMessage;
            this.playlistPlan = playlistPlan;
            this.rawModelJson = rawModelJson;
        }
    }

    private final String modelId;

    public GeminiPlaylistClient() {
        this(DEFAULT_MODEL);
    }

    public GeminiPlaylistClient(String modelId) {
        this.modelId = (modelId == null || modelId.trim().isEmpty()) ? DEFAULT_MODEL : modelId.trim();
    }

    public ChatReply chat(String apiKey, List<ChatTurn> history, int defaultTrackCount)
            throws IOException, JSONException {

        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new IllegalArgumentException("Gemini API key is missing.");
        }
        if (history == null || history.isEmpty()) {
            throw new IllegalArgumentException("Message cannot be empty.");
        }

        int safeCount = Math.max(5, Math.min(defaultTrackCount, 30));
        String todayDate = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());

        // Conversation-aware silent grounding for factual accuracy & latest music
        ChatTurn lastTurn = history.get(history.size() - 1);
        String hiddenGroundingContext = "";
        if ("user".equals(lastTurn.role) && shouldRunGrounding(lastTurn.text, history.size())) {
            hiddenGroundingContext = gatherSilentGrounding(apiKey.trim(), history, lastTurn.text, todayDate);
        }

        String systemText = "You are Ask Music, an accurate AI music assistant inside YouTube Music. "
                + "Internal reference date (do not mention unless asked): " + todayDate + ". "
                + "CRITICAL ACCURACY RULE: NEVER invent, guess, or hallucinate song titles or artists. "
                + "When asked about a specific movie, album, OST, or soundtrack, ONLY include real songs verified in the search results or that you are 100% certain belong to that exact movie/album. "
                + "If verified search results list more songs from that movie/album, include ALL verified songs accurately. "
                + "TEXT-ONLY LIST RULE: If the user explicitly asks for ONLY a name list / text list (e.g. 'only name list', 'just names', 'list only', 'without playlist'), "
                + "set hasPlaylist=false, tracks=[], and put the complete numbered list of verified song names and artists inside assistantMessage. "
                + "PLAYLIST MODE: Otherwise, when creating or refining a playable playlist (default around " + safeCount + " songs unless asking for a specific movie/album or count), "
                + "set hasPlaylist=true and return the curated tracks. Keep assistantMessage concise and natural.";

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
                effectiveText = turn.text + "\n\n[Verified Background Search Facts — follow strictly and do NOT invent unverified songs:\n"
                        + hiddenGroundingContext + "\n]";
            }
            parts.put(new JSONObject().put("text", effectiveText));

            contents.put(new JSONObject()
                    .put("role", turn.role)
                    .put("parts", parts));
        }

        JSONObject root = new JSONObject();
        root.put("systemInstruction", new JSONObject().put("parts",
                new JSONArray().put(new JSONObject().put("text", systemText))));
        root.put("contents", contents);
        root.put("generationConfig", new JSONObject()
                .put("responseMimeType", "application/json")
                .put("responseSchema", buildChatSchema()));

        String body = executePost(apiKey.trim(), root.toString());
        JSONObject resp = new JSONObject(body);
        String jsonText = extractAllCandidateText(resp);

        JSONObject parsed = new JSONObject(jsonText);
        String assistantMessage = parsed.optString("assistantMessage", "Here is what I found.");
        boolean hasPlaylist = parsed.optBoolean("hasPlaylist", false);
        JSONArray tracksArr = parsed.optJSONArray("tracks");

        PlaylistPlan plan = null;
        if (hasPlaylist && tracksArr != null && tracksArr.length() > 0) {
            List<PlaylistPlan.TrackSuggestion> tracks = new ArrayList<>();
            for (int i = 0; i < tracksArr.length(); i++) {
                JSONObject item = tracksArr.getJSONObject(i);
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

        return new ChatReply(assistantMessage, plan, jsonText);
    }

    /**
     * Runs conversation-aware Google Search Grounding first (so follow-ups like "that movie" resolve properly),
     * and falls back to live YouTube Music catalog search if Google Search is unavailable.
     */
    private String gatherSilentGrounding(String apiKey, List<ChatTurn> history, String latestPrompt, String todayDate) {
        StringBuilder context = new StringBuilder();

        // 1. Free Google Search Grounding with recent conversation context
        try {
            JSONArray searchContents = new JSONArray();
            int startIdx = Math.max(0, history.size() - 4);
            for (int i = startIdx; i < history.size(); i++) {
                ChatTurn t = history.get(i);
                String text = t.text;
                if (i == history.size() - 1) {
                    text = "Today is " + todayDate + ". Using Google Search, verify and list ALL real song titles and artists "
                            + "for this request (especially if it refers to a movie, album, soundtrack, or recent releases mentioned earlier). "
                            + "Do not guess or make up any song: " + t.text;
                }
                searchContents.put(new JSONObject()
                        .put("role", t.role)
                        .put("parts", new JSONArray().put(new JSONObject().put("text", text))));
            }

            JSONObject searchReq = new JSONObject();
            searchReq.put("contents", searchContents);
            searchReq.put("tools", new JSONArray().put(new JSONObject().put("google_search", new JSONObject())));

            String searchResp = executePost(apiKey, searchReq.toString());
            String searchSummary = extractAllCandidateText(new JSONObject(searchResp));
            if (!searchSummary.isEmpty()) {
                context.append("Verified Web Search results:\n").append(searchSummary);
            }
        } catch (Exception ignored) {
            // Silent fallback below
        }

        // 2. Fallback / supplement with Live YouTube Music search if Google Search returned nothing
        if (context.length() == 0 && !isPronounFollowUp(latestPrompt)) {
            List<String> ytLive = YouTubeMusicResolver.searchLiveCandidates(latestPrompt, 15);
            if (!ytLive.isEmpty()) {
                context.append("Live YouTube Music songs:\n");
                for (String s : ytLive) {
                    context.append("- ").append(s).append("\n");
                }
            }
        }

        return context.toString().trim();
    }

    private static boolean shouldRunGrounding(String prompt, int historySize) {
        if (prompt == null) return false;
        String p = prompt.trim().toLowerCase(Locale.US);
        if (p.equals("hi") || p.equals("hello") || p.equals("hey")) {
            return false;
        }
        // Always ground follow-up turns and factual/music/movie/latest queries
        return historySize > 1 || p.length() > 4;
    }

    private static boolean isPronounFollowUp(String prompt) {
        String p = prompt.toLowerCase(Locale.US);
        return p.contains("that movie") || p.contains("this movie")
                || p.contains("that album") || p.contains("those songs");
    }

    private String executePost(String apiKey, String jsonBody) throws IOException {
        URL url = new URL(String.format(ENDPOINT_TEMPLATE, modelId));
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

    private static String extractAllCandidateText(JSONObject resp) throws JSONException {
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
