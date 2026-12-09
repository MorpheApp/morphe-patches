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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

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
        public final String memoryToSave;

        public ChatReply(String assistantMessage, PlaylistPlan playlistPlan,
                         String rawModelJson, String memoryToSave) {
            this.assistantMessage = assistantMessage;
            this.playlistPlan = playlistPlan;
            this.rawModelJson = rawModelJson;
            this.memoryToSave = memoryToSave == null ? "" : memoryToSave.trim();
        }
    }

    private final String modelId;

    public GeminiPlaylistClient() {
        this(DEFAULT_MODEL);
    }

    public GeminiPlaylistClient(String modelId) {
        this.modelId = (modelId == null || modelId.trim().isEmpty()) ? DEFAULT_MODEL : modelId.trim();
    }

    public ChatReply chat(String apiKey, List<ChatTurn> history, int defaultTrackCount, String personalMemoryBlock)
            throws IOException, JSONException {

        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new IllegalArgumentException("Gemini API key is missing.");
        }
        if (history == null || history.isEmpty()) {
            throw new IllegalArgumentException("Message cannot be empty.");
        }

        int safeCount = Math.max(5, Math.min(defaultTrackCount, 30));
        String todayDate = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());

        ChatTurn lastTurn = history.get(history.size() - 1);
        String hiddenGroundingContext = "";
        if ("user".equals(lastTurn.role) && shouldRunGrounding(lastTurn.text, history.size())) {
            String searchQuery = resolveSearchQuery(apiKey.trim(), history, lastTurn.text);
            hiddenGroundingContext = gatherParallelGrounding(apiKey.trim(), history, searchQuery, todayDate);
        }

        String memorySection = (personalMemoryBlock == null || personalMemoryBlock.trim().isEmpty())
                ? ""
                : "\n[User Personal Memory — always apply these saved tastes, preferences, and facts:\n"
                + personalMemoryBlock.trim() + "\n]";

        String systemText = "You are Ask Music, an accurate and personalized AI music assistant inside YouTube Music. "
                + "Internal reference date (do not mention unless asked): " + todayDate + ". "
                + memorySection
                + "\nCRITICAL ACCURACY RULE: NEVER invent, guess, or hallucinate song titles or artists. "
                + "When asked about a specific movie, album, OST, or soundtrack, ONLY include real songs verified in the search/catalog context or that you are 100% certain belong to that exact movie/album. "
                + "If verified catalog/search results list songs from that movie/album, include ALL verified matching songs accurately. "
                + "\nTEXT-ONLY LIST RULE: If the user asks for ONLY a name list / text list (e.g. 'only name list', 'just names', 'list only', 'without playlist'), "
                + "set hasPlaylist=false, tracks=[], and put the clean numbered list of verified songs in assistantMessage. "
                + "\nPLAYLIST MODE: Otherwise, when creating or updating a playable playlist (default around " + safeCount + " songs unless asking for a specific movie/album or count), "
                + "set hasPlaylist=true and return the curated tracks. "
                + "\nPERSONAL MEMORY RULE: If the user tells you a preference, taste, favorite artist/language, exclusion rule, or factual note to remember "
                + "(e.g. 'remember...', 'I love...', 'no remixes', or a notable topic they searched), summarize it in 1 short sentence in memoryToSave (otherwise leave memoryToSave empty string).";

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
                effectiveText = turn.text + "\n\n[Verified Live Catalog & Search Facts — use strictly and do NOT invent unverified songs:\n"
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
        String memoryToSave = parsed.optString("memoryToSave", "").trim();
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

        return new ChatReply(assistantMessage, plan, jsonText, memoryToSave);
    }

    private String resolveSearchQuery(String apiKey, List<ChatTurn> history, String rawLatest) {
        if (history.size() <= 1 && rawLatest.length() <= 45) {
            return rawLatest;
        }
        try {
            JSONArray qContents = new JSONArray();
            int start = Math.max(0, history.size() - 4);
            for (int i = start; i < history.size(); i++) {
                ChatTurn t = history.get(i);
                qContents.put(new JSONObject()
                        .put("role", t.role)
                        .put("parts", new JSONArray().put(new JSONObject().put("text", t.text))));
            }
            JSONObject req = new JSONObject();
            req.put("systemInstruction", new JSONObject().put("parts", new JSONArray().put(
                    new JSONObject().put("text",
                            "Extract ONLY a concise 2-6 word music/movie/artist search query representing what the latest user message is asking about (resolving pronouns like 'that movie' from earlier messages). Return plain words only, no punctuation or explanation."))));
            req.put("contents", qContents);

            String resp = executePost(apiKey, req.toString());
            String extracted = extractAllCandidateText(new JSONObject(resp)).trim();
            if (!extracted.isEmpty() && extracted.length() < 80) {
                return extracted;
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
                    runGoogleSearchGrounding(apiKey, history, searchQuery, todayDate));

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
                        : t.text;
                searchContents.put(new JSONObject()
                        .put("role", t.role)
                        .put("parts", new JSONArray().put(new JSONObject().put("text", text))));
            }

            JSONObject searchReq = new JSONObject();
            searchReq.put("contents", searchContents);
            searchReq.put("tools", new JSONArray().put(new JSONObject().put("google_search", new JSONObject())));

            String searchResp = executePost(apiKey, searchReq.toString());
            return extractAllCandidateText(new JSONObject(searchResp)).trim();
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
                .put("memoryToSave", new JSONObject().put("type", "STRING")
                        .put("description", "Short 1-sentence preference or music fact to remember long-term, or empty string if none"))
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
