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
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Future;

import app.morphe.extension.music.patches.SoundFxDialog;
import app.morphe.extension.music.patches.SoundFxEngine;
import app.morphe.extension.music.patches.SoundFxProfile;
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
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadTrack;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsManager;
import app.morphe.extension.music.patches.smartdownloads.SmartRecommendationEngine;
import app.morphe.extension.music.patches.smartdownloads.SmartTasteAnalyzer;
import app.morphe.extension.music.patches.smartdownloads.SmartTasteProfile;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.music.shared.metadata.MetadataRules;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.OfflineVideoExporter;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.requests.UrlEncoding;
import app.morphe.extension.shared.utils.JsonUtils;

final class AskMusicClient {

    private static final int MAX_CONTEXT_TURNS = 8;
    private static final int MAX_SEARCH_RESULTS = 8;
    private static final int MAX_LYRICS_CHARACTERS = 3500;
    private static final int MAX_CACHED_IN_PROMPT = 30;
    private static final int MIN_TRACKS = 5;
    private static final int MAX_TRACKS = 30;
    private static final long BYTES_PER_MB = 1024L * 1024L;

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
            if none matches.
            When lyrics are given below, mode is chat, message is a short introduction, lyricsMeaning explains \
            the lyrics, and showMeaningFirst is true if the user asked for the meaning.
            memory is one short NEW lasting taste fact (artist, language, genre, rule), or empty. \
            Never repeat anything already in Memory. Leave empty for one-off moods, weather, or search/download requests.
            """;

    private static final String CONSOLIDATE_PROMPT = """
            Merge these permanent music tastes and daily notes into one clean permanent memory.
            Keep ONLY lasting tastes (favorite artists, languages, genres, rules).
            Remove duplicates, similar wording, temporary moods, weather requests, and one-off song lookups.
            Answer with only JSON: {"summary": "2 short sentences max", "memories": ["up to 12 short items"]}
            """;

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

    private static final String SMART_DOWNLOADS_PROMPT = """
            Also add "smartDownloads": {"action": "none"} to the JSON object for Smart Downloads. \
            action is "none", "download" (queue the picked song or Playing now), \
            "download_all" (queue all picked playlist tracks with verified videoIds), \
            "pin", "unpin", "pause", or "resume". Only act when the user asks. \
            For "download", "pin", or "unpin", leave "videoId" empty for Playing now/picked song, \
            or use an exact verified videoId from below. Never delete or reset downloads. \
            For questions about whether a song is downloaded, check its [downloaded=yes/no] tag \
            (source=smart or source=manual) and cachedTracks. For first/last downloaded song, \
            use ONLY firstDownloaded and lastDownloaded below. Never guess from Playing now.
            """;

    private static final String[] SOUND_FX_EFFECT_KEYS = {"eq", "bass", "megaBass", "beatBlast", "vocalClarity",
            "pano360", "panoWidth", "reverb", "drive", "room", "speed", "pitchFollows"};
    private static final String[] SOUND_FX_8D_KEYS = {"8d", "8dMode", "8dAmt", "8dTpm", "8dHeight",
            "8dBassCenter", "8dRev"};

    private static final String SUMMARY_PROMPT = """
            Summarize the music tastes of the user in 2 short sentences of plain text, from these notes:
            """;

    @Nullable
    private static volatile Track cachedTrack;

    private AskMusicClient() {}

    static boolean isConfigured() {
        LyricsAiEndpointConfig.Endpoint endpoint = LyricsAiEndpointConfig.effective(Feature.ASK_MUSIC);
        return !endpoint.baseUrl().trim().isEmpty() && !endpoint.model().trim().isEmpty();
    }

    static Reply reply(List<Turn> chat, String memory) throws IOException, JSONException {
        consolidateMemoryIfNeeded();
        String fullMemory = AskMusicStore.loadMemoryPromptWithDaily();
        if (fullMemory.isEmpty()) fullMemory = memory;

        List<Turn> turns = chat.subList(Math.max(0, chat.size() - MAX_CONTEXT_TURNS), chat.size());
        String conversation = conversation(turns);
        Turn last = turns.get(turns.size() - 1);

        Track playing = playingTrack();
        String playingLine = playing == null ? "" : "\nPlaying now: " + playing.label()
                + " [videoId: " + playing.videoId() + "]" + trackStatusTag(playing.videoId()) + '\n';

        JSONObject lookup = requestJson(LOOKUP_PROMPT + playingLine + "\nConversation:\n" + conversation, null);
        String search = lookup.optString("search").trim();
        String altSearch = lookup.optString("altSearch").trim();
        boolean includeVideos = lookup.optBoolean("includeVideos");
        String lyricsTitle = lookup.optString("lyricsTitle").trim();
        String lyricsArtist = lookup.optString("lyricsArtist").trim();

        Future<List<SearchHit>> searchResults = search.isEmpty() ? null : Utils.submitOnBackgroundThread(() -> {
            List<SearchHit> hits = AskMusicPlaylists.search(search, includeVideos, MAX_SEARCH_RESULTS);
            return hits.isEmpty() && !altSearch.isEmpty()
                    ? AskMusicPlaylists.search(altSearch, true, MAX_SEARCH_RESULTS) : hits;
        });
        LyricsCard lyrics = lyricsTitle.isEmpty() ? null : findLyrics(lyricsTitle, lyricsArtist, playing);

        int trackCount = Math.max(MIN_TRACKS, Math.min(MAX_TRACKS, Settings.ASK_MUSIC_TRACK_COUNT.get()));
        String now = new SimpleDateFormat("EEEE yyyy-MM-dd HH:mm", Locale.US).format(new Date());
        StringBuilder prompt = new StringBuilder(String.format(Locale.US, CHAT_PROMPT, now, trackCount));
        prompt.append(playingLine);
        prompt.append(chat.size() == 1 ? "\nFirst turn: yes\n" : "\nFirst turn: no\n");
        if (SoundFxEngine.isAvailable()) prompt.append(soundFxPrompt());
        prompt.append(smartDownloadsPrompt());
        if (!fullMemory.isEmpty()) prompt.append("\nMemory of the user, only for their tastes:\n").append(fullMemory).append('\n');

        Set<String> videoIds = new HashSet<>();
        if (playing != null) videoIds.add(playing.videoId());
        List<SearchHit> results = searchResults == null ? List.of() : getQuietly(searchResults);
        if (!results.isEmpty()) {
            prompt.append("\nYouTube Music results for \"").append(search).append("\", which can be unrelated:\n");
            for (SearchHit hit : results) {
                prompt.append("- ").append(hit.promptLine()).append(trackStatusTag(hit.videoId())).append('\n');
                videoIds.add(hit.videoId());
            }
        }
        if (lyrics != null) {
            prompt.append("\nLyrics of ").append(lyrics.title()).append(" by ").append(lyrics.artist())
                    .append(":\n").append(clip(lyrics.lyrics(), MAX_LYRICS_CHARACTERS)).append('\n');
        } else if (!lyricsTitle.isEmpty()) {
            prompt.append("\nNo lyrics of ").append(lyricsTitle).append(" were found. Do not write any lyrics, and say they were not found.\n");
        }
        prompt.append("\nConversation:\n").append(conversation);

        JSONObject json = requestJson(prompt.toString(), last.image());
        Reply reply = Reply.fromJson(json);

        List<Track> tracks = new ArrayList<>();
        for (Track track : reply.playlist().tracks()) {
            tracks.add(videoIds.contains(track.videoId()) ? track : new Track(track.title(), track.artist()));
        }
        reply = reply.withTracks(tracks);
        reply = reply.withSoundCard(applySoundFx(json.optJSONObject("soundFx"), tracks, playing));
        applySmartDownloads(json.optJSONObject("smartDownloads"), tracks, playing, videoIds);

        if (lyrics != null) {
            reply = reply.withLyrics(new LyricsCard(lyrics.title(), lyrics.artist(), lyrics.provider(),
                    lyrics.lyrics(), json.optString("lyricsMeaning").trim(), json.optBoolean("showMeaningFirst")));
        }
        return reply;
    }

    private static void consolidateMemoryIfNeeded() {
        AskMusicStore.ConsolidationInput in = AskMusicStore.getConsolidationInputIfNeeded();
        if (in == null) return;
        try {
            StringBuilder sb = new StringBuilder(CONSOLIDATE_PROMPT);
            if (!in.permanent().isEmpty()) {
                sb.append("\nPermanent:\n");
                for (String m : in.permanent()) sb.append("- ").append(m).append('\n');
            }
            sb.append("\nDaily notes:\n");
            for (String d : in.daily()) sb.append("- ").append(d).append('\n');

            JSONObject res = requestJson(sb.toString(), null);
            List<String> merged = JsonUtils.strings(res.optJSONArray("memories"));
            String summary = res.optString("summary", in.summary()).trim();
            AskMusicStore.applyConsolidation(summary, merged);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Memory consolidation skipped: " + ex.getMessage());
        }
    }

    private static String trackStatusTag(String videoId) {
        try {
            SmartDownloadsManager m = SmartDownloadsManager.getInstance();
            SmartDownloadTrack t = m.getTrack(videoId);
            boolean smart = t != null && t.isCached;
            boolean downloading = t != null && t.isDownloading;
            boolean pinned = t != null && t.isPinned;
            boolean offline = OfflineVideoExporter.isExportable(videoId);

            StringBuilder sb = new StringBuilder(" [downloaded=").append(smart || offline ? "yes" : "no");
            if (smart) sb.append(", source=smart");
            else if (offline) sb.append(", source=manual");
            if (downloading) sb.append(", downloading=yes");
            if (pinned) sb.append(", pinned=yes");
            return sb.append(']').toString();
        } catch (Exception ignored) {
            return "";
        }
    }

    private static String smartDownloadsPrompt() {
        try {
            SmartDownloadsManager m = SmartDownloadsManager.getInstance();
            List<SmartDownloadTrack> all = m.getAllTracksSorted();
            List<SmartDownloadTrack> cached = new ArrayList<>();
            List<String> pinned = new ArrayList<>();
            List<String> downloading = new ArrayList<>();
            SmartDownloadTrack first = null, last = null;

            for (SmartDownloadTrack t : all) {
                if (t.isCached) {
                    cached.add(t);
                    if (first == null || (t.cachedAtMs > 0 && (first.cachedAtMs <= 0 || t.cachedAtMs < first.cachedAtMs))) first = t;
                    if (last == null || t.cachedAtMs > last.cachedAtMs) last = t;
                }
                if (t.isPinned && pinned.size() < 10) pinned.add(t.displayName());
                if (t.isDownloading && downloading.size() < 5) downloading.add(t.displayName());
            }
            cached.sort((a, b) -> Long.compare(b.cachedAtMs, a.cachedAtMs));

            StringBuilder sb = new StringBuilder(SMART_DOWNLOADS_PROMPT);
            sb.append("\nSmart Downloads status: ")
                    .append(Settings.SMART_DOWNLOADS.get() ? "active" : "paused")
                    .append(", cached=").append(cached.size()).append('/').append(SmartDownloadsManager.getMaxSongs())
                    .append(", storage=").append(m.getUsedStorageBytes() / BYTES_PER_MB)
                    .append('/').append(SmartDownloadsManager.getMaxStorageBytes() / BYTES_PER_MB).append("MB")
                    .append(", pinned=").append(m.getPinnedCount())
                    .append(", queued=").append(m.getPendingCount() + m.getDownloadingCount())
                    .append(", wifiOnly=").append(Settings.SMART_DOWNLOADS_WIFI_ONLY.get())
                    .append(", firstDownloaded=").append(first != null ? first.displayName() : "none")
                    .append(", lastDownloaded=").append(last != null ? last.displayName() : "none")
                    .append(", cachedTracks=[");
            for (int i = 0; i < Math.min(MAX_CACHED_IN_PROMPT, cached.size()); i++) {
                if (i > 0) sb.append("; ");
                sb.append(cached.get(i).displayName());
            }
            sb.append(']');

            if (!pinned.isEmpty()) sb.append(", pinnedTracks=[").append(String.join("; ", pinned)).append(']');
            if (!downloading.isEmpty()) sb.append(", downloading=[").append(String.join("; ", downloading)).append(']');

            SmartTasteProfile profile = SmartTasteAnalyzer.analyze(
                    all, SmartRecommendationEngine.getInstance().getFeedback());
            if (!profile.topArtists.isEmpty()) {
                sb.append(", topArtists=");
                for (int i = 0; i < Math.min(5, profile.topArtists.size()); i++) {
                    if (i > 0) sb.append(", ");
                    sb.append(profile.topArtists.get(i).artist);
                }
            }
            if (!profile.recurringStyleTokens.isEmpty()) {
                sb.append(", styles=").append(String.join(", ", profile.recurringStyleTokens));
            }
            return sb.append('\n').toString();
        } catch (Exception ex) {
            Logger.printDebug(() -> "smartDownloadsPrompt skipped: " + ex.getMessage());
            return "";
        }
    }

    private static void applySmartDownloads(@Nullable JSONObject sd, List<Track> tracks,
                                            @Nullable Track playing, Set<String> allowedIds) {
        if (sd == null) return;
        try {
            SmartDownloadsManager m = SmartDownloadsManager.getInstance();
            String action = sd.optString("action").trim().toLowerCase(Locale.US);
            switch (action) {
                case "pause" -> {
                    Settings.SMART_DOWNLOADS.save(false);
                    Utils.showToastShort(str("morphe_music_smart_downloads_v4_status_paused"));
                }
                case "resume" -> {
                    Settings.SMART_DOWNLOADS.save(true);
                    m.resumePendingQueue();
                    Utils.showToastShort(str("morphe_music_smart_downloads_v4_status_active"));
                }
                case "download_all" -> {
                    int queued = 0;
                    for (Track t : tracks) {
                        if (allowedIds.contains(t.videoId())) {
                            m.requestDownload(t.videoId(), t.title(), t.artist(), SmartDownloadTrack.SOURCE_TASTE_AI);
                            queued++;
                        }
                    }
                    if (queued > 0) {
                        if (!Settings.SMART_DOWNLOADS.get()) { Settings.SMART_DOWNLOADS.save(true); m.resumePendingQueue(); }
                        Utils.showToastShort(str("morphe_music_smart_downloads_v4_rec_toast_queued"));
                    }
                }
                case "download" -> {
                    Track t = resolveTargetTrack(sd, tracks, playing, allowedIds);
                    if (t == null) return;
                    if (!Settings.SMART_DOWNLOADS.get()) { Settings.SMART_DOWNLOADS.save(true); m.resumePendingQueue(); }
                    m.requestDownload(t.videoId(), t.title(), t.artist(), SmartDownloadTrack.SOURCE_TASTE_AI);
                    Utils.showToastShort(str("morphe_music_smart_downloads_v4_rec_toast_queued"));
                }
                case "pin", "unpin" -> {
                    Track t = resolveTargetTrack(sd, tracks, playing, allowedIds);
                    if (t == null) return;
                    boolean wantPin = "pin".equals(action);
                    if (m.isPinned(t.videoId()) != wantPin) m.togglePin(t.videoId(), t.title(), t.artist());
                    Utils.showToastShort(str(wantPin ? "morphe_music_smart_downloads_toast_pinned"
                            : "morphe_music_smart_downloads_toast_unpinned"));
                }
                default -> {}
            }
        } catch (Exception ex) {
            Logger.printException(() -> "applySmartDownloads failure", ex);
        }
    }

    @Nullable
    private static Track resolveTargetTrack(JSONObject sd, List<Track> tracks,
                                            @Nullable Track playing, Set<String> allowedIds) {
        String reqId = sd.optString("videoId").trim();
        if (!reqId.isEmpty() && allowedIds.contains(reqId)) {
            if (playing != null && reqId.equals(playing.videoId())) return playing;
            for (Track t : tracks) if (reqId.equals(t.videoId())) return t;
            return new Track(sd.optString("title").trim(), sd.optString("artist").trim(), reqId);
        }
        if (tracks.size() == 1 && allowedIds.contains(tracks.get(0).videoId())) return tracks.get(0);
        if (playing != null && allowedIds.contains(playing.videoId())) return playing;
        return null;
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
        addPercentChange(fx, changes, "megaBass", "morphe_music_sound_studio_mega_bass", profile.megaBassPct);
        addPercentChange(fx, changes, "beatBlast", "morphe_music_sound_studio_beat_blast", profile.beatBlastPct);
        addPercentChange(fx, changes, "vocalClarity", "morphe_music_sound_studio_vocal_clarity", profile.vocalClarityPct);
        addPercentChange(fx, changes, "reverb", "morphe_music_sound_studio_reverb", profile.reverbPct);
        addPercentChange(fx, changes, "drive", "morphe_music_sound_studio_drive", profile.drivePct);
        addPercentChange(fx, changes, "room", "morphe_music_sound_studio_8d_room", profile.roomPct);
        if (fx.has("speed") || fx.has("pitchFollows")) {
            changes.add(new SoundSetting(str("morphe_music_sound_studio_speed"), SoundFxDialog.speedText(profile.speed)));
        }
        if (hasAny(fx, SOUND_FX_8D_KEYS)) {
            changes.add(new SoundSetting(str("morphe_music_sound_studio_8d"),
                    profile.eightDEnabled ? SoundFxDialog.eightDModeName(profile.eightDMode) : str("morphe_music_sound_studio_off")));
        }
        if (changes.isEmpty()) changes.add(new SoundSetting(str("morphe_music_sound_studio_effects"), str("morphe_music_sound_studio_on")));
    }

    private static void addPercentChange(JSONObject fx, List<SoundSetting> changes, String key, String nameKey, int val) {
        if (fx.has(key)) changes.add(new SoundSetting(str(nameKey), SoundFxDialog.percent(val)));
    }

    static String summarize(List<String> memories) throws IOException {
        return request(SUMMARY_PROMPT + String.join("\n", memories), null).trim();
    }

    @Nullable
    private static Track playingTrack() {
        String videoId = VideoInformation.getVideoId();
        if (videoId.isEmpty()) return null;
        Track cached = cachedTrack;
        if (cached != null && videoId.equals(cached.videoId())) return cached;
        try {
            HttpURLConnection conn = Requester.openConnection(OEMBED_URL + UrlEncoding.encode(YOUTUBE_WATCH_URL + videoId));
            conn.setConnectTimeout(OEMBED_TIMEOUT_MILLISECONDS);
            conn.setReadTimeout(OEMBED_TIMEOUT_MILLISECONDS);
            JSONObject video = Requester.parseJSONObjectAndDisconnect(conn);
            String title = video.optString("title").trim();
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
                if (text.isEmpty()) continue;
                return new LyricsCard(result.sourceTitle() == null ? title : result.sourceTitle(),
                        result.sourceArtist() == null ? artist : result.sourceArtist(), provider.name(), text, "", false);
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
                for (Track track : reply.playlist().tracks()) sb.append("\n  ").append(track.label());
            }
            sb.append('\n');
        }
        return sb.toString();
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
        int start = response.indexOf('{'), end = response.lastIndexOf('}');
        if (start < 0 || end < start) throw new JSONException("No JSON in the response: " + response);
        return new JSONObject(response.substring(start, end + 1));
    }

    private static <T> List<T> getQuietly(Future<List<T>> future) {
        try { return future.get(); }
        catch (Exception ex) { Logger.printInfo(() -> "Search failed", ex); return List.of(); }
    }

    private static String clip(String text, int maxLength) {
        return text.length() <= maxLength ? text : text.substring(0, maxLength) + "\n...";
    }
}
