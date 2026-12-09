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
    private static final int TIMEOUT_MS = 28_000;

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

        // Invisible background grounding for recent/latest/trending music requests
        ChatTurn lastTurn = history.get(history.size() - 1);
        String hiddenGroundingContext = "";
        if ("user".equals(lastTurn.role) && needsFreshMusicGrounding(lastTurn.text)) {
            hiddenGroundingContext = gatherSilentGrounding(apiKey.trim(), lastTurn.text, todayDate);
        }

        String systemText = "You are Ask Music, an intelligent AI music assistant inside YouTube Music. "
                + "Internal reference date (do not mention unless asked): " + todayDate + ". "
                + "You chat naturally with the user to create and refine playlists, and you can also analyze uploaded images "
                + "(such as playlist screenshots, album art, mood photos, or handwritten tracklists) to curate matching playlists. "
                + "When the user asks for a playlist, vibe, mood, artist mix, image-based playlist, or asks to modify/add/remove/replace songs, "
                + "set hasPlaylist=true and return a complete updated playlist (default around " + safeCount + " songs unless specified). "
                + "In assistantMessage, write a warm, concise 1-2 sentence reply mentioning the playlist name and a few highlight tracks. "
                + "If live grounded track candidates are provided in the context, prioritize those real up-to-date tracks when matching the user's request. "
                + "If the user is just greeting or asking a general music question without wanting a playlist yet, set hasPlaylist=false and tracks=[].";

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
                effectiveText = turn.text + "\n\n[Background Up-to-Date Music Context — use silently if helpful:\n"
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
        String assistantMessage = parsed.optString("assistantMessage", "Here is your playlist.");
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
     * Silently combines free Gemini Google Search Grounding + live YouTube Music catalog search
     * with automatic silent fallback so older models or quota limits never break the chat.
     */
    private String gatherSilentGrounding(String apiKey, String userPrompt, String todayDate) {
        StringBuilder context = new StringBuilder();

        // 1. Live YouTube Music catalog search (100% free & works on all models)
        List<String> ytLive = YouTubeMusicResolver.searchLiveCandidates(userPrompt, 18);
        if (!ytLive.isEmpty()) {
            context.append("Live YouTube Music songs:\n");
            for (String s : ytLive) {
                context.append("- ").append(s).append("\n");
            }
        }

        // 2. Free Gemini Google Search Grounding (silent fallback if unavailable on model/quota)
        try {
            JSONObject searchReq = new JSONObject();
            searchReq.put("contents", new JSONArray().put(new JSONObject()
                    .put("role", "user")
                    .put("parts", new JSONArray().put(new JSONObject().put("text",
                            "Today is " + todayDate + ". List real current song titles and artists for: " + userPrompt)))));
            searchReq.put("tools", new JSONArray().put(new JSONObject().put("google_search", new JSONObject())));

            String searchResp = executePost(apiKey, searchReq.toString());
            String searchSummary = extractAllCandidateText(new JSONObject(searchResp));
            if (!searchSummary.isEmpty()) {
                context.append("\nWeb Search findings:\n").append(searchSummary);
            }
        } catch (Exception ignored) {
            // Silent fallback to YouTube Music live search + model knowledge
        }

        return context.toString().trim();
    }

    private static boolean needsFreshMusicGrounding(String prompt) {
        if (prompt == null) return false;
        String p = prompt.toLowerCase(Locale.US);
        String[] triggers = {
                "new", "latest", "recent", "trending", "viral", "chart", "top ",
                "today", "now", "this year", "this month", "this week", "current",
                "2025", "2026", "2027", "2028", "hit", "fresh", "sinhala", "hindi", "tamil"
        };
        for (String t : triggers) {
            if (p.contains(t)) return true;
        }
        return false;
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
