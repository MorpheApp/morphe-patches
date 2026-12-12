/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6285
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.askmusic;

import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.SEARCH_URL;
import static app.morphe.extension.music.shared.WebRequests.SONGS_FILTER;
import static app.morphe.extension.music.shared.WebRequests.collectRenderers;
import static app.morphe.extension.music.shared.WebRequests.requestWebRemix;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Future;

import app.morphe.extension.music.patches.askmusic.AskMusicData.LyricsCard;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Reply;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Track;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Turn;
import app.morphe.extension.music.patches.lyrics.LyricsMatch;
import app.morphe.extension.music.patches.lyrics.LyricsProviders;
import app.morphe.extension.music.patches.lyrics.derive.LyricsAiEndpointConfig;
import app.morphe.extension.music.patches.lyrics.derive.LyricsAiEndpointConfig.Feature;
import app.morphe.extension.music.patches.lyrics.derive.OpenAIClient;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.requests.LyricsProvider;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Asks the AI endpoint of Ask Music, with what YouTube Music and the lyrics providers find.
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

    private static final String LOOKUP_PROMPT = """
            You help a music assistant look things up before it replies.
            Read the conversation and answer with only a JSON object:
            {"search": "", "lyricsTitle": "", "lyricsArtist": ""}
            - search: a short YouTube Music search (2 to 8 words, in the common romanized spelling) that finds \
            the songs, artists, albums, movies or shows the latest message is about, or lines of lyrics it quotes. \
            Empty if nothing needs to be looked up, such as for a greeting or a general playlist request.
            - lyricsTitle, lyricsArtist: the song whose lyrics or meaning the latest message asks for, or empty.
            """;

    private static final String CHAT_PROMPT = """
            You are Ask Music, a music assistant in YouTube Music. Now: %s.
            Reply in the language of the user. Never use emojis. Never invent songs, artists or lyrics: \
            songs must exist and be on YouTube Music.
            Answer with only a JSON object:
            {"message": "", "mode": "chat", "playlistTitle": "", "playlistDescription": "", \
            "tracks": [{"title": "", "artist": ""}], "questions": [{"question": "", "options": [""]}], \
            "lyricsMeaning": "", "showMeaningFirst": false, "memory": ""}
            mode is one of:
            - chat: greetings, questions, facts, or when the details are still too vague after asking. \
            tracks is empty. After a few turns, offer a playlist for the mood or the time of day.
            - clarify: the user describes a song they do not remember with only broad clues. tracks is empty, \
            and questions has 1 or 2 short multiple choice questions with 3 or 4 options, \
            the last one meaning "Not sure". Never guess from the memory of the user.
            - single_track: the user names a song, or gives clues or lyrics that identify one song. \
            tracks has that song, and message asks if it is the one.
            - playlist: the user asks for a playlist, a mix or several songs, or agrees to one. \
            tracks has %d songs unless the user asks for another number.
            When lyrics are given below, mode is chat, message is a short introduction, lyricsMeaning explains \
            the lyrics, and showMeaningFirst is true if the user asked for the meaning.
            memory is one short new fact about the tastes of the user worth remembering, or empty.
            """;

    private static final String SUMMARY_PROMPT = """
            Summarize the music tastes of the user in 2 short sentences of plain text, from these notes:
            """;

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

        JSONObject lookup = requestJson(LOOKUP_PROMPT + "\nConversation:\n" + conversation, null);
        String search = lookup.optString("search").trim();
        String lyricsTitle = lookup.optString("lyricsTitle").trim();
        String lyricsArtist = lookup.optString("lyricsArtist").trim();

        Future<List<String>> searchResults = search.isEmpty() ? null
                : Utils.submitOnBackgroundThread(() -> searchYouTubeMusic(search));
        LyricsCard lyrics = lyricsTitle.isEmpty() ? null : findLyrics(lyricsTitle, lyricsArtist);

        int trackCount = Math.max(MIN_TRACKS, Math.min(MAX_TRACKS, Settings.ASK_MUSIC_TRACK_COUNT.get()));
        String now = new SimpleDateFormat("EEEE yyyy-MM-dd HH:mm", Locale.US).format(new Date());
        StringBuilder prompt = new StringBuilder(String.format(Locale.US, CHAT_PROMPT, now, trackCount));
        if (!memory.isEmpty()) {
            prompt.append("\nMemory of the user, only for their tastes:\n").append(memory).append('\n');
        }
        List<String> results = searchResults == null ? List.of() : getQuietly(searchResults);
        if (!results.isEmpty()) {
            prompt.append("\nYouTube Music results for \"").append(search)
                    .append("\", which can be unrelated. Use the exact titles and artists of those that match:\n");
            for (String result : results) prompt.append("- ").append(result).append('\n');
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
        if (lyrics != null) {
            reply = reply.withLyrics(new LyricsCard(lyrics.title(), lyrics.artist(), lyrics.provider(),
                    lyrics.lyrics(), json.optString("lyricsMeaning").trim(), json.optBoolean("showMeaningFirst")));
        }
        return reply;
    }

    /**
     * @return Summary of the memories of the user. Called on a background thread.
     */
    static String summarize(List<String> memories) throws IOException {
        return request(SUMMARY_PROMPT + String.join("\n", memories), null).trim();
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

    /**
     * @return Labels of the top results of YouTube Music, first of all types, such as music videos
     *         and theme songs, then of the songs.
     */
    private static List<String> searchYouTubeMusic(String query) throws Exception {
        Set<String> labels = new LinkedHashSet<>();
        addSearchLabels(new JSONObject().put("query", query), labels);
        addSearchLabels(new JSONObject().put("query", query).put("params", SONGS_FILTER), labels);
        return new ArrayList<>(labels).subList(0, Math.min(labels.size(), MAX_SEARCH_RESULTS));
    }

    private static void addSearchLabels(JSONObject request, Set<String> labels) throws Exception {
        List<JSONObject> rows = new ArrayList<>();
        collectRenderers(requestWebRemix(SEARCH_URL, request), "musicResponsiveListItemRenderer", rows);
        for (JSONObject row : rows) {
            JSONArray columns = row.optJSONArray("flexColumns");
            if (columns == null) continue;

            // The title, then the type, artist and album.
            List<String> texts = new ArrayList<>();
            for (int i = 0; i < Math.min(2, columns.length()); i++) {
                String text = columnText(columns.optJSONObject(i));
                if (!text.isEmpty()) texts.add(text);
            }
            if (!texts.isEmpty()) labels.add(String.join(" - ", texts));
        }
    }

    private static String columnText(@Nullable JSONObject column) {
        JSONObject renderer = column == null ? null : column.optJSONObject("musicResponsiveListItemFlexColumnRenderer");
        JSONObject text = renderer == null ? null : renderer.optJSONObject("text");
        JSONArray runs = text == null ? null : text.optJSONArray("runs");
        StringBuilder builder = new StringBuilder();
        for (int i = 0; runs != null && i < runs.length(); i++) {
            JSONObject run = runs.optJSONObject(i);
            if (run != null) builder.append(run.optString("text"));
        }
        return builder.toString().trim();
    }

    /**
     * @return Lyrics of the first provider that finds the song, in the order of the lyrics settings,
     *         or null if none does.
     */
    @Nullable
    private static LyricsCard findLyrics(String title, String artist) {
        TrackInfo track = new TrackInfo(title, artist, "", 0);
        for (LyricsProvider provider : LyricsProviders.searchableProviders(
                LyricsProviders.providersInOrder(Settings.LYRICS_SOURCE.get()))) {
            try {
                LyricsProvider.FetchResult result = provider.fetchBySearch(track);
                if (result == null || !result.isHighMatch(track)
                        || !LyricsMatch.isValidLyrics(result.lyrics(), track)) {
                    continue;
                }

                StringBuilder lyrics = new StringBuilder();
                for (LyricsLine line : result.lyrics().lines()) {
                    String text = line.text() == null ? "" : line.text().trim();
                    if (!text.isEmpty()) lyrics.append(text).append('\n');
                }
                if (lyrics.length() == 0) continue;

                return new LyricsCard(
                        result.sourceTitle() == null ? title : result.sourceTitle(),
                        result.sourceArtist() == null ? artist : result.sourceArtist(),
                        provider.name(), lyrics.toString().trim(), "", false);
            } catch (Exception ex) {
                Logger.printInfo(() -> "Lyrics provider failed: " + provider.name(), ex);
            }
        }
        return null;
    }
}
