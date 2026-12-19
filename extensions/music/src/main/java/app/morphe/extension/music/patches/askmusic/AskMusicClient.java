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

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Future;

import app.morphe.extension.music.patches.SoundFxEngine;
import app.morphe.extension.music.patches.askmusic.AskMusicData.LyricsCard;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Reply;
import app.morphe.extension.music.patches.askmusic.AskMusicData.SoundCard;
import app.morphe.extension.music.patches.askmusic.AskMusicData.SoundSetting;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Track;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Turn;
import app.morphe.extension.music.patches.askmusic.AskMusicPlaylists.SearchHit;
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
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;

/**
 * Asks the AI endpoint of Ask Music, with the song that is playing and what YouTube Music and the
 * lyrics providers find.
 */
final class AskMusicClient {

    /** Turns of the chat sent with each message. */
    private static final int MAX_CONTEXT_TURNS = 8;
    /** Search results of YouTube Music sent with a message. */
    private static final int MAX_SEARCH_RESULTS = 8;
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
            Read the conversation and answer with only a JSON object:
            {"search": "", "altSearch": "", "includeVideos": false, "lyricsTitle": "", "lyricsArtist": ""}
            - search: a short YouTube Music search (2 to 6 words, in the common romanized spelling, with \
            typos fixed) that finds the songs, artists, albums, movies or shows the latest message is about, \
            or lines of lyrics it quotes. Use the song that is playing for "this song". Empty if nothing \
            needs to be looked up, such as for a greeting or a general playlist request.
            - altSearch: a shorter search to try if the first finds nothing, such as when it uses an \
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
            songs must exist and be on YouTube Music.
            Answer with only a JSON object:
            {"message": "", "mode": "chat", "playlistTitle": "", "playlistDescription": "", \
            "tracks": [{"title": "", "artist": "", "videoId": ""}], \
            "questions": [{"question": "", "options": [""]}], \
            "lyricsMeaning": "", "showMeaningFirst": false, "memory": "", \
            "soundFx": {"action": "none"}}
            mode is one of:
            - chat: greetings, questions, facts, sound effect changes, or when the details are still too vague \
            after asking. tracks is empty. After a few turns, offer a playlist for the mood or the time of day.
            - clarify: the user describes a song they do not remember with only broad clues. tracks is empty, \
            and questions has 1 or 2 short multiple choice questions with 3 or 4 options, \
            the last one meaning "Not sure". Never guess from the memory of the user.
            - single_track: the user names a song, or gives clues or lyrics that identify one song. \
            tracks has that song, and message asks if it is the one.
            - playlist: the user asks for a playlist, a mix or several songs, or agrees to one. \
            tracks has %d songs unless the user asks for another number.
            videoId of a track is the exact videoId of the matching YouTube Music result below, or empty \
            if none matches.
            When lyrics are given below, mode is chat, message is a short introduction, lyricsMeaning explains \
            the lyrics, and showMeaningFirst is true if the user asked for the meaning.
            memory is one short new fact about the tastes of the user worth remembering, or empty.
            soundFx: use Current soundFx below for relative tweaks; include action="apply" ONLY when the user asks to tune sound/EQ/bass/reverb/drive/DJ vibe/\
            DeepField/360/panoramic/vocal clarity/jazz/pop/rock/CRL/vinyl/slowed+reverb/nightcore/speed/8D audio/beat blast, \
            or action="reset" to turn off effects. Fields when applying: \
            track ("Title - Artist" of the song tuned: use the song you chose/named when tuning a different song, Playing now when tuning the current song, or "" otherwise), \
            preset ("Flat"|"Beat blast"|"Panoramic 360°"|"Hi-Fi Live"|"Clear Vocal"|"Mega Bass"|"Bass boost"|"DJ Club"|\
            "Vinyl"|"Jazz"|"Pop"|"Rock"|"CRL"|"Slowed + reverb"|"Nightcore"|"8D"|"Custom"), \
            eq (10 dB values -12..12 for 31,62,125,250,500,1k,2k,4k,8k,16k Hz), bass (0..12), \
            megaBass (0..100), beatBlast (0..100, use 70..100 when beat/kick should hit louder than vocals; avoid deep cuts below -4dB at 125Hz), \
            vocalClarity (0..100), pano360 (bool), panoWidth (0..100), \
            reverb (0..100), drive (0..100), room (0..100), speed (0.5..1.6), pitchFollows (bool), \
            8d (bool, combinable with any preset), 8dMode (0=round,1=ear2ear), 8dAmt (0..100), 8dTpm (1..20), 8dBassCenter (bool).
            """;

    private static final String SUMMARY_PROMPT = """
            Summarize the music tastes of the user in 2 short sentences of plain text, from these notes:
            """;

    private static volatile String cachedVideoId = "";
    @Nullable
    private static volatile Track cachedTrack;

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
    static Reply reply(List<Turn> chat, String memory) throws IOException, JSONException {
        List<Turn> turns = chat.subList(Math.max(0, chat.size() - MAX_CONTEXT_TURNS), chat.size());
        String conversation = conversation(turns);
        Turn last = turns.get(turns.size() - 1);

        Track playing = playingTrack();
        String playingLine = playing == null ? "" : "\nPlaying now: " + playing.label()
                + " [videoId: " + playing.videoId() + "]\n";

        JSONObject lookup = requestJson(LOOKUP_PROMPT + playingLine + "\nConversation:\n" + conversation, null);
        String search = lookup.optString("search").trim();
        String altSearch = lookup.optString("altSearch").trim();
        boolean includeVideos = lookup.optBoolean("includeVideos");
        String lyricsTitle = lookup.optString("lyricsTitle").trim();
        String lyricsArtist = lookup.optString("lyricsArtist").trim();

        Future<List<SearchHit>> searchResults = search.isEmpty() ? null : Utils.submitOnBackgroundThread(() -> {
            List<SearchHit> hits = AskMusicPlaylists.search(search, includeVideos, MAX_SEARCH_RESULTS);
            return hits.isEmpty() && !altSearch.isEmpty()
                    ? AskMusicPlaylists.search(altSearch, true, MAX_SEARCH_RESULTS)
                    : hits;
        });
        LyricsCard lyrics = lyricsTitle.isEmpty() ? null : findLyrics(lyricsTitle, lyricsArtist, playing);

        int trackCount = Math.max(MIN_TRACKS, Math.min(MAX_TRACKS, Settings.ASK_MUSIC_TRACK_COUNT.get()));
        String now = new SimpleDateFormat("EEEE yyyy-MM-dd HH:mm", Locale.US).format(new Date());
        StringBuilder prompt = new StringBuilder(String.format(Locale.US, CHAT_PROMPT, now, trackCount));
        prompt.append(playingLine);
        prompt.append(chat.size() == 1 ? "\nFirst turn: yes\n" : "\nFirst turn: no\n");
        prompt.append(currentSoundState());
        if (!memory.isEmpty()) {
            prompt.append("\nMemory of the user, only for their tastes:\n").append(memory).append('\n');
        }

        // The AI can only pick the video IDs it was given.
        Set<String> videoIds = new HashSet<>();
        if (playing != null) videoIds.add(playing.videoId());
        List<SearchHit> results = searchResults == null ? List.of() : getQuietly(searchResults);
        if (!results.isEmpty()) {
            prompt.append("\nYouTube Music results for \"").append(search)
                    .append("\", which can be unrelated:\n");
            for (SearchHit hit : results) {
                prompt.append("- ").append(hit.promptLine()).append('\n');
                videoIds.add(hit.videoId());
            }
        }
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

        List<Track> tracks = new ArrayList<>();
        for (Track track : reply.playlist().tracks()) {
            tracks.add(videoIds.contains(track.videoId()) ? track : new Track(track.title(), track.artist()));
        }
        reply = reply.withTracks(tracks);

        // Prefer AI-selected soundFx.track, then single picked track, then fresh Playing now track.
        Track fallbackTrack = (tracks.size() == 1) ? tracks.get(0) : playingTrack();
        if (fallbackTrack == null) fallbackTrack = playing;
        SoundCard soundCard = applySoundFx(json.optJSONObject("soundFx"), fallbackTrack);
        if (soundCard != null) {
            reply = reply.withSoundCard(soundCard);
        }

        if (lyrics != null) {
            reply = reply.withLyrics(new LyricsCard(lyrics.title(), lyrics.artist(), lyrics.provider(),
                    lyrics.lyrics(), json.optString("lyricsMeaning").trim(), json.optBoolean("showMeaningFirst")));
        }
        return reply;
    }

    private static String currentSoundState() {
        SoundFxEngine.Profile p = SoundFxEngine.getProfile();
        if (!p.enabled) return "\nCurrent soundFx: OFF (preset=" + p.preset + ")\n";
        StringBuilder eq = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            if (i > 0) eq.append(',');
            eq.append(Math.round(p.eqDb[i] * 10f) / 10f);
        }
        return String.format(Locale.US,
                "\nCurrent soundFx: ON preset=%s eq=[%s] bass=%.1f megaBass=%d beatBlast=%d vocalClarity=%d pano360=%b(%d) reverb=%d drive=%d room=%d speed=%.2f pitchFollows=%b 8d=%b(mode=%d,amt=%d,tpm=%.1f,bassCenter=%b)\n",
                p.preset, eq, p.bassDb, p.megaBassPct, p.beatBlastPct, p.vocalClarityPct,
                p.panoramic360, p.panoramicWidthPct, p.reverbPct, p.drivePct, p.roomPct,
                p.speed, p.pitchFollows, p.eightDEnabled, p.eightDMode, p.eightDAmountPct,
                p.eightDTurnsPerMin, p.eightDBassCenter);
    }

    @Nullable
    private static SoundCard applySoundFx(@Nullable JSONObject fx, @Nullable Track playing) {
        if (fx == null) return null;
        String action = fx.optString("action", "none").trim().toLowerCase(Locale.US);
        if ("none".equals(action) || action.isEmpty()) return null;

        String aiTrack = fx.optString("track", "").trim();
        String trackLabel = !aiTrack.isEmpty() ? aiTrack : (playing != null ? playing.label() : "");
        List<SoundSetting> settingsList = new ArrayList<>();

        if ("reset".equals(action)) {
            SoundFxEngine.Profile p = SoundFxEngine.getProfile();
            SoundFxEngine.resetToFlat(p);
            p.enabled = false;
            Utils.runOnMainThread(() -> SoundFxEngine.applyAndSave(p));
            settingsList.add(new SoundSetting("Sound Effects", "Reset to Flat"));
            return new SoundCard(trackLabel, settingsList);
        }

        if ("apply".equals(action)) {
            SoundFxEngine.Profile p = SoundFxEngine.getProfile();
            String preset = fx.optString("preset", "").trim();
            if (!preset.isEmpty() && !"Custom".equalsIgnoreCase(preset)) {
                SoundFxEngine.applyPreset(p, preset);
                settingsList.add(new SoundSetting("Preset", preset));
            }
            p.enabled = true;

            if (fx.has("eq")) {
                JSONArray eq = fx.optJSONArray("eq");
                if (eq != null && eq.length() > 0) {
                    p.preset = preset.isEmpty() ? "Custom" : preset;
                    for (int i = 0; i < Math.min(10, eq.length()); i++) {
                        p.eqDb[i] = Math.max(-12f, Math.min(12f, (float) eq.optDouble(i, p.eqDb[i])));
                    }
                    settingsList.add(new SoundSetting("10-Band EQ", "Modified"));
                }
            }

            if (fx.has("pano360") || fx.has("panoWidth")) {
                if (fx.has("pano360")) p.panoramic360 = fx.optBoolean("pano360", p.panoramic360);
                if (fx.has("panoWidth")) p.panoramicWidthPct = Math.max(0, Math.min(100, fx.optInt("panoWidth", p.panoramicWidthPct)));
                if (p.panoramic360) {
                    settingsList.add(new SoundSetting("360° Panoramic", p.panoramicWidthPct + "% Width"));
                }
            }

            if (fx.has("megaBass") || fx.has("bass")) {
                if (fx.has("bass")) p.bassDb = Math.max(0f, Math.min(12f, (float) fx.optDouble("bass", p.bassDb)));
                if (fx.has("megaBass")) p.megaBassPct = Math.max(0, Math.min(100, fx.optInt("megaBass", p.megaBassPct)));
                settingsList.add(new SoundSetting("Sub-Bass & Punch",
                        p.megaBassPct > 0 ? p.megaBassPct + "% Mega" : String.format(Locale.US, "+%.0f dB", p.bassDb)));
            }

            if (fx.has("beatBlast")) {
                p.beatBlastPct = Math.max(0, Math.min(100, fx.optInt("beatBlast", p.beatBlastPct)));
                if (p.beatBlastPct > 0) {
                    settingsList.add(new SoundSetting("Beat Blast", p.beatBlastPct + "%"));
                }
            }

            if (fx.has("vocalClarity")) {
                p.vocalClarityPct = Math.max(0, Math.min(100, fx.optInt("vocalClarity", p.vocalClarityPct)));
                if (p.vocalClarityPct > 0) {
                    settingsList.add(new SoundSetting("Vocal Clarity", p.vocalClarityPct + "%"));
                }
            }

            if (fx.has("reverb") || fx.has("drive")) {
                if (fx.has("reverb")) p.reverbPct = Math.max(0, Math.min(100, fx.optInt("reverb", p.reverbPct)));
                if (fx.has("drive")) p.drivePct = Math.max(0, Math.min(100, fx.optInt("drive", p.drivePct)));
                settingsList.add(new SoundSetting("Tone & Reverb", "Enhanced"));
            }

            if (fx.has("speed")) {
                p.speed = Math.max(0.50f, Math.min(1.60f, (float) fx.optDouble("speed", p.speed)));
                if (fx.has("pitchFollows")) p.pitchFollows = fx.optBoolean("pitchFollows", p.pitchFollows);
                settingsList.add(new SoundSetting("Speed & Pitch", String.format(Locale.US, "%.2fx", p.speed)));
            }

            if (fx.has("8d")) {
                p.eightDEnabled = fx.optBoolean("8d", p.eightDEnabled);
                if (!p.eightDEnabled && "8D".equals(p.preset)) p.preset = "Flat";
            }
            if (p.eightDEnabled && (fx.has("8d") || fx.has("8dMode") || fx.has("8dAmt") || fx.has("8dTpm") || fx.has("8dBassCenter"))) {
                if (fx.has("8dMode")) p.eightDMode = Math.max(0, Math.min(1, fx.optInt("8dMode", p.eightDMode)));
                if (fx.has("8dAmt")) p.eightDAmountPct = Math.max(0, Math.min(100, fx.optInt("8dAmt", p.eightDAmountPct)));
                if (fx.has("8dTpm")) p.eightDTurnsPerMin = Math.max(1f, Math.min(20f, (float) fx.optDouble("8dTpm", p.eightDTurnsPerMin)));
                if (fx.has("8dBassCenter")) p.eightDBassCenter = fx.optBoolean("8dBassCenter", p.eightDBassCenter);
                settingsList.add(new SoundSetting("8D Spatial", p.eightDMode == 0 ? "Round the head" : "Ear to ear"));
            } else if (fx.has("8d")) {
                settingsList.add(new SoundSetting("8D Spatial", "Off"));
            }

            Utils.runOnMainThread(() -> SoundFxEngine.applyAndSave(p));

            if (settingsList.isEmpty()) {
                settingsList.add(new SoundSetting("Sound Effects", "Configured"));
            }
            return new SoundCard(trackLabel, settingsList);
        }
        return null;
    }

    /**
     * @return Summary of the memories of the user. Called on a background thread.
     */
    static String summarize(List<String> memories) throws IOException {
        return request(SUMMARY_PROMPT + String.join("\n", memories), null).trim();
    }

    /**
     * @return The song that is playing, resolved directly by videoId via oEmbed so stale lyrics
     *         metadata from the previous track is never shown.
     */
    @Nullable
    private static Track playingTrack() {
        String videoId = VideoInformation.getVideoId();
        if (videoId.isEmpty()) return null;

        Track cached = cachedTrack;
        if (cached != null && videoId.equals(cachedVideoId)) return cached;

        try {
            HttpURLConnection connection = Requester.openConnection(OEMBED_URL
                    + URLEncoder.encode(YOUTUBE_WATCH_URL + videoId, StandardCharsets.UTF_8.name()));
            connection.setConnectTimeout(OEMBED_TIMEOUT_MILLISECONDS);
            connection.setReadTimeout(OEMBED_TIMEOUT_MILLISECONDS);
            JSONObject video = Requester.parseJSONObjectAndDisconnect(connection);
            String title = video.optString("title").trim();
            // Songs are uploaded to the "Artist - Topic" channel.
            String artist = video.optString("author_name").replace(" - Topic", "").trim();
            if (!title.isEmpty()) {
                Track resolved = new Track(title, artist, videoId);
                cachedVideoId = videoId;
                cachedTrack = resolved;
                return resolved;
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
        return new JSONObject(response.substring(start, end + 1));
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
