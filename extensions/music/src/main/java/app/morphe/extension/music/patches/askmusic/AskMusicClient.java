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

final class AskMusicClient {

    private static final int MAX_CONTEXT_TURNS = 8;
    private static final int MAX_SEARCH_RESULTS = 8;
    private static final int MAX_TOTAL_SEARCH_RESULTS = 20;
    private static final int MAX_LYRICS_CHARACTERS = 3500;
    private static final int MIN_TRACKS = 5;
    private static final int MAX_TRACKS = 30;
    private static final String OEMBED_URL = "https://www.youtube.com/oembed?format=json&url=";
    private static final String YOUTUBE_WATCH_URL = "https://www.youtube.com/watch?v=";
    private static final int OEMBED_TIMEOUT_MS = 4_000;
    private static final long MERGE_RETRY_MS = TimeUnit.HOURS.toMillis(1);

    private static final String LOOKUP_PROMPT = """
            Plan YouTube Music searches before replying (also read any attached image).
            Answer with only JSON:
            {"searches": [""], "altSearch": "", "includeVideos": false, "lyricsTitle": "", "lyricsArtist": ""}
            - searches: up to 10 short queries (2 to 6 words, romanized, typos fixed). For song lists \
            (in text or image), put each "Title Artist". For topics/moods/actors, add search queries plus \
            candidate songs. Use playing song for "this song". Empty for greetings.
            - altSearch: shorter fallback if searches return nothing, or empty.
            - includeVideos: true for movie/show themes, OSTs, covers, live versions; else false.
            - lyricsTitle, lyricsArtist: song whose lyrics/meaning is requested, or empty.
            """;

    private static final String CHAT_PROMPT = """
            You are AskMusic, your user's personal music assistant on YouTube Morphe, built by a Morphe developer. Now: %s.
            Reply naturally in the language of the user. Never use emojis.
            Introduce yourself briefly ONLY when First turn is yes and greeted, or asked who you are.
            Credit a Morphe developer ONLY if asked who built you.
            Never invent songs, artists or lyrics: prefer exact verified songs from YouTube Music results below.
            Answer with only JSON:
            {"message": "", "mode": "chat", "playlistTitle": "", "playlistDescription": "", \
            "tracks": [{"title": "", "artist": "", "videoId": ""}], \
            "questions": [{"question": "", "options": [""]}], \
            "lyricsMeaning": "", "showMeaningFirst": false, "memory": ""}
            mode:
            - chat: greetings, facts, sound changes, or vague requests (tracks empty).
            - clarify: broad song clues (tracks empty; 1-2 questions with 3-4 options, last "Not sure").
            - single_track: one identified song.
            - playlist: %d songs unless user asks for another count.
            videoId MUST match a YouTube Music result below, or empty if not listed (unverified tracks are checked \
            and dropped if they do not exist on YouTube Music).
            With lyrics below, mode is chat, lyricsMeaning explains them, showMeaningFirst if meaning was asked.
            memory: one short NEW lasting taste (artist, language, genre, rule) not already in memory, or empty.
            """;

    private static final String MERGE_NOTES_PROMPT = """
            Merge these saved music tastes and new notes into one list of lasting tastes \
            (artists, languages, genres, rules). Remove duplicates, temporary moods, and single-song requests.
            Answer with only JSON: {"summary": "at most 2 short sentences", "memories": ["short item"]}
            """;

    private static final String SOUND_FX_PROMPT = """
            Also add "soundFx": {"action": "none"} for Sound Studio effects. \
            action is "apply" only when user asks to change sound, or "reset" to turn off. \
            Fields: track ("Title - Artist"), preset (one of %s), \
            eq (10 dB values -12 to 12), bass (0 to 12), megaBass, beatBlast, vocalClarity, \
            pano360 (bool), panoWidth, reverb, drive, room (0 to 100), \
            speed (%.2f to %.2f), pitchFollows (bool), 8d (bool), 8dMode (0/1), 8dAmt (0 to 100), \
            8dTpm (%.0f to %.0f), 8dBassCenter (bool).
            """;

    private static final String[] SOUND_FX_EFFECT_KEYS = {"eq", "bass", "megaBass", "beatBlast", "vocalClarity",
            "pano360", "panoWidth", "reverb", "drive", "room", "speed", "pitchFollows"};
    private static final String[] SOUND_FX_8D_KEYS = {"8d", "8dMode", "8dAmt", "8dTpm", "8dHeight", "8dBassCenter", "8dRev"};
    private static final String SUMMARY_PROMPT = "Summarize the music tastes of the user in 2 short sentences of plain text:\n";

    @Nullable private static volatile Track cachedTrack;
    private static volatile long nextNotesMergeTime;

    private AskMusicClient() {}

    static boolean isConfigured() {
        LyricsAiEndpointConfig.Endpoint ep = LyricsAiEndpointConfig.effective(Feature.ASK_MUSIC);
        return !ep.baseUrl().trim().isEmpty() && !ep.model().trim().isEmpty();
    }

    static Reply reply(List<Turn> chat, String memory) throws IOException, JSONException {
        List<Turn> turns = chat.subList(Math.max(0, chat.size() - MAX_CONTEXT_TURNS), chat.size());
        String conversation = conversation(turns);
        Turn last = turns.get(turns.size() - 1);

        Track playing = playingTrack();
        String playingLine = playing == null ? "" : "\nPlaying now: " + playing.label()
                + " [videoId: " + playing.videoId() + "]" + AskMusicSmartDownloads.getTag(playing.videoId()) + "\n";

        JSONObject lookup = requestJson(LOOKUP_PROMPT + playingLine + "\nConversation:\n" + conversation, last.image());
        List<String> queries = new ArrayList<>(JsonUtils.strings(lookup.optJSONArray("searches")));
        String single = lookup.optString("search").trim();
        if (!single.isEmpty() && !queries.contains(single)) queries.add(0, single);
        String altSearch = lookup.optString("altSearch").trim();
        boolean includeVideos = lookup.optBoolean("includeVideos");
        String lyricsTitle = lookup.optString("lyricsTitle").trim();
        String lyricsArtist = lookup.optString("lyricsArtist").trim();

        Future<List<SearchHit>> searchFuture = queries.isEmpty() ? null : Utils.submitOnBackgroundThread(() -> {
            int perQuery = queries.size() == 1 ? MAX_SEARCH_RESULTS : (queries.size() <= 4 ? 4 : 2);
            List<SearchHit> hits = AskMusicPlaylists.searchParallel(queries, includeVideos, perQuery, MAX_TOTAL_SEARCH_RESULTS);
            return hits.isEmpty() && !altSearch.isEmpty()
                    ? AskMusicPlaylists.search(altSearch, true, MAX_SEARCH_RESULTS) : hits;
        });
        LyricsCard lyrics = lyricsTitle.isEmpty() ? null : findLyrics(lyricsTitle, lyricsArtist, playing);

        int trackCount = Math.max(MIN_TRACKS, Math.min(MAX_TRACKS, Settings.ASK_MUSIC_TRACK_COUNT.get()));
        String now = new SimpleDateFormat("EEEE yyyy-MM-dd HH:mm", Locale.US).format(new Date());
        StringBuilder prompt = new StringBuilder(String.format(Locale.US, CHAT_PROMPT, now, trackCount))
                .append(playingLine)
                .append(chat.size() == 1 ? "\nFirst turn: yes\n" : "\nFirst turn: no\n");
        if (SoundFxEngine.isAvailable()) prompt.append(soundFxPrompt());
        prompt.append(AskMusicSmartDownloads.getPrompt());

        List<String> localQueries = new ArrayList<>(queries);
        if (!last.text().isEmpty()) localQueries.add(last.text());
        prompt.append(AskMusicSmartDownloads.searchLocal(localQueries));
        if (!memory.isEmpty()) prompt.append("\nMemory of the user:\n").append(memory).append('\n');

        Map<String, Track> songs = new HashMap<>();
        List<SearchHit> results = searchFuture == null ? List.of() : getQuietly(searchFuture);
        if (!results.isEmpty()) {
            prompt.append("\nYouTube Music results (pick verified videoIds from here):\n");
            for (SearchHit hit : results) {
                prompt.append("- ").append(hit.promptLine()).append(AskMusicSmartDownloads.getTag(hit.videoId())).append('\n');
                songs.put(hit.videoId(), new Track(hit.title(), "", hit.videoId()));
            }
        }
        if (playing != null) songs.put(playing.videoId(), playing);
        if (lyrics != null) {
            prompt.append("\nLyrics of ").append(lyrics.title()).append(" by ").append(lyrics.artist())
                    .append(":\n").append(clip(lyrics.lyrics(), MAX_LYRICS_CHARACTERS)).append('\n');
        } else if (!lyricsTitle.isEmpty()) {
            prompt.append("\nNo lyrics of ").append(lyricsTitle).append(" were found. Do not invent lyrics.\n");
        }
        prompt.append("\nConversation:\n").append(conversation);

        JSONObject json = requestJson(prompt.toString(), last.image());
        Reply reply = Reply.fromJson(json);

        List<Track> rawTracks = reply.playlist().tracks();
        List<Track> tracks = AskMusicPlaylists.verifyTracksParallel(rawTracks, songs);
        reply = (!rawTracks.isEmpty() && tracks.isEmpty())
                ? new Reply(str("morphe_music_ask_music_not_found"), AskMusicData.MODE_CHAT,
                new Playlist("", "", List.of()), List.of(), reply.lyrics(), reply.soundCard(), reply.memory())
                : reply.withTracks(tracks);

        reply = reply.withSoundCard(applySoundFx(json.optJSONObject("soundFx"), tracks, playing));
        AskMusicSmartDownloads.apply(json.optJSONObject("smartDownloads"), tracks, playing, songs);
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
            return prompt;
        }
    }

    private static boolean hasAny(JSONObject json, String[] keys) {
        for (String key : keys) if (json.has(key)) return true;
        return false;
    }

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
                changes.add(new SoundSetting(str("morphe_music_sound_studio_effects"), str("morphe_music_sound_studio_off")));
            }
            default -> { return null; }
        }
        Utils.runOnMainThread(() -> SoundFxEngine.applyAndSave(profile));
        String track = fx.optString("track").trim();
        if (track.isEmpty()) {
            Track song = tracks.size() == 1 ? tracks.get(0) : playingTrack();
            if (song == null) song = playing;
            if (song != null) track = song.label();
        }
        return new SoundCard(track, changes);
    }

    private static void changeSoundFx(JSONObject fx, SoundFxProfile profile, List<SoundSetting> changes) {
        boolean presetApplied = profile.applyPreset(fx.optString("preset").trim());
        if (presetApplied) changes.add(new SoundSetting(str("morphe_music_sound_studio_presets"), SoundFxDialog.presetName(profile.preset)));
        fx.remove("preset");
        fx.remove("enabled");
        profile.readJson(fx);
        profile.enabled = true;
        profile.sanitize();
        if (!presetApplied && hasAny(fx, SOUND_FX_EFFECT_KEYS)) profile.preset = SoundFxProfile.PRESET_CUSTOM;
        if (!profile.eightDEnabled && SoundFxProfile.PRESET_8D.equals(profile.preset)) profile.preset = SoundFxProfile.PRESET_FLAT;

        if (fx.has("eq")) changes.add(new SoundSetting(str("morphe_music_sound_studio_equalizer"), str("morphe_music_sound_studio_changed")));
        if (fx.has("pano360") || fx.has("panoWidth")) {
            changes.add(new SoundSetting(str("morphe_music_sound_studio_panoramic"),
                    profile.panoramic360 ? SoundFxDialog.percent(profile.panoramicWidthPct) : str("morphe_music_sound_studio_off")));
        }
        if (fx.has("bass")) changes.add(new SoundSetting(str("morphe_music_sound_studio_sub_bass"), SoundFxDialog.bassText(profile.bassDb)));
        addPct(fx, changes, "megaBass", "morphe_music_sound_studio_mega_bass", profile.megaBassPct);
        addPct(fx, changes, "beatBlast", "morphe_music_sound_studio_beat_blast", profile.beatBlastPct);
        addPct(fx, changes, "vocalClarity", "morphe_music_sound_studio_vocal_clarity", profile.vocalClarityPct);
        addPct(fx, changes, "reverb", "morphe_music_sound_studio_reverb", profile.reverbPct);
        addPct(fx, changes, "drive", "morphe_music_sound_studio_drive", profile.drivePct);
        addPct(fx, changes, "room", "morphe_music_sound_studio_8d_room", profile.roomPct);
        if (fx.has("speed") || fx.has("pitchFollows")) {
            changes.add(new SoundSetting(str("morphe_music_sound_studio_speed"), SoundFxDialog.speedText(profile.speed)));
        }
        if (hasAny(fx, SOUND_FX_8D_KEYS)) {
            changes.add(new SoundSetting(str("morphe_music_sound_studio_8d"),
                    profile.eightDEnabled ? SoundFxDialog.eightDModeName(profile.eightDMode) : str("morphe_music_sound_studio_off")));
        }
        if (changes.isEmpty()) changes.add(new SoundSetting(str("morphe_music_sound_studio_effects"), str("morphe_music_sound_studio_on")));
    }

    private static void addPct(JSONObject fx, List<SoundSetting> changes, String key, String nameKey, int val) {
        if (fx.has(key)) changes.add(new SoundSetting(str(nameKey), SoundFxDialog.percent(val)));
    }

    static String summarize(List<String> memories) throws IOException {
        return request(SUMMARY_PROMPT + String.join("\n", memories), null).trim();
    }

    static void mergeNotes() {
        Memory memory = AskMusicStore.loadMemory();
        long now = System.currentTimeMillis();
        if (!memory.shouldMergeNotes(AskMusicStore.today()) || now < nextNotesMergeTime) return;
        nextNotesMergeTime = now + MERGE_RETRY_MS;
        try {
            JSONObject merged = requestJson(MERGE_NOTES_PROMPT
                    + "\nSaved tastes:\n" + String.join("\n", memory.memories())
                    + "\nNew notes:\n" + String.join("\n", memory.notes()), null);
            if (AskMusicStore.saveMergedNotes(memory, merged.optString("summary"),
                    JsonUtils.strings(merged.optJSONArray("memories")))) nextNotesMergeTime = 0;
        } catch (Exception ex) {
            Logger.printInfo(() -> "Could not merge the notes", ex);
        }
    }

    @Nullable
    private static Track playingTrack() {
        String videoId = VideoInformation.getVideoId();
        if (videoId.isEmpty()) return null;
        Track cached = cachedTrack;
        if (cached != null && videoId.equals(cached.videoId())) return cached;
        try {
            HttpURLConnection conn = Requester.openConnection(OEMBED_URL + UrlEncoding.encode(YOUTUBE_WATCH_URL + videoId));
            conn.setConnectTimeout(OEMBED_TIMEOUT_MS);
            conn.setReadTimeout(OEMBED_TIMEOUT_MS);
            JSONObject video = Requester.parseJSONObjectAndDisconnect(conn);
            String title = video.optString("title").trim();
            String artist = MetadataRules.removeArtistClutter(video.optString("author_name")).trim();
            if (!title.isEmpty()) {
                Track t = new Track(title, artist, videoId);
                cachedTrack = t;
                return t;
            }
        } catch (Exception ex) {
            Logger.printInfo(() -> "Could not find the playing video: " + videoId, ex);
        }
        return null;
    }

    @Nullable
    private static LyricsCard findLyrics(String title, String artist, @Nullable Track playing) {
        if (playing != null && titlesMatch(playing.title(), title)) {
            Lyrics lyrics = LyricsManager.getInstance().getCurrentLyrics();
            String text = lyrics == null ? "" : text(lyrics);
            if (!text.isEmpty()) return new LyricsCard(playing.title(), playing.artist(), lyrics.providerName(), text, "", false);
        }
        TrackInfo track = new TrackInfo(title, artist, "", 0);
        for (LyricsProvider provider : LyricsProviders.searchableProviders(LyricsProviders.providersInOrder(Settings.LYRICS_SOURCE.get()))) {
            try {
                LyricsProvider.FetchResult result = provider.fetchBySearch(track);
                if (result == null || !LyricsMatch.isValidLyrics(result.lyrics(), track)) continue;
                boolean matches = result.isHighMatch(track) || (artist.isEmpty()
                        && result.sourceTitle() != null && titlesMatch(result.sourceTitle(), title));
                if (!matches) continue;
                String text = text(result.lyrics());
                if (!text.isEmpty()) {
                    return new LyricsCard(result.sourceTitle() == null ? title : result.sourceTitle(),
                            result.sourceArtist() == null ? artist : result.sourceArtist(), provider.name(), text, "", false);
                }
            } catch (Exception ex) {
                Logger.printInfo(() -> "Lyrics provider failed: " + provider.name(), ex);
            }
        }
        return null;
    }

    private static boolean titlesMatch(String t1, String t2) {
        String a = t1.toLowerCase(Locale.ROOT).trim(), b = t2.toLowerCase(Locale.ROOT).trim();
        return !a.isEmpty() && !b.isEmpty() && (a.contains(b) || b.contains(a));
    }

    private static String text(Lyrics lyrics) {
        StringBuilder sb = new StringBuilder();
        for (LyricsLine line : lyrics.lines()) {
            String t = line.text() == null ? "" : line.text().trim();
            if (!t.isEmpty()) sb.append(t).append('\n');
        }
        return sb.toString().trim();
    }

    private static String conversation(List<Turn> turns) {
        StringBuilder sb = new StringBuilder();
        for (Turn turn : turns) {
            Reply reply = turn.reply();
            if (reply == null) {
                sb.append("User: ").append(turn.text());
                if (turn.image() != null) sb.append(" [image attached]");
            } else {
                sb.append("Ask Music: ").append(reply.message());
                for (Track t : reply.playlist().tracks()) sb.append("\n  ").append(t.label());
            }
            sb.append('\n');
        }
        return sb.toString();
    }

    private static String request(String prompt, @Nullable String image) throws IOException {
        String res = OpenAIClient.request(LyricsAiEndpointConfig.effective(Feature.ASK_MUSIC), prompt, image);
        if (res == null) {
            String err = OpenAIClient.consumeLastError();
            throw new IOException(err == null ? "No response" : err);
        }
        return res;
    }

    private static JSONObject requestJson(String prompt, @Nullable String image) throws IOException, JSONException {
        String res = request(prompt, image);
        int start = res.indexOf('{'), end = res.lastIndexOf('}');
        if (start < 0 || end < start) throw new JSONException("No JSON in the response: " + res);
        return new JSONObject(res.substring(start, end + 1));
    }

    private static <T> List<T> getQuietly(Future<List<T>> future) {
        try { return future.get(); }
        catch (Exception ex) { Logger.printInfo(() -> "Search failed", ex); return List.of(); }
    }

    private static String clip(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max) + "\n...";
    }
}
