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
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.settings.preference.AskMusicConfigPreference;
import app.morphe.extension.shared.requests.Requester;

public final class GeminiPlaylistClient {

    public static final String DEFAULT_MODEL = "gemini-3.5-flash-lite";
    private static final String GEMINI_ENDPOINT_TEMPLATE =
            "https://generativelanguage.googleapis.com/v1beta/models/%s:generateContent";
    private static final int CONNECT_TIMEOUT_MS = 20_000;
    private static final int MAX_CONTEXT_TURNS = 8;

    private static volatile boolean searchGroundingBlockedOnFreeTier = false;

    private static final String[] RANDOM_VIBE_SEEDS = {
            "soulful late-night acoustic ballad",
            "upbeat retro 90s nostalgia",
            "dreamy synth-pop & midnight drive",
            "energetic modern Bollywood & indie fusion",
            "fresh Sri Lankan acoustic / indie track",
            "feel-good sunny weekend pop",
            "deep emotional piano & vocal gem",
            "chill lo-fi jazz & R&B groove",
            "iconic movie soundtrack masterpiece",
            "trending global viral hit"
    };

    private static final class HttpStatusException extends IOException {
        final int statusCode;

        HttpStatusException(int statusCode, String message) {
            super(message);
            this.statusCode = statusCode;
        }
    }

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

    public static final class ClarifyQuestion {
        public final String question;
        public final List<String> options;

        public ClarifyQuestion(String question, List<String> options) {
            this.question = question;
            this.options = options;
        }
    }

    public static final class ChatReply {
        public final String assistantMessage;
        @Nullable public final PlaylistPlan playlistPlan;
        @Nullable public final PlaylistPlan.TrackSuggestion singleTrack;
        @Nullable public final AskMorpheLyricsBridge.LyricsCardData lyricsCard;
        public final List<ClarifyQuestion> clarifyQuestions;
        public final String rawModelJson;
        public final String memoryToSave;

        public ChatReply(String assistantMessage,
                         @Nullable PlaylistPlan playlistPlan,
                         @Nullable PlaylistPlan.TrackSuggestion singleTrack,
                         @Nullable AskMorpheLyricsBridge.LyricsCardData lyricsCard,
                         List<ClarifyQuestion> clarifyQuestions,
                         String rawModelJson,
                         String memoryToSave) {
            this.assistantMessage = assistantMessage;
            this.playlistPlan = playlistPlan;
            this.singleTrack = singleTrack;
            this.lyricsCard = lyricsCard;
            this.clarifyQuestions = clarifyQuestions == null ? Collections.emptyList() : clarifyQuestions;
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

    private int getReadTimeoutMs() {
        switch (thinkingEffort) {
            case "medium": return 120_000;
            case "high": return 180_000;
            case "xhigh": return 240_000;
            default: return 75_000;
        }
    }

    public ChatReply chat(String apiKey, List<ChatTurn> fullHistory, int defaultTrackCount, String personalMemoryBlock)
            throws IOException, JSONException {

        if (!"openai".equals(providerMode) && (apiKey == null || apiKey.trim().isEmpty())) {
            throw new IllegalArgumentException("Gemini API key is missing.");
        }
        if (fullHistory == null || fullHistory.isEmpty()) {
            throw new IllegalArgumentException("Message cannot be empty.");
        }

        int startWindow = Math.max(0, fullHistory.size() - MAX_CONTEXT_TURNS);
        List<ChatTurn> history = fullHistory.subList(startWindow, fullHistory.size());

        int safeCount = Math.max(5, Math.min(defaultTrackCount, 30));
        Date now = new Date();
        String todayDate = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(now);
        String timeContext = describeLocalTime(now);

        ChatTurn lastTurn = history.get(history.size() - 1);
        AskMorpheLyricsBridge.LyricsCardData groundedLyrics = null;
        String hiddenGroundingContext = "";

        if ("user".equals(lastTurn.role)) {
            if (isGreeting(lastTurn.text)) {
                String randomVibe = RANDOM_VIBE_SEEDS[new Random().nextInt(RANDOM_VIBE_SEEDS.length)];
                hiddenGroundingContext = "Random vibe seed: " + randomVibe;
            } else if (isIdentifySongFromLyrics(lastTurn.text)) {
                hiddenGroundingContext = gatherLyricSnippetMatches(lastTurn.text);
            } else if (isLyricsOrMeaningRequest(lastTurn.text)) {
                String[] songAndArtist = extractSongAndArtist(apiKey, history, lastTurn.text);
                if (!songAndArtist[0].isEmpty()) {
                    groundedLyrics = AskMorpheLyricsBridge.fetchVerifiedLyrics(songAndArtist[0], songAndArtist[1]);
                }
                if (groundedLyrics != null) {
                    String clippedLyrics = groundedLyrics.lyricsText.length() > 3200
                            ? groundedLyrics.lyricsText.substring(0, 3200) + "\n..."
                            : groundedLyrics.lyricsText;
                    hiddenGroundingContext = "Verified Lyrics (" + groundedLyrics.provider + ") for '"
                            + groundedLyrics.title + "' by " + groundedLyrics.artist + ":\n" + clippedLyrics;
                } else {
                    hiddenGroundingContext = "No verified lyrics found for '" + songAndArtist[0]
                            + "'. Do NOT invent lyrics; say verified lyrics were not found.";
                }
            } else if (shouldRunGrounding(lastTurn.text)) {
                String searchQuery = resolveSearchQuerySmart(apiKey, history, lastTurn.text);
                hiddenGroundingContext = gatherMultiEngineGrounding(apiKey, history, searchQuery, lastTurn.text, todayDate);
            }
        }

        String memorySection = (personalMemoryBlock == null || personalMemoryBlock.trim().isEmpty())
                ? ""
                : "\nUser Memory (use ONLY for tastes/playlists, NEVER to guess unknown mystery songs): "
                + personalMemoryBlock.trim();

        String systemText = "You are 'Morphe Ask Music', a perceptive music companion in YouTube Music. "
                + "Context: " + todayDate + ", " + timeContext + ". "
                + "NEVER use emojis anywhere. NEVER invent songs, movies, or lyrics."
                + memorySection
                + "\nModes (set responseMode):"
                + "\n- 'chat': Greetings (introduce as Morphe Ask Music + 1 fresh random rec), Q&A/fact-checks, text-only lists, or when details are STILL too vague after questioning: reply warmly in user's language 'Sorry Bro, මට ඔයාගෙ සින්දුව හොයන්න details මදි.' (or English) and if they mentioned a mood, ask if they want a fresh recommendation in that same mood. After 2+ normal turns, naturally offer a mood/time-matched playlist or ask for a favorite song."
                + "\n- 'clarify': When user describes an unknown song with broad clues ONLY (no lyrics/era/movie/artist/distinct detail), set tracks=[] and return 1-2 short multiple-choice questions in questions[] (each with 3-4 concise options, always ending with 'මතක නෑ' or 'Not sure'). NEVER bias guesses toward User Memory artists!"
                + "\n- 'single_track': Only when user names a specific song or gives strong clues/lyrics/theme-song request identifying 1 exact song from context/knowledge (if [Live Context] contains a matching song or official music video/theme song even with minor spelling/transliteration typos in the user query, use that exact verified title & artist); put that 1 song in tracks[] and ask naturally if it's the one."
                + "\n- 'playlist': Only when user asks for a playlist/mix/multiple songs or confirms yes (" + safeCount + " tracks default)."
                + "\n- Lyrics: When verified lyrics are provided, set responseMode='chat', brief intro in assistantMessage, rich meaning in lyricsMeaning (user's language), showMeaningFirst=true if meaning requested."
                + "\n- Memory: Put 1 short new taste/fact to remember in memoryToSave, else empty.";

        String jsonText = "openai".equals(providerMode)
                ? callOpenAiWithRetry(apiKey, systemText, history, hiddenGroundingContext)
                : callGeminiWithRetry(apiKey, systemText, history, hiddenGroundingContext);

        JSONObject parsed = new JSONObject(extractJsonObject(jsonText));
        String assistantMessage = parsed.optString("assistantMessage", "Here is what I found.");
        String memoryToSave = parsed.optString("memoryToSave", "").trim();
        String lyricsMeaning = parsed.optString("lyricsMeaning", "").trim();
        boolean showMeaningFirst = parsed.optBoolean("showMeaningFirst", false);

        String responseMode = parsed.optString("responseMode", "").trim().toLowerCase(Locale.US);
        if (responseMode.isEmpty()) {
            responseMode = parsed.optBoolean("hasPlaylist", false) ? "playlist" : "chat";
        }

        List<ClarifyQuestion> clarifyQuestions = new ArrayList<>();
        JSONArray qArr = parsed.optJSONArray("questions");
        if ("clarify".equals(responseMode) && qArr != null) {
            for (int i = 0; i < Math.min(3, qArr.length()); i++) {
                JSONObject qo = qArr.optJSONObject(i);
                if (qo == null) continue;
                String qText = qo.optString("q", qo.optString("question", "")).trim();
                JSONArray optsArr = qo.optJSONArray("opts");
                if (optsArr == null) optsArr = qo.optJSONArray("options");
                List<String> opts = new ArrayList<>();
                if (optsArr != null) {
                    for (int j = 0; j < Math.min(5, optsArr.length()); j++) {
                        String opt = optsArr.optString(j, "").trim();
                        if (!opt.isEmpty()) opts.add(opt);
                    }
                }
                if (!qText.isEmpty() && !opts.isEmpty()) {
                    clarifyQuestions.add(new ClarifyQuestion(qText, opts));
                }
            }
        }

        JSONArray tracksArr = parsed.optJSONArray("tracks");
        List<PlaylistPlan.TrackSuggestion> parsedTracks = new ArrayList<>();
        if (tracksArr != null && !"clarify".equals(responseMode)) {
            for (int i = 0; i < tracksArr.length(); i++) {
                JSONObject item = tracksArr.optJSONObject(i);
                if (item == null) continue;
                String song = item.optString("title", "").trim();
                String artist = item.optString("artist", "").trim();
                String query = item.optString("searchQuery", song + " " + artist).trim();
                String reason = item.optString("reason", "").trim();
                if (!song.isEmpty()) {
                    parsedTracks.add(new PlaylistPlan.TrackSuggestion(song, artist, query, reason));
                }
            }
        }

        PlaylistPlan plan = null;
        PlaylistPlan.TrackSuggestion singleTrack = null;

        if ("single_track".equals(responseMode) && !parsedTracks.isEmpty()) {
            singleTrack = parsedTracks.get(0);
        } else if ("playlist".equals(responseMode) && !parsedTracks.isEmpty()) {
            if (parsedTracks.size() == 1 && !lastTurn.text.toLowerCase(Locale.US).contains("playlist")) {
                singleTrack = parsedTracks.get(0);
            } else {
                plan = new PlaylistPlan(
                        parsed.optString("playlistTitle", "Ask Music Mix"),
                        parsed.optString("playlistDescription", ""),
                        parsed.optString("accentColorHex", "#A855F7"),
                        parsedTracks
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

        return new ChatReply(assistantMessage, plan, singleTrack, finalLyricsCard,
                clarifyQuestions, jsonText, memoryToSave);
    }

    private String callGeminiWithRetry(String apiKey, String systemText, List<ChatTurn> history,
                                       String hiddenGroundingContext) throws IOException, JSONException {
        try {
            return callGeminiNative(apiKey, systemText, history, hiddenGroundingContext, thinkingEffort);
        } catch (HttpStatusException ex) {
            if (ex.statusCode == 503 || ex.statusCode == 502 || ex.statusCode == 504 || ex.statusCode == 429) {
                sleepQuietly(1800);
                String retryEffort = (ex.statusCode == 503 && ("high".equals(thinkingEffort) || "xhigh".equals(thinkingEffort)))
                        ? "low" : thinkingEffort;
                return callGeminiNative(apiKey, systemText, history, hiddenGroundingContext, retryEffort);
            }
            throw ex;
        }
    }

    private String callOpenAiWithRetry(String apiKey, String systemText, List<ChatTurn> history,
                                       String hiddenGroundingContext) throws IOException, JSONException {
        try {
            return callOpenAiCompatible(apiKey, systemText, history, hiddenGroundingContext, thinkingEffort);
        } catch (HttpStatusException ex) {
            if (ex.statusCode == 503 || ex.statusCode == 502 || ex.statusCode == 504 || ex.statusCode == 429) {
                sleepQuietly(1800);
                String retryEffort = (ex.statusCode == 503 && ("high".equals(thinkingEffort) || "xhigh".equals(thinkingEffort)))
                        ? "low" : thinkingEffort;
                return callOpenAiCompatible(apiKey, systemText, history, hiddenGroundingContext, retryEffort);
            }
            throw ex;
        }
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private static String describeLocalTime(Date now) {
        Calendar cal = Calendar.getInstance();
        cal.setTime(now);
        int hour = cal.get(Calendar.HOUR_OF_DAY);
        String period;
        if (hour >= 5 && hour < 12) period = "Morning";
        else if (hour >= 12 && hour < 17) period = "Afternoon";
        else if (hour >= 17 && hour < 21) period = "Evening";
        else period = "Late Night";
        return new SimpleDateFormat("HH:mm", Locale.US).format(now) + " (" + period + ")";
    }

    private static boolean isGreeting(@Nullable String prompt) {
        if (prompt == null) return false;
        String p = prompt.trim().toLowerCase(Locale.US);
        return p.equals("hi") || p.equals("hello") || p.equals("hey")
                || p.equals("hi!") || p.equals("hello!") || p.equals("good morning")
                || p.equals("good evening") || p.equals("good afternoon")
                || p.equals("හායි") || p.equals("හලෝ") || p.equals("ආයුබෝවන්");
    }

    private static boolean isIdentifySongFromLyrics(String prompt) {
        if (prompt == null) return false;
        String p = prompt.toLowerCase(Locale.US);
        boolean mentionsQuestion = p.contains("which song") || p.contains("what song")
                || p.contains("find the song") || p.contains("මොන සින්දුව")
                || p.contains("මොකක්ද") || p.contains("කුමක්ද")
                || p.contains("තියෙන සින්දුව") || p.contains("song name");
        boolean mentionsLyricsOrLines = p.contains("lyric") || p.contains("පද")
                || p.contains("වචන") || p.contains("line") || p.contains("\n");
        return mentionsQuestion && mentionsLyricsOrLines;
    }

    private static boolean isLyricsOrMeaningRequest(String prompt) {
        if (prompt == null) return false;
        String p = prompt.toLowerCase(Locale.US);
        if (p.contains("playlist") && !p.contains("lyric")) return false;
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

    private static boolean hasFollowUpReference(String prompt) {
        String p = prompt.toLowerCase(Locale.US);
        String[] refs = {
                "that", "this", "it", "same", "those", "them", "above",
                "ඒක", "ඒ ", "ඒව", "මේක", "උගේ", "එයා"
        };
        for (String r : refs) {
            if (p.contains(r)) return true;
        }
        return false;
    }

    private static boolean containsNonAscii(String text) {
        if (text == null) return false;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) > 127) return true;
        }
        return false;
    }

    private static boolean needsSmartQueryExtraction(List<ChatTurn> history, String rawLatest) {
        if (history.size() > 1 || hasFollowUpReference(rawLatest) || rawLatest.length() > 40) {
            return true;
        }
        if (containsNonAscii(rawLatest)) {
            return true;
        }
        String p = rawLatest.toLowerCase(Locale.US);
        return p.contains("theme") || p.contains("teledrama") || p.contains("drama")
                || p.contains("movie") || p.contains("soundtrack") || p.contains("ost")
                || p.contains("want") || p.contains("need") || p.contains("find")
                || p.contains("play ") || p.contains("give me") || p.contains("who sang");
    }

    private static String stripConversationalFillers(String raw) {
        if (raw == null) return "";
        String cleaned = raw
                .replace("ටෙලිනාට්‍යයේ", "")
                .replace("ටෙලිනාට්‍ය", "")
                .replace("තේමා ගීතය", "theme song")
                .replace("ගීතය", "")
                .replace("සින්දුව", "")
                .replace("සිංදුව", "")
                .replace("ඕනි", "")
                .replace("ඕනේ", "")
                .replace("දෙන්න", "")
                .replace("හොයලා", "")
                .replace("මට", "")
                .trim()
                .replaceAll("\\s+", " ");
        return cleaned.isEmpty() ? raw.trim() : cleaned;
    }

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
                        sb.append(t.optString("title", "")).append(" - ").append(t.optString("artist", ""));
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
            String sys = "Identify the song title and artist the user wants lyrics/meaning for. "
                    + "Reply ONLY JSON: {\"title\": \"...\", \"artist\": \"...\"}";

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
                if (!t.isEmpty()) return new String[]{t, a};
            }
        } catch (Exception ignored) {
        }
        return new String[]{latestPrompt, ""};
    }

    public String summarizeMemory(String apiKey, List<String> memories) throws IOException, JSONException {
        if (memories == null || memories.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String m : memories) sb.append("- ").append(m).append("\n");

        String sys = "Summarize the user's music preferences into 2 concise sentences in plain text.";
        String usr = "Notes:\n" + sb;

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
                        if (name.startsWith("models/")) {
                            name = name.substring("models/".length());
                        }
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
                                    String hiddenGroundingContext, String effortToUse)
            throws IOException, JSONException {
        JSONArray contents = new JSONArray();
        for (int i = 0; i < history.size(); i++) {
            ChatTurn turn = history.get(i);
            JSONArray parts = new JSONArray();
            if (turn.imageBase64 != null && !turn.imageBase64.isEmpty()) {
                parts.put(new JSONObject().put("inlineData", new JSONObject()
                        .put("mimeType", "image/jpeg")
                        .put("data", turn.imageBase64)));
            }

            String effectiveText = (i < history.size() - 1) ? toPlainContextTurn(turn) : turn.text;
            if (i == history.size() - 1 && !hiddenGroundingContext.isEmpty()) {
                effectiveText = turn.text + "\n\n[Live Context:\n" + hiddenGroundingContext + "\n]";
            }
            parts.put(new JSONObject().put("text", effectiveText));
            contents.put(new JSONObject().put("role", turn.role).put("parts", parts));
        }

        JSONObject genConfig = new JSONObject()
                .put("responseMimeType", "application/json")
                .put("responseSchema", buildChatSchema());

        applyGeminiThinkingConfig(genConfig, effortToUse);

        JSONObject root = new JSONObject();
        root.put("systemInstruction", new JSONObject().put("parts",
                new JSONArray().put(new JSONObject().put("text", systemText))));
        root.put("contents", contents);
        root.put("generationConfig", genConfig);

        String body = executeGeminiPost(apiKey.trim(), root.toString());
        return extractAllGeminiText(new JSONObject(body));
    }

    private void applyGeminiThinkingConfig(JSONObject genConfig, String effort) throws JSONException {
        if (!supportsThinking(modelId)) return;
        String m = modelId.toLowerCase(Locale.US);

        if (m.contains("gemini-2.5")) {
            int budget;
            switch (effort) {
                case "medium": budget = 8192; break;
                case "high": budget = 16384; break;
                case "xhigh": budget = 24576; break;
                default: budget = 1024; break;
            }
            genConfig.put("thinkingConfig", new JSONObject().put("thinkingBudget", budget));
        } else {
            String level = effort;
            if ("xhigh".equals(level) && !supportsExtraHigh(modelId)) {
                level = "high";
            }
            genConfig.put("thinkingConfig", new JSONObject().put("thinkingLevel", level));
        }
    }

    private String callOpenAiCompatible(String apiKey, String systemText, List<ChatTurn> history,
                                        String hiddenGroundingContext, String effortToUse)
            throws IOException, JSONException {
        String jsonPrompt = systemText
                + "\n\nRespond ONLY with valid JSON: "
                + "{\"assistantMessage\":string,\"memoryToSave\":string,\"lyricsMeaning\":string,"
                + "\"showMeaningFirst\":boolean,\"responseMode\":\"chat\"|\"single_track\"|\"playlist\"|\"clarify\","
                + "\"playlistTitle\":string,\"playlistDescription\":string,"
                + "\"tracks\":[{\"title\":string,\"artist\":string,\"searchQuery\":string,\"reason\":string}],"
                + "\"questions\":[{\"q\":string,\"opts\":[string]}]}";

        JSONArray messages = new JSONArray();
        messages.put(new JSONObject().put("role", "system").put("content", jsonPrompt));

        for (int i = 0; i < history.size(); i++) {
            ChatTurn turn = history.get(i);
            String role = "model".equals(turn.role) ? "assistant" : "user";
            String effectiveText = (i < history.size() - 1) ? toPlainContextTurn(turn) : turn.text;
            if (i == history.size() - 1 && !hiddenGroundingContext.isEmpty()) {
                effectiveText = turn.text + "\n\n[Live Context:\n" + hiddenGroundingContext + "\n]";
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
            String effort = ("xhigh".equals(effortToUse) && !supportsExtraHigh(modelId))
                    ? "high" : effortToUse;
            root.put("reasoning_effort", effort);
        }

        applyExtraBody(root, Settings.ASK_MUSIC_OPENAI_EXTRA_BODY.get().trim());

        try {
            String body = executeOpenAiPost(apiKey, root.toString());
            return extractOpenAiText(new JSONObject(body));
        } catch (HttpStatusException ex) {
            if (ex.statusCode == 400 && (root.has("response_format") || root.has("reasoning_effort"))) {
                root.remove("response_format");
                root.remove("reasoning_effort");
                String body = executeOpenAiPost(apiKey, root.toString());
                return extractOpenAiText(new JSONObject(body));
            }
            throw ex;
        }
    }

    private String resolveSearchQuerySmart(String apiKey, List<ChatTurn> history, String rawLatest) {
        if (!needsSmartQueryExtraction(history, rawLatest)) {
            return rawLatest;
        }
        try {
            String sys = "Extract ONLY a concise 2-6 word English/Romanized music/drama/movie search query for the latest user request. "
                    + "Transliterate non-English song/teledrama/movie names into common Romanized YouTube spelling (fixing minor spelling typos, e.g., Dikwijaya -> Digvijaya), "
                    + "and remove filler words like 'want', 'need', 'ඕනි', 'දෙන්න'. Plain search words only.";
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
        return stripConversationalFillers(rawLatest);
    }

    private String gatherLyricSnippetMatches(String prompt) {
        String cleanSnippet = prompt.replace("\n", " ").trim();
        if (cleanSnippet.length() > 140) cleanSnippet = cleanSnippet.substring(0, 140);

        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            final String q = cleanSnippet;
            Future<List<String>> lrclibF = pool.submit(() -> AskMorpheLyricsBridge.searchByLyricSnippet(q, 5));
            Future<List<String>> ytmF = pool.submit(() -> YouTubeMusicResolver.searchLiveCandidates(q, 5));
            Future<String> wikiF = pool.submit(() -> YouTubeMusicResolver.searchWikipediaFacts(q));

            StringBuilder sb = new StringBuilder();
            try {
                List<String> lrc = lrclibF.get(4500, TimeUnit.MILLISECONDS);
                if (!lrc.isEmpty()) {
                    sb.append("LRCLIB Lyric Matches:\n");
                    for (String s : lrc) sb.append("- ").append(s).append("\n");
                }
            } catch (Exception ignored) {}
            try {
                List<String> ytm = ytmF.get(4500, TimeUnit.MILLISECONDS);
                if (!ytm.isEmpty()) {
                    sb.append("YouTube Music Matches:\n");
                    for (String s : ytm) sb.append("- ").append(s).append("\n");
                }
            } catch (Exception ignored) {}
            try {
                String wk = wikiF.get(4500, TimeUnit.MILLISECONDS);
                if (!wk.isEmpty()) sb.append("Wiki:\n").append(wk).append("\n");
            } catch (Exception ignored) {}

            return sb.toString().trim();
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * Multi-engine parallel grounding across free & public sources within a tight 4.5s deadline.
     */
    private String gatherMultiEngineGrounding(String apiKey, List<ChatTurn> history,
                                              String searchQuery, String rawLatest, String todayDate) {
        String cleanRaw = stripConversationalFillers(rawLatest);
        boolean hasBackupQuery = !cleanRaw.isEmpty() && !cleanRaw.equalsIgnoreCase(searchQuery);

        ExecutorService pool = Executors.newFixedThreadPool(hasBackupQuery ? 8 : 7);
        try {
            Future<String> ddgF = pool.submit(() -> searchDuckDuckGo(searchQuery));
            Future<String> wikiF = pool.submit(() -> YouTubeMusicResolver.searchWikipediaFacts(searchQuery));
            Future<List<String>> itunesF = pool.submit(() -> YouTubeMusicResolver.searchITunesCatalog(searchQuery, 6));
            Future<List<String>> ytmF = pool.submit(() -> YouTubeMusicResolver.searchLiveCandidates(searchQuery, 6));
            Future<List<String>> ytmBackupF = hasBackupQuery
                    ? pool.submit(() -> YouTubeMusicResolver.searchLiveCandidates(cleanRaw, 4))
                    : null;
            Future<List<String>> deezerF = pool.submit(() -> searchDeezerCatalog(searchQuery, 5));
            Future<List<String>> mbF = pool.submit(() -> searchMusicBrainz(searchQuery, 5));
            Future<String> webF = pool.submit(() ->
                    ("gemini".equals(providerMode) && !searchGroundingBlockedOnFreeTier)
                            ? runGoogleSearchGrounding(apiKey, history, searchQuery, todayDate)
                            : "");

            long deadline = System.currentTimeMillis() + 4_500L;
            StringBuilder sb = new StringBuilder();

            appendTextResult(sb, "Web", safeGet(webF, deadline), 450);
            appendTextResult(sb, "Wiki", safeGet(wikiF, deadline), 400);
            appendTextResult(sb, "DDG", safeGet(ddgF, deadline), 250);
            appendListResult(sb, "iTunes", safeGet(itunesF, deadline));
            appendListResult(sb, "Deezer", safeGet(deezerF, deadline));
            appendListResult(sb, "MusicBrainz", safeGet(mbF, deadline));

            Set<String> mergedYtm = new LinkedHashSet<>();
            List<String> ytmMain = safeGet(ytmF, deadline);
            if (ytmMain != null) mergedYtm.addAll(ytmMain);
            if (ytmBackupF != null) {
                List<String> ytmAlt = safeGet(ytmBackupF, deadline);
                if (ytmAlt != null) mergedYtm.addAll(ytmAlt);
            }
            if (!mergedYtm.isEmpty()) {
                appendListResult(sb, "YTM", new ArrayList<>(mergedYtm));
            }

            String out = sb.toString().trim();
            return out.length() > 1600 ? out.substring(0, 1600) : out;
        } finally {
            pool.shutdownNow();
        }
    }

    @Nullable
    private static <T> T safeGet(Future<T> future, long deadlineMs) {
        try {
            long rem = Math.max(80L, deadlineMs - System.currentTimeMillis());
            return future.get(rem, TimeUnit.MILLISECONDS);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static void appendTextResult(StringBuilder sb, String tag, @Nullable String val, int maxLen) {
        if (val == null || val.isEmpty()) return;
        String clean = val.length() > maxLen ? val.substring(0, maxLen) : val;
        sb.append(tag).append(": ").append(clean).append("\n");
    }

    private static void appendListResult(StringBuilder sb, String tag, @Nullable List<String> items) {
        if (items == null || items.isEmpty()) return;
        sb.append(tag).append(": ");
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(" | ");
            sb.append(items.get(i));
        }
        sb.append("\n");
    }

    private static String searchDuckDuckGo(String query) {
        HttpURLConnection conn = null;
        try {
            String url = "https://api.duckduckgo.com/?q=" + URLEncoder.encode(query, "UTF-8")
                    + "&format=json&no_html=1&skip_disambig=1";
            conn = Requester.openConnection(url);
            conn.setConnectTimeout(4_000);
            conn.setReadTimeout(4_000);
            conn.setRequestProperty("User-Agent", "MorpheAskMusic/1.0");
            if (conn.getResponseCode() < 200 || conn.getResponseCode() >= 300) return "";

            JSONObject root = new JSONObject(readStream(conn.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String abs = root.optString("AbstractText", "").trim();
            if (!abs.isEmpty()) sb.append(abs).append(" ");
            JSONArray rel = root.optJSONArray("RelatedTopics");
            if (rel != null) {
                for (int i = 0; i < Math.min(3, rel.length()); i++) {
                    JSONObject item = rel.optJSONObject(i);
                    if (item != null) {
                        String t = item.optString("Text", "").trim();
                        if (!t.isEmpty()) sb.append(t).append("; ");
                    }
                }
            }
            return sb.toString().trim();
        } catch (Exception ignored) {
            return "";
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static List<String> searchDeezerCatalog(String query, int limit) {
        List<String> out = new ArrayList<>();
        HttpURLConnection conn = null;
        try {
            String url = "https://api.deezer.com/search?q=" + URLEncoder.encode(query, "UTF-8") + "&limit=" + limit;
            conn = Requester.openConnection(url);
            conn.setConnectTimeout(4_000);
            conn.setReadTimeout(4_000);
            conn.setRequestProperty("User-Agent", "MorpheAskMusic/1.0");
            if (conn.getResponseCode() < 200 || conn.getResponseCode() >= 300) return out;

            JSONArray data = new JSONObject(readStream(conn.getInputStream())).optJSONArray("data");
            if (data != null) {
                for (int i = 0; i < data.length(); i++) {
                    JSONObject item = data.optJSONObject(i);
                    if (item == null) continue;
                    String title = item.optString("title", "").trim();
                    JSONObject artistObj = item.optJSONObject("artist");
                    String artist = artistObj == null ? "" : artistObj.optString("name", "").trim();
                    if (!title.isEmpty()) out.add(title + " - " + artist);
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return out;
    }

    private static List<String> searchMusicBrainz(String query, int limit) {
        List<String> out = new ArrayList<>();
        HttpURLConnection conn = null;
        try {
            String url = "https://musicbrainz.org/ws/2/recording?query="
                    + URLEncoder.encode(query, "UTF-8") + "&fmt=json&limit=" + limit;
            conn = Requester.openConnection(url);
            conn.setConnectTimeout(4_000);
            conn.setReadTimeout(4_000);
            conn.setRequestProperty("User-Agent", "MorpheAskMusic/1.0 (https://github.com/MorpheApp)");
            if (conn.getResponseCode() < 200 || conn.getResponseCode() >= 300) return out;

            JSONArray recs = new JSONObject(readStream(conn.getInputStream())).optJSONArray("recordings");
            if (recs != null) {
                for (int i = 0; i < recs.length(); i++) {
                    JSONObject r = recs.optJSONObject(i);
                    if (r == null) continue;
                    String title = r.optString("title", "").trim();
                    String artist = "";
                    JSONArray ac = r.optJSONArray("artist-credit");
                    if (ac != null && ac.length() > 0) {
                        JSONObject first = ac.optJSONObject(0);
                        if (first != null) artist = first.optString("name", "").trim();
                    }
                    if (!title.isEmpty()) out.add(title + (artist.isEmpty() ? "" : " - " + artist));
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return out;
    }

    private String runGoogleSearchGrounding(String apiKey, List<ChatTurn> history, String searchQuery, String todayDate) {
        try {
            JSONArray searchContents = new JSONArray();
            int startIdx = Math.max(0, history.size() - 3);
            for (int i = startIdx; i < history.size(); i++) {
                ChatTurn t = history.get(i);
                String text = (i == history.size() - 1)
                        ? "Today is " + todayDate + ". List real verified songs/singers for: " + searchQuery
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
        } catch (HttpStatusException ex) {
            if (ex.statusCode == 400 || ex.statusCode == 403
                    || (ex.statusCode == 429 && isGroundingBillingOrFreeTierError(ex.getMessage()))) {
                searchGroundingBlockedOnFreeTier = true;
            }
            return "";
        } catch (Exception ignored) {
            return "";
        }
    }

    private static boolean isGroundingBillingOrFreeTierError(@Nullable String msg) {
        if (msg == null) return false;
        String m = msg.toLowerCase(Locale.US);
        return m.contains("grounding") || m.contains("search") || m.contains("billing") || m.contains("free_tier");
    }

    private static boolean shouldRunGrounding(String prompt) {
        if (prompt == null) return false;
        String p = prompt.trim().toLowerCase(Locale.US);
        if (p.length() <= 4 || p.equals("ok") || p.equals("yes") || p.equals("no")
                || p.equals("thanks") || p.equals("thank you")
                || p.equals("ඔව්") || p.equals("නෑ")
                || p.contains("මතක නෑ") || p.contains("don't remember")) {
            return false;
        }
        return true;
    }

    private String executeGeminiPost(String apiKey, String jsonBody) throws IOException {
        String cleanModel = modelId.startsWith("models/") ? modelId.substring("models/".length()) : modelId;
        URL url = new URL(String.format(GEMINI_ENDPOINT_TEMPLATE, cleanModel));
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(getReadTimeoutMs());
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
                throw new HttpStatusException(status, "Gemini API error (" + status + "): " + body);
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
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(getReadTimeoutMs());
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
                throw new HttpStatusException(status, "API error (" + status + "): " + body);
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
            if (part != null && part.has("text")) sb.append(part.getString("text"));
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
        if (start >= 0 && end > start) return trimmed.substring(start, end + 1);
        return trimmed;
    }

    private static JSONObject buildChatSchema() throws JSONException {
        JSONObject trackProps = new JSONObject()
                .put("title", new JSONObject().put("type", "STRING"))
                .put("artist", new JSONObject().put("type", "STRING"))
                .put("searchQuery", new JSONObject().put("type", "STRING"))
                .put("reason", new JSONObject().put("type", "STRING"));

        JSONObject trackSchema = new JSONObject()
                .put("type", "OBJECT")
                .put("properties", trackProps)
                .put("required", new JSONArray().put("title").put("artist").put("searchQuery"));

        JSONObject qProps = new JSONObject()
                .put("q", new JSONObject().put("type", "STRING"))
                .put("opts", new JSONObject().put("type", "ARRAY")
                        .put("items", new JSONObject().put("type", "STRING")));

        JSONObject qSchema = new JSONObject()
                .put("type", "OBJECT")
                .put("properties", qProps)
                .put("required", new JSONArray().put("q").put("opts"));

        JSONObject props = new JSONObject()
                .put("assistantMessage", new JSONObject().put("type", "STRING"))
                .put("memoryToSave", new JSONObject().put("type", "STRING"))
                .put("lyricsMeaning", new JSONObject().put("type", "STRING"))
                .put("showMeaningFirst", new JSONObject().put("type", "BOOLEAN"))
                .put("responseMode", new JSONObject()
                        .put("type", "STRING")
                        .put("enum", new JSONArray().put("chat").put("single_track").put("playlist").put("clarify")))
                .put("playlistTitle", new JSONObject().put("type", "STRING"))
                .put("playlistDescription", new JSONObject().put("type", "STRING"))
                .put("tracks", new JSONObject().put("type", "ARRAY").put("items", trackSchema))
                .put("questions", new JSONObject().put("type", "ARRAY").put("items", qSchema));

        return new JSONObject()
                .put("type", "OBJECT")
                .put("properties", props)
                .put("required", new JSONArray()
                        .put("assistantMessage")
                        .put("responseMode")
                        .put("tracks")
                        .put("questions"));
    }

    private static String readStream(InputStream stream) throws IOException {
        if (stream == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) sb.append(line);
        }
        return sb.toString();
    }
}
