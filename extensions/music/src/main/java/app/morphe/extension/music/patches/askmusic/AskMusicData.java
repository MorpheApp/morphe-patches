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

import java.util.ArrayList;
import java.util.List;

/**
 * What a chat holds, saved as JSON in the same format the AI replies with.
 */
final class AskMusicData {

    static final String MODE_CHAT = "chat";
    static final String MODE_CLARIFY = "clarify";
    static final String MODE_PLAYLIST = "playlist";

    private AskMusicData() {
    }

    /**
     * @param videoId The YouTube Music result the AI picked, or empty to search the song.
     */
    record Track(String title, String artist, String videoId) {
        Track(String title, String artist) {
            this(title, artist, "");
        }

        /**
         * @return The search of the song on YouTube Music.
         */
        String query() {
            return artist.isEmpty() ? title : title + " " + artist;
        }

        String label() {
            return artist.isEmpty() ? title : title + " - " + artist;
        }

        JSONObject toJson() throws JSONException {
            JSONObject json = new JSONObject().put("title", title).put("artist", artist);
            if (!videoId.isEmpty()) json.put("videoId", videoId);
            return json;
        }

        @Nullable
        static Track fromJson(@Nullable JSONObject json) {
            if (json == null) return null;
            String title = json.optString("title").trim();
            return title.isEmpty() ? null
                    : new Track(title, json.optString("artist").trim(), json.optString("videoId").trim());
        }
    }

    record Playlist(String title, String description, List<Track> tracks) {
        JSONObject toJson() throws JSONException {
            return new JSONObject()
                    .put("title", title)
                    .put("description", description)
                    .put("tracks", tracksToJson(tracks));
        }

        static Playlist fromJson(JSONObject json) {
            return new Playlist(json.optString("title"), json.optString("description"),
                    tracksFromJson(json.optJSONArray("tracks")));
        }
    }

    record Question(String question, List<String> options) {
    }

    /**
     * Lyrics found by the lyrics providers, with their meaning written by the AI.
     */
    record LyricsCard(String title, String artist, String provider, String lyrics,
                      String meaning, boolean meaningFirst) {
        JSONObject toJson() throws JSONException {
            return new JSONObject()
                    .put("title", title)
                    .put("artist", artist)
                    .put("provider", provider)
                    .put("lyrics", lyrics)
                    .put("meaning", meaning)
                    .put("meaningFirst", meaningFirst);
        }

        @Nullable
        static LyricsCard fromJson(@Nullable JSONObject json) {
            if (json == null) return null;
            return new LyricsCard(json.optString("title"), json.optString("artist"),
                    json.optString("provider"), json.optString("lyrics"),
                    json.optString("meaning"), json.optBoolean("meaningFirst"));
        }
    }

    /**
     * Sound Studio effect that a reply changed, and its new value.
     */
    record SoundSetting(String name, String status) {
        JSONObject toJson() throws JSONException {
            return new JSONObject().put("name", name).put("status", status);
        }

        static SoundSetting fromJson(JSONObject json) {
            return new SoundSetting(json.optString("name"), json.optString("status"));
        }
    }

    /**
     * Sound Studio effects that a reply changed.
     *
     * @param trackLabel The song the effects were changed for, or empty.
     */
    record SoundCard(String trackLabel, List<SoundSetting> settings) {
        JSONObject toJson() throws JSONException {
            JSONArray settingsJson = new JSONArray();
            for (SoundSetting setting : settings) settingsJson.put(setting.toJson());
            return new JSONObject()
                    .put("trackLabel", trackLabel)
                    .put("settings", settingsJson);
        }

        @Nullable
        static SoundCard fromJson(@Nullable JSONObject json) {
            if (json == null) return null;
            List<SoundSetting> settings = new ArrayList<>();
            JSONArray settingsJson = json.optJSONArray("settings");
            for (int i = 0; settingsJson != null && i < settingsJson.length(); i++) {
                JSONObject setting = settingsJson.optJSONObject(i);
                if (setting != null) settings.add(SoundSetting.fromJson(setting));
            }
            return settings.isEmpty() ? null : new SoundCard(json.optString("trackLabel"), settings);
        }
    }

    record Reply(String message, String mode, Playlist playlist, List<Question> questions,
                 @Nullable LyricsCard lyrics, @Nullable SoundCard soundCard, String memory) {

        Reply withLyrics(@Nullable LyricsCard card) {
            return new Reply(message, mode, playlist, questions, card, soundCard, memory);
        }

        Reply withTracks(List<Track> tracks) {
            return new Reply(message, mode, new Playlist(playlist.title(), playlist.description(), tracks),
                    questions, lyrics, soundCard, memory);
        }

        Reply withSoundCard(@Nullable SoundCard card) {
            return new Reply(message, mode, playlist, questions, lyrics, card, memory);
        }

        JSONObject toJson() throws JSONException {
            JSONArray questionsJson = new JSONArray();
            for (Question question : questions) {
                questionsJson.put(new JSONObject()
                        .put("question", question.question())
                        .put("options", new JSONArray(question.options())));
            }
            JSONObject json = new JSONObject()
                    .put("message", message)
                    .put("mode", mode)
                    .put("playlistTitle", playlist.title())
                    .put("playlistDescription", playlist.description())
                    .put("tracks", tracksToJson(playlist.tracks()))
                    .put("questions", questionsJson)
                    .put("memory", memory);
            if (lyrics != null) json.put("lyrics", lyrics.toJson());
            if (soundCard != null) json.put("soundCard", soundCard.toJson());
            return json;
        }

        static Reply fromJson(JSONObject json) {
            List<Question> questions = new ArrayList<>();
            JSONArray questionsJson = json.optJSONArray("questions");
            for (int i = 0; questionsJson != null && i < questionsJson.length(); i++) {
                JSONObject question = questionsJson.optJSONObject(i);
                if (question == null) continue;
                List<String> options = strings(question.optJSONArray("options"));
                String text = question.optString("question").trim();
                if (!text.isEmpty() && !options.isEmpty()) questions.add(new Question(text, options));
            }

            String mode = json.optString("mode", MODE_CHAT);
            Playlist playlist = new Playlist(json.optString("playlistTitle"),
                    json.optString("playlistDescription"), tracksFromJson(json.optJSONArray("tracks")));
            return new Reply(json.optString("message").trim(), mode, playlist,
                    MODE_CLARIFY.equals(mode) ? questions : List.of(),
                    LyricsCard.fromJson(json.optJSONObject("lyrics")),
                    SoundCard.fromJson(json.optJSONObject("soundCard")),
                    json.optString("memory").trim());
        }
    }

    /**
     * @param image A JPEG image sent with the message as Base64, or null for none.
     *              Not saved, as it can be large.
     * @param reply The reply of the AI, or null for a message of the user.
     */
    record Turn(String text, @Nullable String image, @Nullable Reply reply) {
        boolean isUser() {
            return reply == null;
        }

        JSONObject toJson() throws JSONException {
            JSONObject json = new JSONObject().put("text", text);
            if (reply != null) json.put("reply", reply.toJson());
            return json;
        }

        static Turn fromJson(JSONObject json) {
            JSONObject reply = json.optJSONObject("reply");
            return new Turn(json.optString("text"), null, reply == null ? null : Reply.fromJson(reply));
        }
    }

    record Session(String id, String title, long updatedAt, List<Turn> turns) {
        JSONObject toJson() throws JSONException {
            JSONArray turnsJson = new JSONArray();
            for (Turn turn : turns) turnsJson.put(turn.toJson());
            return new JSONObject()
                    .put("id", id)
                    .put("title", title)
                    .put("updatedAt", updatedAt)
                    .put("turns", turnsJson);
        }

        static Session fromJson(JSONObject json) {
            List<Turn> turns = new ArrayList<>();
            JSONArray turnsJson = json.optJSONArray("turns");
            for (int i = 0; turnsJson != null && i < turnsJson.length(); i++) {
                JSONObject turn = turnsJson.optJSONObject(i);
                if (turn != null) turns.add(Turn.fromJson(turn));
            }
            return new Session(json.optString("id"), json.optString("title"),
                    json.optLong("updatedAt"), turns);
        }
    }

    static JSONArray tracksToJson(List<Track> tracks) throws JSONException {
        JSONArray json = new JSONArray();
        for (Track track : tracks) json.put(track.toJson());
        return json;
    }

    static List<Track> tracksFromJson(@Nullable JSONArray json) {
        List<Track> tracks = new ArrayList<>();
        for (int i = 0; json != null && i < json.length(); i++) {
            Track track = Track.fromJson(json.optJSONObject(i));
            if (track != null) tracks.add(track);
        }
        return tracks;
    }

    static List<String> strings(@Nullable JSONArray json) {
        List<String> strings = new ArrayList<>();
        for (int i = 0; json != null && i < json.length(); i++) {
            String value = json.optString(i).trim();
            if (!value.isEmpty()) strings.add(value);
        }
        return strings;
    }
}
