package app.morphe.extension.music.patches.askmusic;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import app.morphe.extension.shared.Logger;

public final class AskMusicMemoryManager {

    private static final int MAX_MEMORIES = 40;
    private static final int MAX_CHAT_SESSIONS = 25;

    private final File memoryFile;
    private final File historyFile;

    public static final class ChatSessionRecord {
        public final String id;
        public final String title;
        public final long updatedAt;
        public final List<SavedTurn> turns;

        public ChatSessionRecord(String id, String title, long updatedAt, List<SavedTurn> turns) {
            this.id = id;
            this.title = title;
            this.updatedAt = updatedAt;
            this.turns = turns;
        }
    }

    public static final class SavedTurn {
        public final String role;
        public final String displayText;
        public final String modelRawJson;
        @Nullable public final PlaylistPlan plan;
        @Nullable public final AskMorpheLyricsBridge.LyricsCardData lyricsCard;
        @Nullable public final PlaylistPlan.TrackSuggestion singleTrack;

        public SavedTurn(String role, String displayText, String modelRawJson, @Nullable PlaylistPlan plan) {
            this(role, displayText, modelRawJson, plan, null, null);
        }

        public SavedTurn(String role, String displayText, String modelRawJson,
                         @Nullable PlaylistPlan plan,
                         @Nullable AskMorpheLyricsBridge.LyricsCardData lyricsCard) {
            this(role, displayText, modelRawJson, plan, lyricsCard, null);
        }

        public SavedTurn(String role, String displayText, String modelRawJson,
                         @Nullable PlaylistPlan plan,
                         @Nullable AskMorpheLyricsBridge.LyricsCardData lyricsCard,
                         @Nullable PlaylistPlan.TrackSuggestion singleTrack) {
            this.role = role;
            this.displayText = displayText;
            this.modelRawJson = modelRawJson;
            this.plan = plan;
            this.lyricsCard = lyricsCard;
            this.singleTrack = singleTrack;
        }
    }

    public AskMusicMemoryManager(File appFilesDir) {
        this.memoryFile = new File(appFilesDir, "ask_music_personal_memory.json");
        this.historyFile = new File(appFilesDir, "ask_music_chat_history.json");
    }

    public synchronized List<String> getMemories() {
        List<String> list = new ArrayList<>();
        try {
            JSONArray arr = readJsonArray(memoryFile);
            for (int i = 0; i < arr.length(); i++) {
                String item = arr.optString(i, "").trim();
                if (!item.isEmpty()) list.add(item);
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "Failed to read memories: " + ex.getMessage());
        }
        return list;
    }

    public synchronized boolean addMemory(String fact) {
        if (fact == null) return false;
        String clean = fact.trim();
        if (clean.isEmpty()) return false;

        List<String> current = getMemories();
        for (String existing : current) {
            if (existing.equalsIgnoreCase(clean)) {
                return false;
            }
        }
        current.add(clean);
        while (current.size() > MAX_MEMORIES) {
            current.remove(0);
        }
        saveMemoriesList(current);
        return true;
    }

    public synchronized void removeMemory(int index) {
        List<String> current = getMemories();
        if (index >= 0 && index < current.size()) {
            current.remove(index);
            saveMemoriesList(current);
        }
    }

    public synchronized void clearAllMemories() {
        saveMemoriesList(new ArrayList<>());
    }

    public synchronized String buildMemoryPromptBlock() {
        List<String> memories = getMemories();
        if (memories.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String m : memories) {
            sb.append("- ").append(m).append("\n");
        }
        return sb.toString().trim();
    }

    private void saveMemoriesList(List<String> list) {
        try {
            JSONArray arr = new JSONArray();
            for (String s : list) arr.put(s);
            writeJsonArray(memoryFile, arr);
        } catch (Exception ex) {
            Logger.printException(() -> "Failed to save memories", ex);
        }
    }

    public synchronized String createNewSessionId() {
        return "chat_" + UUID.randomUUID().toString().substring(0, 8);
    }

    public synchronized void saveSession(String sessionId, String title, List<SavedTurn> turns) {
        if (sessionId == null || turns == null || turns.isEmpty()) return;
        try {
            JSONArray all = readJsonArray(historyFile);
            JSONArray updated = new JSONArray();

            JSONObject sessionObj = new JSONObject();
            sessionObj.put("id", sessionId);
            sessionObj.put("title", title == null || title.trim().isEmpty() ? "Ask Music Chat" : title.trim());
            sessionObj.put("updatedAt", System.currentTimeMillis());

            JSONArray turnsArr = new JSONArray();
            for (SavedTurn t : turns) {
                JSONObject to = new JSONObject();
                to.put("role", t.role);
                to.put("displayText", t.displayText);
                to.put("modelRawJson", t.modelRawJson == null ? "" : t.modelRawJson);
                if (t.plan != null) {
                    to.put("plan", serializePlan(t.plan));
                }
                if (t.lyricsCard != null) {
                    to.put("lyricsCard", serializeLyricsCard(t.lyricsCard));
                }
                if (t.singleTrack != null) {
                    to.put("singleTrack", serializeTrack(t.singleTrack));
                }
                turnsArr.put(to);
            }
            sessionObj.put("turns", turnsArr);
            updated.put(sessionObj);

            for (int i = 0; i < all.length() && updated.length() < MAX_CHAT_SESSIONS; i++) {
                JSONObject existing = all.optJSONObject(i);
                if (existing != null && !sessionId.equals(existing.optString("id"))) {
                    updated.put(existing);
                }
            }
            writeJsonArray(historyFile, updated);
        } catch (Exception ex) {
            Logger.printException(() -> "Failed to save chat session", ex);
        }
    }

    public synchronized List<ChatSessionRecord> listSessions() {
        List<ChatSessionRecord> sessions = new ArrayList<>();
        try {
            JSONArray arr = readJsonArray(historyFile);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null) continue;
                JSONArray tArr = obj.optJSONArray("turns");
                List<SavedTurn> turns = new ArrayList<>();
                if (tArr != null) {
                    for (int j = 0; j < tArr.length(); j++) {
                        JSONObject to = tArr.optJSONObject(j);
                        if (to == null) continue;
                        PlaylistPlan plan = to.has("plan") ? deserializePlan(to.optJSONObject("plan")) : null;
                        AskMorpheLyricsBridge.LyricsCardData lc = to.has("lyricsCard")
                                ? deserializeLyricsCard(to.optJSONObject("lyricsCard")) : null;
                        PlaylistPlan.TrackSuggestion st = to.has("singleTrack")
                                ? deserializeTrack(to.optJSONObject("singleTrack")) : null;
                        turns.add(new SavedTurn(
                                to.optString("role", "user"),
                                to.optString("displayText", ""),
                                to.optString("modelRawJson", ""),
                                plan,
                                lc,
                                st
                        ));
                    }
                }
                sessions.add(new ChatSessionRecord(
                        obj.optString("id"),
                        obj.optString("title", "Chat"),
                        obj.optLong("updatedAt", 0L),
                        turns
                ));
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "Failed to list chat sessions: " + ex.getMessage());
        }
        return sessions;
    }

    public synchronized void deleteSession(String sessionId) {
        try {
            JSONArray all = readJsonArray(historyFile);
            JSONArray updated = new JSONArray();
            for (int i = 0; i < all.length(); i++) {
                JSONObject obj = all.optJSONObject(i);
                if (obj != null && !sessionId.equals(obj.optString("id"))) {
                    updated.put(obj);
                }
            }
            writeJsonArray(historyFile, updated);
        } catch (Exception ex) {
            Logger.printException(() -> "Failed to delete chat session", ex);
        }
    }

    public synchronized void clearAllSessions() {
        try {
            writeJsonArray(historyFile, new JSONArray());
        } catch (Exception ex) {
            Logger.printException(() -> "Failed to clear chat sessions", ex);
        }
    }

    private static JSONObject serializeTrack(PlaylistPlan.TrackSuggestion t) throws Exception {
        return new JSONObject()
                .put("title", t.getTitle())
                .put("artist", t.getArtist())
                .put("searchQuery", t.getSearchQuery())
                .put("reason", t.getReason())
                .put("videoId", t.getResolvedVideoId() == null ? "" : t.getResolvedVideoId());
    }

    @Nullable
    private static PlaylistPlan.TrackSuggestion deserializeTrack(@Nullable JSONObject tj) {
        if (tj == null) return null;
        String title = tj.optString("title", "").trim();
        if (title.isEmpty()) return null;
        PlaylistPlan.TrackSuggestion ts = new PlaylistPlan.TrackSuggestion(
                title,
                tj.optString("artist", ""),
                tj.optString("searchQuery", title),
                tj.optString("reason", "")
        );
        String vid = tj.optString("videoId", "");
        if (!vid.isEmpty()) ts.setResolvedVideoId(vid);
        return ts;
    }

    private static JSONObject serializePlan(PlaylistPlan plan) throws Exception {
        JSONObject obj = new JSONObject();
        obj.put("title", plan.getTitle());
        obj.put("description", plan.getDescription());
        obj.put("accentColorHex", plan.getAccentColorHex());
        JSONArray arr = new JSONArray();
        for (PlaylistPlan.TrackSuggestion t : plan.getTracks()) {
            arr.put(serializeTrack(t));
        }
        obj.put("tracks", arr);
        return obj;
    }

    @Nullable
    private static PlaylistPlan deserializePlan(@Nullable JSONObject obj) {
        if (obj == null) return null;
        try {
            JSONArray arr = obj.optJSONArray("tracks");
            if (arr == null || arr.length() == 0) return null;
            List<PlaylistPlan.TrackSuggestion> tracks = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                PlaylistPlan.TrackSuggestion ts = deserializeTrack(arr.optJSONObject(i));
                if (ts != null) tracks.add(ts);
            }
            return tracks.isEmpty() ? null : new PlaylistPlan(
                    obj.optString("title", "Ask Music Mix"),
                    obj.optString("description", ""),
                    obj.optString("accentColorHex", "#A855F7"),
                    tracks
            );
        } catch (Exception ignored) {
            return null;
        }
    }

    private static JSONObject serializeLyricsCard(AskMorpheLyricsBridge.LyricsCardData c) throws Exception {
        return new JSONObject()
                .put("title", c.title)
                .put("artist", c.artist)
                .put("provider", c.provider)
                .put("lyricsText", c.lyricsText)
                .put("meaningText", c.meaningText)
                .put("videoId", c.videoId == null ? "" : c.videoId)
                .put("showMeaningFirst", c.showMeaningFirst);
    }

    @Nullable
    private static AskMorpheLyricsBridge.LyricsCardData deserializeLyricsCard(@Nullable JSONObject obj) {
        if (obj == null) return null;
        String title = obj.optString("title", "");
        String lyrics = obj.optString("lyricsText", "");
        if (title.isEmpty() || lyrics.isEmpty()) return null;
        String vid = obj.optString("videoId", "");
        return new AskMorpheLyricsBridge.LyricsCardData(
                title,
                obj.optString("artist", ""),
                obj.optString("provider", ""),
                lyrics,
                obj.optString("meaningText", ""),
                vid.isEmpty() ? null : vid,
                obj.optBoolean("showMeaningFirst", false)
        );
    }

    private static JSONArray readJsonArray(File file) throws Exception {
        if (!file.exists()) return new JSONArray();
        try (FileInputStream fis = new FileInputStream(file);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int len;
            while ((len = fis.read(buf)) != -1) {
                bos.write(buf, 0, len);
            }
            String content = bos.toString("UTF-8").trim();
            return content.isEmpty() ? new JSONArray() : new JSONArray(content);
        }
    }

    private static void writeJsonArray(File file, JSONArray arr) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(arr.toString().getBytes(StandardCharsets.UTF_8));
        }
    }
}
