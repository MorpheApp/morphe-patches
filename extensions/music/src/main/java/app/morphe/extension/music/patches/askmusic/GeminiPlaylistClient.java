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

    private final String modelId;

    public GeminiPlaylistClient() {
        this(DEFAULT_MODEL);
    }

    public GeminiPlaylistClient(String modelId) {
        this.modelId = (modelId == null || modelId.trim().isEmpty()) ? DEFAULT_MODEL : modelId.trim();
    }

    public PlaylistPlan generatePlaylist(String apiKey, PlaylistRequest request)
            throws IOException, JSONException {

        String systemText = "You are Ask Music Studio, an expert music curator. "
                + "Create a cohesive playlist of exactly " + request.getTrackCount() + " real songs. "
                + "Mood progression rule: " + request.getMoodCurve().getInstruction() + ". "
                + "Energy level target: " + request.getEnergyLevel() + "/100. "
                + "Discovery target (0=mainstream classics, 100=deep cuts/hidden gems): " + request.getDiscoveryRatio() + "/100. "
                + (request.getAvoidRules().isEmpty() ? "" : "Strictly avoid: " + request.getAvoidRules() + ". ")
                + (request.getSeedTrack().isEmpty() ? "" : "Use this seed track as inspiration/starting point: " + request.getSeedTrack() + ". ")
                + "Include a short 1-sentence reason why each song fits the request, and a hex mood color.";

        String userText = request.getPrompt().isEmpty()
                ? "Build a playlist inspired by " + request.getSeedTrack()
                : request.getPrompt();

        String jsonText = callGemini(apiKey, systemText, userText, buildPlaylistSchema());
        return parsePlaylistJson(jsonText);
    }

    public PlaylistPlan replaceSingleTrack(
            String apiKey,
            PlaylistRequest originalRequest,
            PlaylistPlan currentPlan,
            int indexToReplace) throws IOException, JSONException {

        List<PlaylistPlan.TrackSuggestion> tracks = currentPlan.getTracks();
        if (indexToReplace < 0 || indexToReplace >= tracks.size()) {
            throw new IllegalArgumentException("Invalid track index: " + indexToReplace);
        }

        StringBuilder existingList = new StringBuilder();
        for (PlaylistPlan.TrackSuggestion t : tracks) {
            existingList.append("- ").append(t.getTitle()).append(" by ").append(t.getArtist()).append("\n");
        }

        PlaylistPlan.TrackSuggestion target = tracks.get(indexToReplace);
        String systemText = "You are Ask Music Studio. Suggest ONE replacement track for slot #" + (indexToReplace + 1)
                + " in the playlist '" + currentPlan.getTitle() + "'. "
                + "Do NOT repeat any song already in the playlist. "
                + (originalRequest.getAvoidRules().isEmpty() ? "" : "Strictly avoid: " + originalRequest.getAvoidRules() + ".");

        String userText = "Original request: " + originalRequest.getPrompt()
                + "\nReplacing: " + target.getTitle() + " - " + target.getArtist()
                + "\nExisting tracks (do not repeat):\n" + existingList;

        String jsonText = callGemini(apiKey, systemText, userText, buildSingleTrackSchema());
        JSONObject item = new JSONObject(jsonText);
        return currentPlan.withReplacedTrack(indexToReplace, parseTrack(item));
    }

    public PlaylistPlan remixUnlockedTracks(
            String apiKey,
            PlaylistRequest originalRequest,
            PlaylistPlan currentPlan) throws IOException, JSONException {

        List<PlaylistPlan.TrackSuggestion> currentTracks = currentPlan.getTracks();
        int unlockedCount = 0;
        StringBuilder lockedNames = new StringBuilder();
        for (PlaylistPlan.TrackSuggestion t : currentTracks) {
            if (t.isLocked()) {
                lockedNames.append("- ").append(t.getTitle()).append(" by ").append(t.getArtist()).append("\n");
            } else {
                unlockedCount++;
            }
        }
        if (unlockedCount == 0) {
            return currentPlan;
        }

        String systemText = "You are Ask Music Studio. Generate exactly " + unlockedCount
                + " fresh replacement songs that match the vibe of '" + currentPlan.getTitle() + "' "
                + "and complement the locked songs. Do NOT repeat any locked song.";

        String userText = "Original prompt: " + originalRequest.getPrompt()
                + "\nLocked songs to keep:\n" + lockedNames;

        String jsonText = callGemini(apiKey, systemText, userText, buildTrackListOnlySchema());
        JSONObject obj = new JSONObject(jsonText);
        JSONArray newArray = obj.getJSONArray("tracks");

        List<PlaylistPlan.TrackSuggestion> merged = new ArrayList<>();
        int newIdx = 0;
        for (PlaylistPlan.TrackSuggestion t : currentTracks) {
            if (t.isLocked()) {
                merged.add(t);
            } else if (newIdx < newArray.length()) {
                merged.add(parseTrack(newArray.getJSONObject(newIdx++)));
            }
        }
        return new PlaylistPlan(currentPlan.getTitle(), currentPlan.getDescription(),
                currentPlan.getAccentColorHex(), merged);
    }

    private String callGemini(String apiKey, String systemText, String userText, JSONObject schema)
            throws IOException, JSONException {

        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new IllegalArgumentException("Gemini API key is missing. Set it in Morphe Ask Music settings.");
        }

        URL url = new URL(String.format(ENDPOINT_TEMPLATE, modelId));
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();

        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("x-goog-api-key", apiKey.trim());

            JSONObject root = new JSONObject();
            root.put("systemInstruction", new JSONObject().put("parts",
                    new JSONArray().put(new JSONObject().put("text", systemText))));
            root.put("contents", new JSONArray().put(new JSONObject()
                    .put("role", "user")
                    .put("parts", new JSONArray().put(new JSONObject().put("text", userText)))));
            root.put("generationConfig", new JSONObject()
                    .put("responseMimeType", "application/json")
                    .put("responseSchema", schema));

            try (OutputStream os = conn.getOutputStream()) {
                os.write(root.toString().getBytes(StandardCharsets.UTF_8));
            }

            int status = conn.getResponseCode();
            InputStream stream = (status >= 200 && status < 300) ? conn.getInputStream() : conn.getErrorStream();
            String body = readStream(stream);
            if (status < 200 || status >= 300) {
                throw new IOException("Gemini API error (" + status + "): " + body);
            }

            JSONObject responseJson = new JSONObject(body);
            return responseJson.getJSONArray("candidates")
                    .getJSONObject(0)
                    .getJSONObject("content")
                    .getJSONArray("parts")
                    .getJSONObject(0)
                    .getString("text");
        } finally {
            conn.disconnect();
        }
    }

    private static JSONObject buildSingleTrackSchema() throws JSONException {
        JSONObject props = new JSONObject()
                .put("title", new JSONObject().put("type", "STRING"))
                .put("artist", new JSONObject().put("type", "STRING"))
                .put("searchQuery", new JSONObject().put("type", "STRING"))
                .put("reason", new JSONObject().put("type", "STRING"));

        return new JSONObject()
                .put("type", "OBJECT")
                .put("properties", props)
                .put("required", new JSONArray().put("title").put("artist").put("searchQuery").put("reason"));
    }

    private static JSONObject buildTrackListOnlySchema() throws JSONException {
        return new JSONObject()
                .put("type", "OBJECT")
                .put("properties", new JSONObject().put("tracks",
                        new JSONObject().put("type", "ARRAY").put("items", buildSingleTrackSchema())))
                .put("required", new JSONArray().put("tracks"));
    }

    private static JSONObject buildPlaylistSchema() throws JSONException {
        JSONObject props = new JSONObject()
                .put("title", new JSONObject().put("type", "STRING"))
                .put("description", new JSONObject().put("type", "STRING"))
                .put("accentColorHex", new JSONObject().put("type", "STRING"))
                .put("tracks", new JSONObject().put("type", "ARRAY").put("items", buildSingleTrackSchema()));

        return new JSONObject()
                .put("type", "OBJECT")
                .put("properties", props)
                .put("required", new JSONArray().put("title").put("description").put("accentColorHex").put("tracks"));
    }

    private static PlaylistPlan parsePlaylistJson(String jsonText) throws JSONException, IOException {
        JSONObject planJson = new JSONObject(jsonText);
        String title = planJson.optString("title", "Ask Music Mix");
        String description = planJson.optString("description", "");
        String accent = planJson.optString("accentColorHex", "#6D28D9");
        JSONArray arr = planJson.getJSONArray("tracks");

        List<PlaylistPlan.TrackSuggestion> tracks = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            tracks.add(parseTrack(arr.getJSONObject(i)));
        }
        if (tracks.isEmpty()) {
            throw new IOException("Gemini returned 0 tracks.");
        }
        return new PlaylistPlan(title, description, accent, tracks);
    }

    private static PlaylistPlan.TrackSuggestion parseTrack(JSONObject item) {
        String song = item.optString("title", "").trim();
        String artist = item.optString("artist", "").trim();
        String query = item.optString("searchQuery", song + " " + artist).trim();
        String reason = item.optString("reason", "").trim();
        return new PlaylistPlan.TrackSuggestion(song, artist, query, reason);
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
