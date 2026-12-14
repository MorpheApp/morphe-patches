/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6285
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.askmusic;

import androidx.annotation.Nullable;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Future;

import app.morphe.extension.music.patches.askmusic.AskMusicData.LyricsCard;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Reply;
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

/**
 * Asks the AI endpoint of Ask Music, grounded with live playback, YTM search and lyrics providers.
 */
final class AskMusicClient {

    private static final int MAX_CONTEXT_TURNS = 8;
    private static final int MAX_SEARCH_RESULTS = 8;
    private static final int MAX_LYRICS_CHARACTERS = 3500;
    private static final int MIN_TRACKS = 5;
    private static final int MAX_TRACKS = 30;
    private static final String LYRICS_FALLBACK_ORDER =
            "LRCLIB,Genius,Musixmatch,LyricsPlus,Apple,NetEase,QQ,";

    private static final String LOOKUP_PROMPT = """
            You help a music assistant normalize queries and resolve references before replying.
            Answer with ONLY a JSON object:
            {"search": "", "altSearch": "", "includeVideos": false, "lyricsTitle": "", "lyricsArtist": ""}
            - search: concise 2-6 word romanized YouTube Music keywords fixing typos/transliteration \
            (e.g. "Digvijaya teledrama theme song"). Resolve "this song" using Now Playing if given. Empty for greetings.
            - altSearch: shorter fallback keywords if search uses uncommon spelling, or empty.
            - includeVideos: true for teledrama/movie themes, OSTs, covers or live tracks; false for normal studio songs.
            - lyricsTitle, lyricsArtist: song whose lyrics or meaning the user asks for (use Now Playing if referring to current track), else empty.
            """;

    private static final String CHAT_PROMPT = """
            You are Ask Music, a music assistant in YouTube Music. Now: %s.
            Reply in the language of the user. Never use emojis. Never invent songs, artists or lyrics.
            Answer with ONLY a JSON object:
            {"message": "", "mode": "chat", "playlistTitle": "", "playlistDescription": "", \
            "tracks": [{"title": "", "artist": "", "videoId": ""}], \
            "questions": [{"question": "", "options": [""]}], \
            "lyricsMeaning": "", "showMeaningFirst": false, "memory": ""}
            mode is one of:
            - chat: greetings, Q&A, facts, or when details stay vague. tracks is empty.
            - clarify: broad unknown-song clues. tracks is empty; 1-2 short multiple-choice questions \
            (3-4 options, last meaning "Not sure"). Never guess from User Memory.
            - single_track: user names or identifies 1 song. Put that 1 song in tracks[], binding exact videoId from results if listed.
            - playlist: user asks for or agrees to a playlist/mix (%d tracks default). Bind exact videoId from results when listed, else "".
            When verified lyrics are given below, mode is chat, message is a short intro, lyricsMeaning explains \
            the lyrics, and showMeaningFirst is true if meaning was requested.
            memory is one short new taste/fact worth remembering, or empty.
            """;

    private static final String SUMMARY_PROMPT =
            "Summarize the music tastes of the user in 2 short sentences of plain text, from these notes:\n";

    private AskMusicClient() {
    }

    static boolean isConfigured() {
        LyricsAiEndpointConfig.Endpoint endpoint = LyricsAiEndpointConfig.effective(Feature.ASK_MUSIC);
        return !endpoint.baseUrl().trim().isEmpty() && !endpoint.model().trim().isEmpty();
    }

    static Reply reply(List<Turn> chat, String memory) throws IOException, JSONException {
        List<Turn> turns = chat.subList(Math.max(0, chat.size() - MAX_CONTEXT_TURNS), chat.size());
        String conversation = conversation(turns);
        Turn last = turns.get(turns.size() - 1);

        Track nowPlaying = readNowPlayingTrack();
        String nowPlayingLine = nowPlaying == null ? ""
                : "Now Playing: \"" + nowPlaying.title() + "\" by " + nowPlaying.artist()
                + (nowPlaying.videoId().isEmpty() ? "" : " [id:" + nowPlaying.videoId() + "]") + '\n';

        JSONObject lookup = requestJson(LOOKUP_PROMPT + '\n' + nowPlayingLine + "Conversation:\n" + conversation, null);
        String search = lookup.optString("search").trim();
        String altSearch = lookup.optString("altSearch").trim();
        boolean includeVideos = lookup.optBoolean("includeVideos", false);
        String lyricsTitle = lookup.optString("lyricsTitle").trim();
        String lyricsArtist = lookup.optString("lyricsArtist").trim();

        Future<List<SearchHit>> searchFuture = search.isEmpty() ? null : Utils.submitOnBackgroundThread(() -> {
            List<SearchHit> hits = AskMusicPlaylists.searchCandidates(search, includeVideos, MAX_SEARCH_RESULTS);
            return hits.isEmpty() && !altSearch.isEmpty()
                    ? AskMusicPlaylists.searchCandidates(altSearch, true, MAX_SEARCH_RESULTS) : hits;
        });

        LyricsCard lyrics = lyricsTitle.isEmpty() ? null : findLyrics(lyricsTitle, lyricsArtist, nowPlaying);

        int trackCount = Math.max(MIN_TRACKS, Math.min(MAX_TRACKS, Settings.ASK_MUSIC_TRACK_COUNT.get()));
        String now = new SimpleDateFormat("EEEE yyyy-MM-dd HH:mm", Locale.US).format(new Date());
        StringBuilder prompt = new StringBuilder(String.format(Locale.US, CHAT_PROMPT, now, trackCount));
        if (!nowPlayingLine.isEmpty()) prompt.append('\n').append(nowPlayingLine);
        if (!memory.isEmpty()) prompt.append("\nMemory (tastes only):\n").append(memory).append('\n');

        List<SearchHit> hits = searchFuture == null ? List.of() : getQuietly(searchFuture);
        if (!hits.isEmpty()) {
            prompt.append("\nYouTube Music results for \"").append(search)
                    .append("\". Bind exact videoId when a track matches:\n");
            for (SearchHit hit : hits) prompt.append("- ").append(hit.promptLine()).append('\n');
        }
        if (lyrics != null) {
            prompt.append("\nLyrics of ").append(lyrics.title()).append(" by ").append(lyrics.artist())
                    .append(":\n").append(clip(lyrics.lyrics(), MAX_LYRICS_CHARACTERS)).append('\n');
        } else if (!lyricsTitle.isEmpty()) {
            prompt.append("\nNo lyrics of ").append(lyricsTitle)
                    .append(" were found. Do not invent lyrics; say they were not found.\n");
        }
        prompt.append("\nConversation:\n").append(conversation);

        JSONObject json = requestJson(prompt.toString(), last.image());
        Reply reply = Reply.fromJson(json);
        if (lyrics != null) {
            reply = reply.withLyrics(new LyricsCard(lyrics.title(), lyrics.artist(), lyrics.provider(),
                    lyrics.lyrics(), json.optString("lyricsMeaning").trim(), json.optBoolean("showMeaningFirst")));
        }
        return reply;
    }

    static String summarize(List<String> memories) throws IOException {
        return request(SUMMARY_PROMPT + String.join("\n", memories), null).trim();
    }

    @Nullable
    private static Track readNowPlayingTrack() {
        String videoId = VideoInformation.getVideoId();
        TrackInfo info = LyricsManager.getInstance().getCurrentTrack();
        if (info != null && info.title() != null && !info.title().isEmpty()) {
            return new Track(info.title(), info.artist() == null ? "" : info.artist(), videoId);
        }
        return videoId.isEmpty() ? null : AskMusicPlaylists.fetchOEmbedTrack(videoId);
    }

    @Nullable
    private static LyricsCard findLyrics(String title, String artist, @Nullable Track nowPlaying) {
        if (nowPlaying != null && titlesRoughlyMatch(nowPlaying.title(), title)) {
            Lyrics live = LyricsManager.getInstance().getCurrentLyrics();
            if (live != null && !live.isEmpty()) {
                String text = joinLines(live);
                if (!text.isEmpty()) {
                    return new LyricsCard(nowPlaying.title(), nowPlaying.artist(),
                            live.providerName(), text, "", false);
                }
            }
        }

        TrackInfo track = new TrackInfo(title, artist, "", 0);
        Map<String, LyricsProvider> providers = new LinkedHashMap<>();
        for (LyricsProvider p : LyricsProviders.searchableProviders(
                LyricsProviders.providersInOrder(Settings.LYRICS_SOURCE.get()))) {
            providers.put(p.name(), p);
        }
        for (LyricsProvider p : LyricsProviders.searchableProviders(
                LyricsProviders.providersInOrder(LYRICS_FALLBACK_ORDER))) {
            providers.putIfAbsent(p.name(), p);
        }

        for (LyricsProvider provider : providers.values()) {
            try {
                LyricsProvider.FetchResult result = provider.fetchBySearch(track);
                if (result == null || !LyricsMatch.isValidLyrics(result.lyrics(), track)) continue;
                boolean matched = result.isHighMatch(track)
                        || (artist.isEmpty() && result.sourceTitle() != null
                        && titlesRoughlyMatch(result.sourceTitle(), title));
                if (!matched) continue;

                String text = joinLines(result.lyrics());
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

    private static boolean titlesRoughlyMatch(String a, String b) {
        String ca = a.toLowerCase(Locale.US).trim();
        String cb = b.toLowerCase(Locale.US).trim();
        return !ca.isEmpty() && !cb.isEmpty() && (ca.contains(cb) || cb.contains(ca));
    }

    private static String joinLines(Lyrics lyrics) {
        StringBuilder sb = new StringBuilder();
        for (LyricsLine line : lyrics.lines()) {
            String t = line.text() == null ? "" : line.text().trim();
            if (!t.isEmpty()) sb.append(t).append('\n');
        }
        return sb.toString().trim();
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
