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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import app.morphe.extension.music.patches.askmusic.AskMusicData.Playlist;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Session;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Memories, chats and saved playlists, as JSON files of the app.
 */
final class AskMusicStore {

    private static final int MAX_MEMORIES = 40;
    private static final int MAX_SESSIONS = 25;

    private static final String MEMORY_FILE = "ask_music_memory.json";
    private static final String SESSIONS_FILE = "ask_music_chats.json";
    private static final String PLAYLISTS_FILE = "ask_music_playlists.json";

    private AskMusicStore() {
    }

    // Memory.

    /**
     * @param summary   Summary of the memories, written by the AI.
     * @param memories  Tastes and facts the AI or the user saved.
     */
    record Memory(String summary, List<String> memories) {
        boolean isEmpty() {
            return summary.isEmpty() && memories.isEmpty();
        }

        /**
         * @return The memory as text for the prompt, or an empty string if there is none.
         */
        String toPrompt() {
            StringBuilder text = new StringBuilder();
            if (!summary.isEmpty()) text.append("Summary: ").append(summary).append('\n');
            for (String memory : memories) text.append("- ").append(memory).append('\n');
            return text.toString().trim();
        }
    }

    static synchronized Memory loadMemory() {
        JSONObject json = readObject(MEMORY_FILE);
        return new Memory(json.optString("summary"), AskMusicData.strings(json.optJSONArray("memories")));
    }

    private static void saveMemory(Memory memory) {
        try {
            write(MEMORY_FILE, new JSONObject()
                    .put("summary", memory.summary())
                    .put("memories", new JSONArray(memory.memories())).toString());
        } catch (JSONException ex) {
            Logger.printException(() -> "saveMemory failure", ex);
        }
    }

    /**
     * Adds a memory, unless it is already saved. The oldest memories are removed past the limit.
     */
    static synchronized void addMemory(String memory) {
        String trimmed = memory.trim();
        if (trimmed.isEmpty()) return;

        Memory saved = loadMemory();
        List<String> memories = new ArrayList<>(saved.memories());
        for (String existing : memories) {
            if (existing.toLowerCase(Locale.ROOT).equals(trimmed.toLowerCase(Locale.ROOT))) return;
        }
        memories.add(trimmed);
        while (memories.size() > MAX_MEMORIES) memories.remove(0);
        saveMemory(new Memory(saved.summary(), memories));
    }

    static synchronized void removeMemory(String memory) {
        Memory saved = loadMemory();
        List<String> memories = new ArrayList<>(saved.memories());
        memories.remove(memory);
        saveMemory(new Memory(saved.summary(), memories));
    }

    static synchronized void saveSummary(String summary) {
        saveMemory(new Memory(summary.trim(), loadMemory().memories()));
    }

    static synchronized void clearMemory() {
        saveMemory(new Memory("", List.of()));
    }

    // Chats.

    static String newSessionId() {
        return UUID.randomUUID().toString();
    }

    /**
     * @return The chats, the latest first.
     */
    static synchronized List<Session> loadSessions() {
        List<Session> sessions = new ArrayList<>();
        JSONArray json = readArray(SESSIONS_FILE);
        for (int i = 0; i < json.length(); i++) {
            JSONObject session = json.optJSONObject(i);
            if (session != null) sessions.add(Session.fromJson(session));
        }
        return sessions;
    }

    /**
     * Saves a chat as the latest. The oldest chats are removed past the limit.
     */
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

    static synchronized void clearSessions() {
        writeSessions(List.of());
    }

    private static void writeSessions(List<Session> sessions) {
        try {
            JSONArray json = new JSONArray();
            for (Session session : sessions) json.put(session.toJson());
            write(SESSIONS_FILE, json.toString());
        } catch (JSONException ex) {
            Logger.printException(() -> "writeSessions failure", ex);
        }
    }

    // Playlists.

    /**
     * @return The saved playlists, the latest first.
     */
    static synchronized List<Playlist> loadPlaylists() {
        List<Playlist> playlists = new ArrayList<>();
        JSONArray json = readArray(PLAYLISTS_FILE);
        for (int i = 0; i < json.length(); i++) {
            JSONObject playlist = json.optJSONObject(i);
            if (playlist != null) playlists.add(Playlist.fromJson(playlist));
        }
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
            for (Playlist playlist : playlists) json.put(playlist.toJson());
            write(PLAYLISTS_FILE, json.toString());
        } catch (JSONException ex) {
            Logger.printException(() -> "writePlaylists failure", ex);
        }
    }

    // Files.

    private static File file(String name) {
        return new File(Utils.getContext().getFilesDir(), name);
    }

    @Nullable
    private static String read(String name) {
        File file = file(name);
        if (!file.exists()) return null;
        try {
            return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            Logger.printException(() -> "Could not read: " + name, ex);
            return null;
        }
    }

    private static JSONObject readObject(String name) {
        String text = read(name);
        if (text == null) return new JSONObject();
        try {
            return new JSONObject(text);
        } catch (JSONException ex) {
            Logger.printException(() -> "Invalid file: " + name, ex);
            return new JSONObject();
        }
    }

    private static JSONArray readArray(String name) {
        String text = read(name);
        if (text == null) return new JSONArray();
        try {
            return new JSONArray(text);
        } catch (JSONException ex) {
            Logger.printException(() -> "Invalid file: " + name, ex);
            return new JSONArray();
        }
    }

    private static void write(String name, String text) {
        try {
            Files.write(file(name).toPath(), text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException ex) {
            Logger.printException(() -> "Could not write: " + name, ex);
        }
    }
}
