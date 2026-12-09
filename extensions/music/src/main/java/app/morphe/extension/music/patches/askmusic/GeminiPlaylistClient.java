package app.morphe.extension.music.patches.askmusic;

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
import java.util.ArrayList;
import java.util.List;

public final class GeminiPlaylistClient {

    public static final String DEFAULT_MODEL = "gemini-3.5-flash-lite";
    private static final String ENDPOINT_TEMPLATE =
            "https://generativelanguage.googleapis.com/v1beta/models/%s:generateContent";
    private static final int TIMEOUT_MS = 25_000;

    public static final class ChatTurn {
        public final String role;
        public final String rawText;

        public ChatTurn(String role, String rawText) {
            this.role = role;
            this.rawText = rawText;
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

        int safeCount = Math.max(5, Math.min(defaultTrackCount, 30));

        String systemText = "You are Ask Music, a friendly and knowledgeable AI music assistant inside YouTube Music. "
                + "You chat naturally with the user to create and refine playlists. "
                + "When the user asks for a playlist, vibe, mood, artist mix, or asks to modify/add/remove/replace songs from the previous playlist, "
                + "set hasPlaylist=true and return a complete updated playlist (default around " + safeCount + " songs unless the user specifies another count). "
                + "In assistantMessage, write a warm, concise 1-2 sentence reply mentioning the playlist name and a few highlight tracks. "
                + "If the user is just greeting or asking a general question without wanting a playlist yet, set hasPlaylist=false and tracks=[]. "
                + "Always choose real, accurate song titles and artist names.";

        JSONArray contents = new JSONArray();
        for (ChatTurn turn : history) {
            contents.put(new JSONObject()
                    .put("role", turn.role)
                    .put("parts", new JSONArray().put(new JSONObject().put("text", turn.rawText))));
        }

        JSONObject root = new JSONObject();
        root.put("systemInstruction", new JSONObject().put("parts",
                new JSONArray().put(new JSONObject().put("text", systemText))));
        root.put("contents", contents);
        root.put("generationConfig", new JSONObject()
                .put("responseMimeType", "application/json")
                .put("responseSchema", buildChatSchema()));

        URL url = new URL(String.format(ENDPOINT_TEMPLATE, modelId));
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("x-goog-api-key", apiKey.trim());

            try (OutputStream os = conn.getOutputStream()) {
                os.write(root.toString().getBytes(StandardCharsets.UTF_8));
            }

            int status = conn.getResponseCode();
            InputStream stream = (status >= 200 && status < 300) ? conn.getInputStream() : conn.getErrorStream();
            String body = readStream(stream);
            if (status < 200 || status >= 300) {
                throw new IOException("Gemini API error (" + status + "): " + body);
            }

            JSONObject resp = new JSONObject(body);
            String jsonText = resp.getJSONArray("candidates")
                    .getJSONObject(0)
                    .getJSONObject("content")
                    .getJSONArray("parts")
                    .getJSONObject(0)
                    .getString("text");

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
                            parsed.optString("accentColorHex", "#FF0033"),
                            tracks
                    );
                }
            }

            return new ChatReply(assistantMessage, plan, jsonText);
        } finally {
            conn.disconnect();
        }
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
