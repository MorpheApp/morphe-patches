/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6285
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.askmusic;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import app.morphe.extension.music.patches.askmusic.AskMusicData.Playlist;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Session;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.utils.JsonUtils;
import app.morphe.extension.shared.utils.StreamUtils;

/**
 * Memories (two-tier: daily notes -> permanent), chats and saved playlists.
 */
final class AskMusicStore {

    private static final int MAX_PERMANENT_MEMORIES = 15;
    private static final int MAX_DAILY_BEFORE_CONSOLIDATE = 8;
    private static final int MAX_SESSIONS = 25;

    private static final String MEMORY_FILE = "ask_music_memory.json";
    private static final String SESSIONS_FILE = "ask_music_chats.json";
    private static final String PLAYLISTS_FILE = "ask_music_playlists.json";

    private AskMusicStore() {}

    record Memory(String summary, List<String> memories) {
        boolean isEmpty() { return summary.isEmpty() && memories.isEmpty(); }

        String toPrompt() {
            StringBuilder text = new StringBuilder();
            if (!summary.isEmpty()) text.append("Summary: ").append(summary).append('\n');
            for (String m : memories) text.append("- ").append(m).append('\n');
            return text.toString().trim();
        }
    }

    record ConsolidationInput(String summary, List<String> permanent, List<String> daily) {}

    static synchronized Memory loadMemory() {
        JSONObject json = readObject(MEMORY_FILE);
        return new Memory(json.optString("summary"), JsonUtils.strings(json.optJSONArray("memories")));
    }

    static synchronized String loadMemoryPromptWithDaily() {
        JSONObject json = readObject(MEMORY_FILE);
        String summary = json.optString("summary");
        List<String> permanent = JsonUtils.strings(json.optJSONArray("memories"));
        List<String> daily = JsonUtils.strings(json.optJSONArray("dailyNotes"));

        StringBuilder sb = new StringBuilder();
        if (!summary.isEmpty()) sb.append("Summary: ").append(summary).append('\n');
        for (String m : permanent) sb.append("- ").append(m).append('\n');
        if (!daily.isEmpty()) {
            sb.append("Today's notes:\n");
            for (String d : daily) sb.append("- ").append(d).append('\n');
        }
        return sb.toString().trim();
    }

    static synchronized void addMemory(String memory) {
        String trimmed = memory.trim();
        if (trimmed.isEmpty()) return;
        JSONObject json = readObject(MEMORY_FILE);
        List<String> permanent = new ArrayList<>(JsonUtils.strings(json.optJSONArray("memories")));
        if (containsSimilar(permanent, trimmed)) return;
        permanent.add(trimmed);
        while (permanent.size() > MAX_PERMANENT_MEMORIES) permanent.remove(0);
        writeMemoryRaw(json.optString("summary"), permanent,
                json.optString("dailyDate"), JsonUtils.strings(json.optJSONArray("dailyNotes")));
    }

    static synchronized void addDailyMemory(String memory) {
        String trimmed = memory.trim();
        if (trimmed.isEmpty()) return;
        JSONObject json = readObject(MEMORY_FILE);
        List<String> permanent = JsonUtils.strings(json.optJSONArray("memories"));
        List<String> daily = new ArrayList<>(JsonUtils.strings(json.optJSONArray("dailyNotes")));
        if (containsSimilar(permanent, trimmed) || containsSimilar(daily, trimmed)) return;
        daily.add(trimmed);
        String date = json.optString("dailyDate");
        if (date.isEmpty()) date = today();
        writeMemoryRaw(json.optString("summary"), permanent, date, daily);
    }

    @Nullable
    static synchronized ConsolidationInput getConsolidationInputIfNeeded() {
        JSONObject json = readObject(MEMORY_FILE);
        List<String> daily = JsonUtils.strings(json.optJSONArray("dailyNotes"));
        if (daily.isEmpty()) return null;
        if (json.optString("dailyDate").equals(today()) && daily.size() < MAX_DAILY_BEFORE_CONSOLIDATE) return null;
        return new ConsolidationInput(json.optString("summary"),
                JsonUtils.strings(json.optJSONArray("memories")), daily);
    }

    static synchronized void applyConsolidation(String summary, List<String> newPermanent) {
        List<String> cleaned = new ArrayList<>();
        for (String item : newPermanent) {
            String t = item == null ? "" : item.trim();
            if (!t.isEmpty() && !containsSimilar(cleaned, t)) {
                cleaned.add(t);
                if (cleaned.size() >= MAX_PERMANENT_MEMORIES) break;
            }
        }
        writeMemoryRaw(summary.trim(), cleaned, today(), List.of());
    }

    static synchronized void removeMemory(String memory) {
        JSONObject json = readObject(MEMORY_FILE);
        List<String> permanent = new ArrayList<>(JsonUtils.strings(json.optJSONArray("memories")));
        permanent.remove(memory);
        writeMemoryRaw(json.optString("summary"), permanent,
                json.optString("dailyDate"), JsonUtils.strings(json.optJSONArray("dailyNotes")));
    }

    static synchronized void saveSummary(String summary) {
        JSONObject json = readObject(MEMORY_FILE);
        writeMemoryRaw(summary.trim(), JsonUtils.strings(json.optJSONArray("memories")),
                json.optString("dailyDate"), JsonUtils.strings(json.optJSONArray("dailyNotes")));
    }

    static synchronized void clearMemory() {
        writeMemoryRaw("", List.of(), "", List.of());
    }

    private static void writeMemoryRaw(String summary, List<String> permanent, String dailyDate, List<String> daily) {
        try {
            write(MEMORY_FILE, new JSONObject()
                    .put("summary", summary)
                    .put("memories", new JSONArray(permanent))
                    .put("dailyDate", dailyDate)
                    .put("dailyNotes", new JSONArray(daily))
                    .toString());
        } catch (JSONException ex) {
            Logger.printException(() -> "saveMemory failure", ex);
        }
    }

    private static boolean containsSimilar(List<String> list, String candidate) {
        String key = normalizeKey(candidate);
        if (key.isEmpty()) return true;
        for (String existing : list) if (normalizeKey(existing).equals(key)) return true;
        return false;
    }

    private static String normalizeKey(String s) {
        return s.toLowerCase(Locale.ROOT)
                .replaceAll("^(user|i)\\s+(likes?|enjoys?|loves?|prefers?|listens?\\s+to|is\\s+a\\s+fan\\s+of)\\s+", "")
                .replaceAll("\\s+(songs?|music|tracks?|artists?)$", "")
                .replaceAll("[^\\p{L}\\p{Nd}]+", "")
                .trim();
    }

    private static String today() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    static String newSessionId() { return UUID.randomUUID().toString(); }

    static synchronized List<Session> loadSessions() {
        List<Session> sessions = new ArrayList<>();
        for (JSONObject s : JsonUtils.objects(readArray(SESSIONS_FILE))) sessions.add(Session.fromJson(s));
        return sessions;
    }

    static synchronized void saveSession(Session session) {
        List<Session> sessions = loadSessions();
        sessions.removeIf(saved -> saved.id().equals(session.id()));
        sessions.add(0, session);
        writeSessions(sessions.subList(0, Math.min(sessions.size(), MAX_SESSIONS)));
    }

    static synchronized void deleteSession(String id) {
        List<Session> sessions = loadSessions();
        sessions.removeIf(saved -> saved.id().equals(id));
        writeSessions(sessions);
    }

    static synchronized void clearSessions() { writeSessions(List.of()); }

    private static void writeSessions(List<Session> sessions) {
        try {
            JSONArray json = new JSONArray();
            for (Session s : sessions) json.put(s.toJson());
            write(SESSIONS_FILE, json.toString());
        } catch (JSONException ex) {
            Logger.printException(() -> "writeSessions failure", ex);
        }
    }

    static synchronized List<Playlist> loadPlaylists() {
        List<Playlist> playlists = new ArrayList<>();
        for (JSONObject p : JsonUtils.objects(readArray(PLAYLISTS_FILE))) playlists.add(Playlist.fromJson(p));
        return playlists;
    }

    static synchronized void savePlaylist(Playlist playlist) {
        List<Playlist> playlists = loadPlaylists();
        playlists.remove(playlist);
        playlists.add(0, playlist);
        writePlaylists(playlists);
    }

    static synchronized void deletePlaylist(Playlist playlist) {
        List<Playlist> playlists = loadPlaylists();
        playlists.remove(playlist);
        writePlaylists(playlists);
    }

    private static void writePlaylists(List<Playlist> playlists) {
        try {
            JSONArray json = new JSONArray();
            for (Playlist p : playlists) json.put(p.toJson());
            write(PLAYLISTS_FILE, json.toString());
        } catch (JSONException ex) {
            Logger.printException(() -> "writePlaylists failure", ex);
        }
    }

    private static File file(String name) { return new File(Utils.getContext().getFilesDir(), name); }

    @Nullable
    private static String read(String name) {
        File f = file(name);
        if (!f.exists()) return null;
        try { return StreamUtils.readText(f); }
        catch (IOException ex) { Logger.printException(() -> "Could not read: " + name, ex); return null; }
    }

    private static JSONObject readObject(String name) {
        String text = read(name);
        if (text == null) return new JSONObject();
        try { return new JSONObject(text); }
        catch (JSONException ex) { Logger.printException(() -> "Invalid file: " + name, ex); return new JSONObject(); }
    }

    private static JSONArray readArray(String name) {
        String text = read(name);
        if (text == null) return new JSONArray();
        try { return new JSONArray(text); }
        catch (JSONException ex) { Logger.printException(() -> "Invalid file: " + name, ex); return new JSONArray(); }
    }

    private static void write(String name, String text) {
        try { StreamUtils.writeText(file(name), text); }
        catch (IOException ex) { Logger.printException(() -> "Could not write: " + name, ex); }
    }
}
