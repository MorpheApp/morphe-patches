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
import java.time.LocalDate;
import java.util.ArrayList;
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
 * Memories, chats and saved playlists, as JSON files of the app.
 */
final class AskMusicStore {

    private static final int MAX_MEMORIES = 40;
    /** Notes of one day before they are merged into the memories. */
    private static final int MAX_NOTES_BEFORE_MERGE = 8;
    private static final int MAX_SESSIONS = 25;

    private static final String MEMORY_FILE = "ask_music_memory.json";
    private static final String SESSIONS_FILE = "ask_music_chats.json";
    private static final String PLAYLISTS_FILE = "ask_music_playlists.json";

    private AskMusicStore() {
    }

    // Memory.

    /**
     * @param summary   Summary of the memories, written by the AI.
     * @param memories  Lasting tastes, which the user saved or the AI merged from the notes.
     * @param notes     Tastes the AI noticed in the chats since then.
     * @param notesDate Day of the first note, or an empty string if there are none.
     */
    record Memory(String summary, List<String> memories, List<String> notes, String notesDate) {
        boolean isEmpty() {
            return summary.isEmpty() && memories.isEmpty() && notes.isEmpty();
        }

        /**
         * @return The memories and the notes, the latest last.
         */
        List<String> all() {
            List<String> all = new ArrayList<>(memories);
            all.addAll(notes);
            return all;
        }

        boolean contains(String memory) {
            String key = toKey(memory);
            for (String saved : all()) {
                if (toKey(saved).equals(key)) return true;
            }
            return false;
        }

        boolean shouldMergeNotes(String today) {
            return !notes.isEmpty() && (notes.size() >= MAX_NOTES_BEFORE_MERGE || !notesDate.equals(today));
        }

        /**
         * @return The memory as text for the prompt, or an empty string if there is none.
         */
        String toPrompt() {
            StringBuilder text = new StringBuilder();
            if (!summary.isEmpty()) text.append("Summary: ").append(summary).append('\n');
            for (String memory : all()) text.append("- ").append(memory).append('\n');
            return text.toString().trim();
        }
    }

    static synchronized Memory loadMemory() {
        JSONObject json = readObject(MEMORY_FILE);
        return new Memory(json.optString("summary"), JsonUtils.strings(json.optJSONArray("memories")),
                JsonUtils.strings(json.optJSONArray("notes")), json.optString("notesDate"));
    }

    private static void saveMemory(Memory memory) {
        try {
            write(MEMORY_FILE, new JSONObject()
                    .put("summary", memory.summary())
                    .put("memories", new JSONArray(memory.memories()))
                    .put("notes", new JSONArray(memory.notes()))
                    .put("notesDate", memory.notesDate()).toString());
        } catch (JSONException ex) {
            Logger.printException(() -> "saveMemory failure", ex);
        }
    }

    /**
     * Adds a memory of the user, unless it is already saved. The oldest memories are removed past the limit.
     */
    static synchronized void addMemory(String memory) {
        Memory saved = loadMemory();
        String trimmed = memory.trim();
        if (trimmed.isEmpty() || saved.contains(trimmed)) return;

        saveMemory(new Memory(saved.summary(), withLast(saved.memories(), trimmed), saved.notes(), saved.notesDate()));
    }

    /**
     * Adds a memory the AI noticed in a chat, unless it is already saved.
     */
    static synchronized void addNote(String note) {
        Memory saved = loadMemory();
        String trimmed = note.trim();
        if (trimmed.isEmpty() || saved.contains(trimmed)) return;

        saveMemory(new Memory(saved.summary(), saved.memories(), withLast(saved.notes(), trimmed),
                saved.notes().isEmpty() ? today() : saved.notesDate()));
    }

    private static List<String> withLast(List<String> memories, String memory) {
        List<String> added = new ArrayList<>(memories);
        added.add(memory);
        return added.subList(Math.max(0, added.size() - MAX_MEMORIES), added.size());
    }

    /**
     * Replaces the memories and the notes with the ones the AI merged.
     *
     * @param before The memory that was merged.
     * @return False if nothing was merged, or the memory was changed since then.
     */
    static synchronized boolean saveMergedNotes(Memory before, String summary, List<String> merged) {
        if (merged.isEmpty() || !loadMemory().equals(before)) return false;

        saveMemory(new Memory(summary.trim().isEmpty() ? before.summary() : summary.trim(),
                merged.subList(0, Math.min(merged.size(), MAX_MEMORIES)), List.of(), ""));
        return true;
    }

    static synchronized void removeMemory(String memory) {
        Memory saved = loadMemory();
        List<String> memories = new ArrayList<>(saved.memories());
        List<String> notes = new ArrayList<>(saved.notes());
        if (!memories.remove(memory)) notes.remove(memory);
        saveMemory(new Memory(saved.summary(), memories, notes, notes.isEmpty() ? "" : saved.notesDate()));
    }

    static synchronized void saveSummary(String summary) {
        Memory saved = loadMemory();
        saveMemory(new Memory(summary.trim(), saved.memories(), saved.notes(), saved.notesDate()));
    }

    static synchronized void clearMemory() {
        saveMemory(new Memory("", List.of(), List.of(), ""));
    }

    static String today() {
        return LocalDate.now().toString();
    }

    /**
     * @return The memory without the words that change with each wording, such as "User likes jazz songs".
     */
    private static String toKey(String memory) {
        return memory.toLowerCase(Locale.ROOT)
                .replaceAll("^(?:the )?(?:user|i) (?:likes?|enjoys?|loves?|prefers?|listens? to|is a fan of) ", "")
                .replaceAll(" (?:songs?|music|tracks?|artists?)[.!]?$", "")
                .replaceAll("[^\\p{L}\\p{N}]+", " ")
                .trim();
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
        for (JSONObject session : JsonUtils.objects(json)) {
            sessions.add(Session.fromJson(session));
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
        for (JSONObject playlist : JsonUtils.objects(json)) {
            playlists.add(Playlist.fromJson(playlist));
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
            return StreamUtils.readText(file);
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
            StreamUtils.writeText(file(name), text);
        } catch (IOException ex) {
            Logger.printException(() -> "Could not write: " + name, ex);
        }
    }
}
