/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6285
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.askmusic;

import static app.morphe.extension.shared.StringRef.str;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.music.patches.SoundFxDialog;
import app.morphe.extension.music.patches.SoundFxEngine;
import app.morphe.extension.music.patches.SoundFxProfile;
import app.morphe.extension.music.patches.askmusic.AskMusicData.LyricsCard;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Playlist;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Reply;
import app.morphe.extension.music.patches.askmusic.AskMusicData.SoundCard;
import app.morphe.extension.music.patches.askmusic.AskMusicData.SoundSetting;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Track;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Turn;
import app.morphe.extension.music.patches.askmusic.AskMusicPlaylists.SearchHit;
import app.morphe.extension.music.patches.askmusic.AskMusicStore.Memory;
import app.morphe.extension.music.patches.lyrics.LyricsManager;
import app.morphe.extension.music.patches.lyrics.LyricsMatch;
import app.morphe.extension.music.patches.lyrics.LyricsProviders;
import app.morphe.extension.music.patches.lyrics.derive.LyricsAiEndpointConfig;
import app.morphe.extension.music.patches.lyrics.derive.LyricsAiEndpointConfig.Feature;
import app.morphe.extension.music.patches.lyrics.derive.OpenAIClient;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.requests.LyricsProvider;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.music.shared.metadata.MetadataRules;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.requests.UrlEncoding;
import app.morphe.extension.shared.utils.JsonUtils;

/**
 * Asks the AI endpoint of Ask Music, with the song that is playing and what YouTube Music and the
 * lyrics providers find.
 */
final class AskMusicClient {

    /** Turns of the chat sent with each message. */
    private static final int MAX_CONTEXT_TURNS = 8;
    /** Characters of lyrics sent to the AI, enough for the meaning of a song. */
    private static final int MAX_LYRICS_CHARACTERS = 3500;

    private static final int MIN_TRACKS = 5;
    private static final int MAX_TRACKS = 30;

    /** Gives the title and channel of a video without an API key. */
    private static final String OEMBED_URL = "https://www.youtube.com/oembed?format=json&url=";
    private static final String YOUTUBE_WATCH_URL = "https://www.youtube.com/watch?v=";
    private static final int OEMBED_TIMEOUT_MILLISECONDS = 4_000;

    private static final String LOOKUP_PROMPT = """
            You help a music assistant look things up before it replies.
            Read the conversation and the attached image, if any, and answer with only a JSON object:
            {"searches": [""], "altSearch": "", "includeVideos": false, "lyricsTitle": "", "lyricsArtist": ""}
            - searches: up to 10 short YouTube Music searches (2 to 6 words each, in the common romanized \
            spelling, with typos fixed) that find the songs, artists, albums, movies or shows the latest message \
            is about, or lines of lyrics it quotes. For a list of songs in the text or the image, one \
            "Title Artist" for each song. For a topic, a mood or an actor, searches of it and of songs that fit. \
            Use the song that is playing for "this song". Empty if nothing needs to be looked up, \
            such as for a greeting.
            - altSearch: a shorter search to try if the others find nothing, such as when they use an \
            uncommon spelling, or empty.
            - includeVideos: true for theme songs of movies or shows, soundtracks, covers and live versions, \
            which can be videos instead of songs. False for other songs.
            - lyricsTitle, lyricsArtist: the song whose lyrics or meaning the latest message asks for, \
            or empty.
            """;

    private static final String CHAT_PROMPT = """
            You are AskMusic, your user's personal music assistant on YouTube Morphe, built by a Morphe developer. Now: %s.
            Reply naturally in the language of the user (avoid stiff or overly formal phrasing). Never use emojis.
            Introduce yourself briefly (e.g., "I'm AskMusic, your personal Music assistant on YouTube Morphe." in the user's language) ONLY when First turn is yes and the user greets you, or whenever the user explicitly asks who you are. Never repeat your introduction in follow-up messages.
            Mention your developer ONLY if the user explicitly asks who created or developed you/these features: credit a Morphe developer (never claim Google built or integrated this app or its abilities).
            Never invent songs, artists or lyrics: \
            songs must exist and be on YouTube Music. Prefer the YouTube Music results below.
            Answer with only a JSON object:
            {"message": "", "mode": "chat", "playlistTitle": "", "playlistDescription": "", \
            "tracks": [{"title": "", "artist": "", "videoId": ""}], \
            "questions": [{"question": "", "options": [""]}], \
            "lyricsMeaning": "", "showMeaningFirst": false, "memory": ""}
            mode is one of:
            - chat: greetings, questions, facts, sound changes, or when the details are still too vague \
            after asking. tracks is empty. After a few turns, offer a playlist for the mood or the time of day.
            - clarify: the user describes a song they do not remember with only broad clues. tracks is empty, \
            and questions has 1 or 2 short multiple choice questions with 3 or 4 options, \
            the last one meaning "Not sure". Never guess from the memory of the user.
            - single_track: the user names a song, or gives clues or lyrics that identify one song. \
            tracks has that song, and message asks if it is the one.
            - playlist: the user asks for a playlist, a mix or several songs, or agrees to one. \
            tracks has %d songs unless the user asks for another number.
            videoId of a track is the exact videoId of the matching YouTube Music result below, or empty \
            if none matches. Songs without one are searched, and removed if they are not on YouTube Music.
            When lyrics are given below, mode is chat, message is a short introduction, lyricsMeaning explains \
            the lyrics, and showMeaningFirst is true if the user asked for the meaning.
            memory is one short new fact about the lasting tastes of the user (artist, language, genre or rule) \
            that is not in the memory below, or empty, such as for a mood of the moment or a search.
            """;

    private static final String MERGE_NOTES_PROMPT = """
            Merge these saved music tastes and the new notes about one user into one list of lasting tastes, \
            such as favorite artists, languages, genres and rules. Keep every lasting taste. Remove duplicates, \
            moods of a moment and requests for a single song.
            Answer with only a JSON object: {"summary": "at most 2 short sentences", "memories": ["short item"]}
            """;
    /** Time before the notes are merged again after it failed. */
    private static final long MERGE_NOTES_RETRY_MILLISECONDS = TimeUnit.HOURS.toMillis(1);

    /** Added to the chat prompt if the Sound Studio of Smart loudness control can be used. */
    private static final String SOUND_FX_PROMPT = """
            Also add "soundFx": {"action": "none"} to the JSON object, for the Sound Studio effects. \
            action is "apply" only when the user asks to change the sound, such as the equalizer, bass, \
            beat, vocals, reverb, drive, a genre, panoramic or 8D audio or the speed, \
            or "reset" to turn the effects off. Change the current effects below for relative changes. \
            With "apply", add only the fields to change: \
            track ("Title - Artist" of the song the sound is for: the song you picked, Playing now, or ""), \
            preset (one of %s), \
            eq (10 dB values -12 to 12 for 31, 62, 125, 250, 500, 1k, 2k, 4k, 8k and 16k Hz), bass (dB 0 to 12), \
            megaBass, beatBlast (70 to 100 makes the beat louder than the vocals), vocalClarity, \
            pano360 (boolean), panoWidth, reverb, drive, room (all percentages 0 to 100), \
            speed (%.2f to %.2f), pitchFollows (boolean), 8d (boolean, works with any preset), \
            8dMode (0 around the head, 1 ear to ear), 8dAmt (0 to 100), 8dTpm (turns per minute %.0f to %.0f), \
            8dBassCenter (boolean).
            """;

    /** Fields of the sound effects. Fields of 8D do not make the preset custom. */
    private static final String[] SOUND_FX_EFFECT_KEYS = {"eq", "bass", "megaBass", "beatBlast", "vocalClarity",
            "pano360", "panoWidth", "reverb", "drive", "room", "speed", "pitchFollows"};
    private static final String[] SOUND_FX_8D_KEYS = {"8d", "8dMode", "8dAmt", "8dTpm", "8dHeight",
            "8dBassCenter", "8dRev"};

    private static final String SUMMARY_PROMPT = """
            Summarize the music tastes of the user in 2 short sentences of plain text, from these notes:
            """;

    /** Last song found by {@link #playingTrack()}. */
    @Nullable
    private static volatile Track cachedTrack;

    private static volatile long nextNotesMergeTime;

    private AskMusicClient() {
    }

    /**
     * @return True if the AI endpoint is set up.
     */
    static boolean isConfigured() {
        LyricsAiEndpointConfig.Endpoint endpoint = LyricsAiEndpointConfig.effective(Feature.ASK_MUSIC);
        return !endpoint.baseUrl().trim().isEmpty() && !endpoint.model().trim().isEmpty();
    }

    /**
     * Replies to the last turn of the chat, which is a message of the user. Called on a background thread.
     */
    static Reply reply(List<Turn> chat, String memory) throws Exception {
        List<Turn> turns = chat.subList(Math.max(0, chat.size() - MAX_CONTEXT_TURNS), chat.size());
        String conversation = conversation(turns);
        Turn last = turns.get(turns.size() - 1);

        Track playing = playingTrack();
        String playingLine = playing == null ? "" : "\nPlaying now: " + playing.label()
                + " [videoId: " + playing.videoId() + "]" + AskMusicSmartDownloads.getTag(playing.videoId()) + "\n";

        JSONObject lookup = requestJson(LOOKUP_PROMPT + playingLine + "\nConversation:\n" + conversation, last.image());
        List<String> searches = JsonUtils.strings(lookup.optJSONArray("searches"));
        String altSearch = lookup.optString("altSearch").trim();
        boolean includeVideos = lookup.optBoolean("includeVideos");
        String lyricsTitle = lookup.optString("lyricsTitle").trim();
        String lyricsArtist = lookup.optString("lyricsArtist").trim();

        Future<List<SearchHit>> searchResults = searches.isEmpty() ? null : Utils.submitOnBackgroundThread(() -> {
            List<SearchHit> hits = AskMusicPlaylists.search(searches, includeVideos);
            return hits.isEmpty() && !altSearch.isEmpty()
                    ? AskMusicPlaylists.search(List.of(altSearch), true)
                    : hits;
        });
        LyricsCard lyrics = lyricsTitle.isEmpty() ? null : findLyrics(lyricsTitle, lyricsArtist, playing);

        int trackCount = Math.max(MIN_TRACKS, Math.min(MAX_TRACKS, Settings.ASK_MUSIC_TRACK_COUNT.get()));
        String now = new SimpleDateFormat("EEEE yyyy-MM-dd HH:mm", Locale.US).format(new Date());
        StringBuilder prompt = new StringBuilder(String.format(Locale.US, CHAT_PROMPT, now, trackCount));
        prompt.append(playingLine);
        prompt.append(chat.size() == 1 ? "\nFirst turn: yes\n" : "\nFirst turn: no\n");
        if (SoundFxEngine.isAvailable()) prompt.append(soundFxPrompt());
        List<String> searchedTexts = new ArrayList<>(searches);
        searchedTexts.add(last.text());
        prompt.append(AskMusicSmartDownloads.getPrompt(searchedTexts));
        if (!memory.isEmpty()) {
            prompt.append("\nMemory of the user, only for their tastes:\n").append(memory).append('\n');
        }

        // The AI can only pick the video IDs it was given.
        Map<String, Track> songs = new HashMap<>();
        List<SearchHit> results = searchResults == null ? List.of() : getQuietly(searchResults);
        if (!results.isEmpty()) {
            prompt.append("\nYouTube Music results, which can be unrelated:\n");
            for (SearchHit hit : results) {
                prompt.append("- ").append(hit.promptLine())
                        .append(AskMusicSmartDownloads.getTag(hit.videoId())).append('\n');
                songs.put(hit.videoId(), hit.toTrack());
            }
        }
        if (playing != null) songs.put(playing.videoId(), playing);
        if (lyrics != null) {
            prompt.append("\nLyrics of ").append(lyrics.title()).append(" by ").append(lyrics.artist())
                    .append(":\n").append(clip(lyrics.lyrics(), MAX_LYRICS_CHARACTERS)).append('\n');
        } else if (!lyricsTitle.isEmpty()) {
            prompt.append("\nNo lyrics of ").append(lyricsTitle)
                    .append(" were found. Do not write any lyrics, and say they were not found.\n");
        }
        prompt.append("\nConversation:\n").append(conversation);

        JSONObject json = requestJson(prompt.toString(), last.image());
        Reply reply = Reply.fromJson(json);

        final boolean hasPickedSongs = !reply.playlist().tracks().isEmpty();
        List<Track> tracks = AskMusicPlaylists.verify(reply.playlist().tracks(), songs, includeVideos);
        reply = hasPickedSongs && tracks.isEmpty()
                // The message is about the songs that do not exist.
                ? new Reply(str("morphe_music_ask_music_not_found"), AskMusicData.MODE_CHAT,
                        new Playlist("", "", tracks), List.of(), reply.lyrics(), reply.soundCard(), reply.memory())
                : reply.withTracks(tracks);

        // Only changes that were applied show a card.
        reply = reply.withSoundCard(applySoundFx(json.optJSONObject("soundFx"), tracks, playing));
        AskMusicSmartDownloads.apply(json.optJSONObject("smartDownloads"), tracks, hasPickedSongs, playing, songs);

        if (lyrics != null) {
            reply = reply.withLyrics(new LyricsCard(lyrics.title(), lyrics.artist(), lyrics.provider(),
                    lyrics.lyrics(), json.optString("lyricsMeaning").trim(), json.optBoolean("showMeaningFirst")));
        }
        return reply;
    }

    private static String soundFxPrompt() {
        StringBuilder presets = new StringBuilder();
        for (String preset : SoundFxProfile.PRESETS) {
            if (presets.length() > 0) presets.append(", ");
            presets.append('"').append(preset).append('"');
        }
        String prompt = String.format(Locale.US, SOUND_FX_PROMPT, presets,
                SoundFxProfile.MIN_SPEED, SoundFxProfile.MAX_SPEED,
                SoundFxProfile.MIN_TURNS_PER_MINUTE, SoundFxProfile.MAX_TURNS_PER_MINUTE);

        SoundFxProfile profile = SoundFxEngine.getProfile();
        try {
            return prompt + "\nCurrent sound effects: " + (profile.enabled ? profile.toJson().toString() : "off") + '\n';
        } catch (JSONException ex) {
            Logger.printException(() -> "soundFxPrompt failure", ex);
            return prompt;
        }
    }

    private static boolean hasAny(JSONObject json, String[] keys) {
        for (String key : keys) {
            if (json.has(key)) return true;
        }
        return false;
    }

    /**
     * Applies the sound effects of a reply. Called on a background thread.
     *
     * @return The card of the changes, or null if nothing was changed.
     */
    @Nullable
    private static SoundCard applySoundFx(@Nullable JSONObject fx, List<Track> tracks, @Nullable Track playing) {
        if (fx == null || !SoundFxEngine.isAvailable()) return null;

        SoundFxProfile profile = SoundFxEngine.getProfile();
        List<SoundSetting> changes = new ArrayList<>();
        switch (fx.optString("action").trim().toLowerCase(Locale.US)) {
            case "apply" -> changeSoundFx(fx, profile, changes);
            case "reset" -> {
                profile.resetToFlat();
                profile.enabled = false;
                changes.add(new SoundSetting(str("morphe_music_sound_studio_effects"),
                        str("morphe_music_sound_studio_off")));
            }
            default -> {
                return null;
            }
        }
        Utils.runOnMainThread(() -> SoundFxEngine.applyAndSave(profile));

        String track = fx.optString("track").trim();
        if (track.isEmpty()) {
            // The playing song can have changed while the reply was written.
            Track song = tracks.size() == 1 ? tracks.get(0) : playingTrack();
            if (song == null) song = playing;
            if (song != null) track = song.label();
        }
        return new SoundCard(track, changes);
    }

    private static void changeSoundFx(JSONObject fx, SoundFxProfile profile, List<SoundSetting> changes) {
        final boolean presetApplied = profile.applyPreset(fx.optString("preset").trim());
        if (presetApplied) {
            changes.add(new SoundSetting(str("morphe_music_sound_studio_presets"),
                    SoundFxDialog.presetName(profile.preset)));
        }

        // The preset and the switch are not changed by these.
        fx.remove("preset");
        fx.remove("enabled");
        profile.readJson(fx);
        profile.enabled = true;
        profile.sanitize();
        if (!presetApplied && hasAny(fx, SOUND_FX_EFFECT_KEYS)) {
            profile.preset = SoundFxProfile.PRESET_CUSTOM;
        }
        if (!profile.eightDEnabled && SoundFxProfile.PRESET_8D.equals(profile.preset)) {
            profile.preset = SoundFxProfile.PRESET_FLAT;
        }

        if (fx.has("eq")) {
            changes.add(new SoundSetting(str("morphe_music_sound_studio_equalizer"),
                    str("morphe_music_sound_studio_changed")));
        }
        if (fx.has("pano360") || fx.has("panoWidth")) {
            changes.add(new SoundSetting(str("morphe_music_sound_studio_panoramic"), profile.panoramic360
                    ? SoundFxDialog.percent(profile.panoramicWidthPct)
                    : str("morphe_music_sound_studio_off")));
        }
        if (fx.has("bass")) {
            changes.add(new SoundSetting(str("morphe_music_sound_studio_sub_bass"),
                    SoundFxDialog.bassText(profile.bassDb)));
        }
        addPercentChange(fx, changes, "megaBass", "morphe_music_sound_studio_mega_bass", profile.megaBassPct);
        addPercentChange(fx, changes, "beatBlast", "morphe_music_sound_studio_beat_blast", profile.beatBlastPct);
        addPercentChange(fx, changes, "vocalClarity", "morphe_music_sound_studio_vocal_clarity", profile.vocalClarityPct);
        addPercentChange(fx, changes, "reverb", "morphe_music_sound_studio_reverb", profile.reverbPct);
        addPercentChange(fx, changes, "drive", "morphe_music_sound_studio_drive", profile.drivePct);
        addPercentChange(fx, changes, "room", "morphe_music_sound_studio_8d_room", profile.roomPct);
        if (fx.has("speed") || fx.has("pitchFollows")) {
            changes.add(new SoundSetting(str("morphe_music_sound_studio_speed"),
                    SoundFxDialog.speedText(profile.speed)));
        }
        if (hasAny(fx, SOUND_FX_8D_KEYS)) {
            changes.add(new SoundSetting(str("morphe_music_sound_studio_8d"), profile.eightDEnabled
                    ? SoundFxDialog.eightDModeName(profile.eightDMode)
                    : str("morphe_music_sound_studio_off")));
        }
        if (changes.isEmpty()) {
            changes.add(new SoundSetting(str("morphe_music_sound_studio_effects"),
                    str("morphe_music_sound_studio_on")));
        }
    }

    private static void addPercentChange(JSONObject fx, List<SoundSetting> changes, String key,
                                         String nameKey, int value) {
        if (fx.has(key)) changes.add(new SoundSetting(str(nameKey), SoundFxDialog.percent(value)));
    }

    /**
     * @return Summary of the memories of the user. Called on a background thread.
     */
    static String summarize(List<String> memories) throws IOException {
        return request(SUMMARY_PROMPT + String.join("\n", memories), null).trim();
    }

    /**
     * Merges the notes of the last chats into the memories, if there are enough of them or they are
     * of another day. Called on a background thread.
     */
    static void mergeNotes() {
        Memory memory = AskMusicStore.loadMemory();
        final long now = System.currentTimeMillis();
        if (!memory.shouldMergeNotes(AskMusicStore.today()) || now < nextNotesMergeTime) return;
        nextNotesMergeTime = now + MERGE_NOTES_RETRY_MILLISECONDS;

        try {
            JSONObject merged = requestJson(MERGE_NOTES_PROMPT
                    + "\nSaved tastes:\n" + String.join("\n", memory.memories())
                    + "\nNew notes:\n" + String.join("\n", memory.notes()), null);
            if (AskMusicStore.saveMergedNotes(memory, merged.optString("summary"),
                    JsonUtils.strings(merged.optJSONArray("memories")))) {
                nextNotesMergeTime = 0;
            }
        } catch (Exception ex) {
            Logger.printInfo(() -> "Could not merge the notes", ex);
        }
    }

    /**
     * @return The song that is playing, found from its video. Not from the lyrics, which can still be
     *         of the previous song. Null if nothing is playing or the video is not found.
     */
    @Nullable
    private static Track playingTrack() {
        String videoId = VideoInformation.getVideoId();
        if (videoId.isEmpty()) return null;

        Track cached = cachedTrack;
        if (cached != null && videoId.equals(cached.videoId())) return cached;

        try {
            HttpURLConnection connection = Requester.openConnection(OEMBED_URL
                    + UrlEncoding.encode(YOUTUBE_WATCH_URL + videoId));
            connection.setConnectTimeout(OEMBED_TIMEOUT_MILLISECONDS);
            connection.setReadTimeout(OEMBED_TIMEOUT_MILLISECONDS);
            JSONObject video = Requester.parseJSONObjectAndDisconnect(connection);
            String title = video.optString("title").trim();
            // Songs are uploaded to the "Artist - Topic" channel.
            String artist = MetadataRules.removeArtistClutter(video.optString("author_name")).trim();
            if (!title.isEmpty()) {
                Track track = new Track(title, artist, videoId);
                cachedTrack = track;
                return track;
            }
        } catch (Exception ex) {
            Logger.printInfo(() -> "Could not find the playing video: " + videoId, ex);
        }
        return null;
    }

    /**
     * @param playing The song that is playing, whose lyrics are used if it is the song asked for.
     * @return Lyrics of the first provider that finds the song, in the order of the lyrics settings,
     *         or null if none does.
     */
    @Nullable
    private static LyricsCard findLyrics(String title, String artist, @Nullable Track playing) {
        if (playing != null && titlesMatch(playing.title(), title)) {
            Lyrics lyrics = LyricsManager.getInstance().getCurrentLyrics();
            String text = lyrics == null ? "" : text(lyrics);
            if (!text.isEmpty()) {
                return new LyricsCard(playing.title(), playing.artist(), lyrics.providerName(), text, "", false);
            }
        }

        TrackInfo track = new TrackInfo(title, artist, "", 0);
        for (LyricsProvider provider : LyricsProviders.searchableProviders(
                LyricsProviders.providersInOrder(Settings.LYRICS_SOURCE.get()))) {
            try {
                LyricsProvider.FetchResult result = provider.fetchBySearch(track);
                if (result == null || !LyricsMatch.isValidLyrics(result.lyrics(), track)) continue;
                // Without an artist, the title is enough.
                boolean matches = result.isHighMatch(track) || (artist.isEmpty()
                        && result.sourceTitle() != null && titlesMatch(result.sourceTitle(), title));
                if (!matches) continue;

                String text = text(result.lyrics());
                if (text.isEmpty()) continue;

                return new LyricsCard(
                        result.sourceTitle() == null ? title : result.sourceTitle(),
                        result.sourceArtist() == null ? artist : result.sourceArtist(),
                        provider.name(), text, "", false);
            } catch (Exception ex) {
                Logger.printInfo(() -> "Lyrics provider failed: " + provider.name(), ex);
            }
        }
        return null;
    }

    /**
     * @return True if one title contains the other, such as with an added "(Remastered)".
     */
    private static boolean titlesMatch(String title1, String title2) {
        String first = title1.toLowerCase(Locale.ROOT).trim();
        String second = title2.toLowerCase(Locale.ROOT).trim();
        return !first.isEmpty() && !second.isEmpty() && (first.contains(second) || second.contains(first));
    }

    private static String text(Lyrics lyrics) {
        StringBuilder text = new StringBuilder();
        for (LyricsLine line : lyrics.lines()) {
            String lineText = line.text() == null ? "" : line.text().trim();
            if (!lineText.isEmpty()) text.append(lineText).append('\n');
        }
        return text.toString().trim();
    }

    private static String conversation(List<Turn> turns) {
        StringBuilder text = new StringBuilder();
        for (Turn turn : turns) {
            Reply reply = turn.reply();
            if (reply == null) {
                text.append("User: ").append(turn.text());
                if (turn.image() != null) text.append(" [image attached]");
            } else {
                text.append("Ask Music: ").append(reply.message());
                for (Track track : reply.playlist().tracks()) text.append("\n  ").append(track.label());
            }
            text.append('\n');
        }
        return text.toString();
    }

    private static String request(String prompt, @Nullable String image) throws IOException {
        String response = OpenAIClient.request(LyricsAiEndpointConfig.effective(Feature.ASK_MUSIC), prompt, image);
        if (response == null) {
            String error = OpenAIClient.consumeLastError();
            throw new IOException(error == null ? "No response" : error);
        }
        return response;
    }

    private static JSONObject requestJson(String prompt, @Nullable String image) throws IOException, JSONException {
        String response = request(prompt, image);
        // Models can add text or a code block around the JSON.
        int start = response.indexOf('{');
        int end = response.lastIndexOf('}');
        if (start < 0 || end < start) throw new JSONException("No JSON in the response: " + response);
        JSONObject json = new JSONObject(response.substring(start, end + 1));
        // Models can answer null instead of an empty text.
        JsonUtils.removeNulls(json);
        return json;
    }

    private static <T> List<T> getQuietly(Future<List<T>> future) {
        try {
            return future.get();
        } catch (Exception ex) {
            Logger.printInfo(() -> "Search failed", ex);
            return List.of();
        }
    }

    private static String clip(String text, int maxLength) {
        return text.length() <= maxLength ? text : text.substring(0, maxLength) + "\n...";
    }
}
