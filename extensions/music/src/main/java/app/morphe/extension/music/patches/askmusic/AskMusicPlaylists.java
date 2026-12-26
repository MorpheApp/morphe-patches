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
import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.function.Consumer;

import app.morphe.extension.music.patches.askmusic.AskMusicData.Playlist;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Track;
import app.morphe.extension.music.patches.musiclinks.MusicLinks;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.InnertubeText;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.utils.JsonUtils;

/**
 * Searches, verifies, plays, exports and syncs the songs of Ask Music.
 */
final class AskMusicPlaylists {

    static final int MAX_PARALLEL_SEARCHES = 10;

    private static final String YOUTUBE_API_URL = "https://www.googleapis.com/youtube/v3";
    private static final String WATCH_URL = "https://music.youtube.com/watch?v=";
    private static final String[] MASHUP_SPAM_TERMS = {
            "mashup", "nonstop", "non-stop", "jukebox", "1 hour", "compilation", "best of", "all songs", "medley"
    };

    private static final Map<String, String> videoIds = new ConcurrentHashMap<>();

    record SearchHit(String videoId, String title, String subtitle) {
        String promptLine() {
            return "[videoId: " + videoId + "] " + title + (subtitle.isEmpty() ? "" : " - " + subtitle);
        }
    }

    private AskMusicPlaylists() {}

    static List<SearchHit> search(String query, boolean includeVideos, int maxResults) {
        Map<String, SearchHit> hits = new LinkedHashMap<>();
        try {
            if (includeVideos) {
                addSearchHits(requestWebRemix(SEARCH_URL, new JSONObject().put("query", query)), hits);
            }
            addSearchHits(requestWebRemix(SEARCH_URL,
                    new JSONObject().put("query", query).put("params", SONGS_FILTER)), hits);
        } catch (Exception ex) {
            Logger.printInfo(() -> "Search failed: " + query, ex);
        }
        List<SearchHit> list = new ArrayList<>(hits.values());
        return list.subList(0, Math.min(list.size(), maxResults));
    }

    /**
     * Runs up to {@link #MAX_PARALLEL_SEARCHES} searches concurrently and merges unique hits.
     */
    static List<SearchHit> searchParallel(List<String> queries, boolean includeVideos,
                                          int maxPerQuery, int maxTotal) {
        if (queries.isEmpty()) return List.of();
        List<String> unique = new ArrayList<>();
        Set<String> seenQueries = new HashSet<>();
        for (String q : queries) {
            String trimmed = q == null ? "" : q.trim();
            if (!trimmed.isEmpty() && seenQueries.add(trimmed.toLowerCase(Locale.ROOT))) {
                unique.add(trimmed);
                if (unique.size() >= MAX_PARALLEL_SEARCHES) break;
            }
        }

        List<Future<List<SearchHit>>> futures = new ArrayList<>(unique.size());
        for (String q : unique) {
            futures.add(Utils.submitOnBackgroundThread(() -> search(q, includeVideos, maxPerQuery)));
        }

        Map<String, SearchHit> merged = new LinkedHashMap<>();
        for (Future<List<SearchHit>> f : futures) {
            try {
                for (SearchHit hit : f.get()) {
                    merged.putIfAbsent(hit.videoId(), hit);
                    if (merged.size() >= maxTotal) break;
                }
            } catch (Exception ex) {
                Logger.printInfo(() -> "Parallel search failed", ex);
            }
            if (merged.size() >= maxTotal) break;
        }
        return new ArrayList<>(merged.values());
    }

    /**
     * Verifies AI-generated tracks against YouTube Music (in parallel for unverified ones),
     * filtering out mismatched artists, mashups/compilations, and duplicates.
     */
    static List<Track> verifyTracksParallel(List<Track> rawTracks, Map<String, Track> knownSongs) {
        if (rawTracks.isEmpty()) return List.of();

        List<Future<SearchHit>> pending = new ArrayList<>(rawTracks.size());
        int searchesUsed = 0;
        for (Track t : rawTracks) {
            if (knownSongs.containsKey(t.videoId())) {
                pending.add(null);
            } else if (searchesUsed < MAX_PARALLEL_SEARCHES && !t.title().isEmpty()) {
                searchesUsed++;
                pending.add(Utils.submitOnBackgroundThread(() -> verifySingleTrack(t)));
            } else {
                pending.add(null);
            }
        }

        List<Track> verified = new ArrayList<>(rawTracks.size());
        Set<String> seenIds = new HashSet<>();
        Set<String> seenTitles = new HashSet<>();

        for (int i = 0; i < rawTracks.size(); i++) {
            Track t = rawTracks.get(i);
            Track resolved = null;
            if (knownSongs.containsKey(t.videoId())) {
                resolved = t;
            } else if (pending.get(i) != null) {
                try {
                    SearchHit hit = pending.get(i).get();
                    if (hit != null) {
                        resolved = new Track(t.title(), t.artist(), hit.videoId());
                        knownSongs.put(hit.videoId(), resolved);
                        videoIds.put(t.query(), hit.videoId());
                    }
                } catch (Exception ex) {
                    Logger.printInfo(() -> "Track verification failed: " + t.label(), ex);
                }
            }
            if (resolved == null) continue;

            String titleKey = cleanNorm(resolved.title());
            if (seenIds.add(resolved.videoId()) && (titleKey.isEmpty() || seenTitles.add(titleKey))) {
                verified.add(resolved);
            }
        }
        return verified;
    }

    @Nullable
    private static SearchHit verifySingleTrack(Track track) {
        List<SearchHit> hits = search(track.query(), false, 5);
        for (SearchHit hit : hits) {
            if (isStrictMatch(track, hit)) return hit;
        }
        return null;
    }

    private static boolean isStrictMatch(Track track, SearchHit hit) {
        String hitTitleRaw = hit.title().toLowerCase(Locale.ROOT);
        String hitSubRaw = hit.subtitle().toLowerCase(Locale.ROOT);
        String reqTitleRaw = track.title().toLowerCase(Locale.ROOT);
        for (String spam : MASHUP_SPAM_TERMS) {
            if ((hitTitleRaw.contains(spam) || hitSubRaw.contains(spam)) && !reqTitleRaw.contains(spam)) {
                return false;
            }
        }

        String reqTitle = cleanNorm(track.title());
        String hitTitle = cleanNorm(hit.title());
        if (reqTitle.isEmpty() || hitTitle.isEmpty()) return false;
        boolean titleOk = hitTitle.equals(reqTitle)
                || (Math.min(reqTitle.length(), hitTitle.length()) >= 4
                && (hitTitle.contains(reqTitle) || reqTitle.contains(hitTitle)));
        if (!titleOk) return false;

        String artist = track.artist().trim();
        if (artist.isEmpty()) return true;

        String primaryArtist = artist.split("[,&]|\\bfeat\\.?\\b|\\bft\\.?\\b")[0].trim();
        String hitCombined = cleanNorm(hit.subtitle() + " " + hit.title());
        String normPrimary = cleanNorm(primaryArtist);
        if (normPrimary.isEmpty()) return true;
        if (hitCombined.contains(normPrimary)) return true;

        String[] tokens = primaryArtist.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{Nd}]+", " ").trim().split("\\s+");
        int checked = 0;
        for (String tok : tokens) {
            if (tok.length() < 3) continue;
            checked++;
            if (!hitCombined.contains(tok)) return false;
        }
        return checked > 0;
    }

    private static String cleanNorm(String text) {
        return text.replaceAll("(?i)\\s*[(\\[](?:from|official|video|audio|lyrics|hd|4k|full).*?[)\\]]", "")
                .replaceAll("[^\\p{L}\\p{Nd}]+", "")
                .toLowerCase(Locale.ROOT);
    }

    private static void addSearchHits(JSONObject results, Map<String, SearchHit> hits) {
        List<JSONObject> cards = new ArrayList<>();
        collectRenderers(results, "musicCardShelfRenderer", cards);
        for (JSONObject card : cards) {
            JSONObject watch = JsonUtils.findObject(card, "onTap", "watchEndpoint");
            addSearchHit(hits, watch, InnertubeText.of(card.optJSONObject("title")).trim(),
                    InnertubeText.of(card.optJSONObject("subtitle")).trim());
        }

        List<JSONObject> rows = new ArrayList<>();
        collectRenderers(results, "musicResponsiveListItemRenderer", rows);
        for (JSONObject row : rows) {
            JSONArray columns = row.optJSONArray("flexColumns");
            if (columns == null) continue;
            addSearchHit(hits, row.optJSONObject("playlistItemData"),
                    columnText(columns.optJSONObject(0)), columnText(columns.optJSONObject(1)));
        }
    }

    private static void addSearchHit(Map<String, SearchHit> hits, @Nullable JSONObject item,
                                     String title, String subtitle) {
        String videoId = item == null ? "" : item.optString("videoId");
        if (!videoId.isEmpty() && !title.isEmpty()) {
            hits.putIfAbsent(videoId, new SearchHit(videoId, title, subtitle));
        }
    }

    private static String columnText(@Nullable JSONObject column) {
        JSONObject renderer = JsonUtils.findObject(column, "musicResponsiveListItemFlexColumnRenderer");
        return renderer == null ? "" : InnertubeText.of(renderer.optJSONObject("text")).trim();
    }

    static void findVideoId(Track track, Consumer<String> onFound) {
        if (!track.videoId().isEmpty()) { onFound.accept(track.videoId()); return; }
        String saved = videoIds.get(track.query());
        if (saved != null) { onFound.accept(saved.isEmpty() ? null : saved); return; }
        Utils.runOnBackgroundThread(() -> {
            String id = videoId(track);
            Utils.runOnMainThread(() -> onFound.accept(id));
        });
    }

    @Nullable
    static String videoId(Track track) {
        if (!track.videoId().isEmpty()) return track.videoId();
        String query = track.query();
        String id = videoIds.get(query);
        if (id == null) {
            SearchHit hit = verifySingleTrack(track);
            id = hit != null ? hit.videoId() : MusicLinks.searchSong(query);
            videoIds.put(query, id == null ? "" : id);
        }
        return id == null || id.isEmpty() ? null : id;
    }

    static void play(Context context, List<Track> tracks) {
        Utils.showToastShort(str("morphe_music_ask_music_playing"));
        Utils.runOnBackgroundThread(() -> {
            try {
                List<Future<String>> searches = new ArrayList<>();
                for (Track track : tracks) searches.add(Utils.submitOnBackgroundThread(() -> videoId(track)));
                List<String> ids = new ArrayList<>();
                for (Future<String> search : searches) {
                    String id = search.get();
                    if (id != null && !ids.contains(id)) ids.add(id);
                }
                if (ids.isEmpty()) Utils.showToastLong(str("morphe_music_ask_music_not_found"));
                else MusicLinks.playVideos(context, ids, tracks.size());
            } catch (Exception ex) {
                Logger.printInfo(() -> "Could not play: " + tracks, ex);
                Utils.showToastLong(str("morphe_music_ask_music_not_found"));
            }
        });
    }

    static String toM3u(Playlist playlist) {
        StringBuilder m3u = new StringBuilder("#EXTM3U\n#PLAYLIST:").append(playlist.title()).append('\n');
        for (Track track : playlist.tracks()) {
            m3u.append("#EXTINF:-1,").append(track.artist()).append(" - ").append(track.title()).append('\n');
            String id = !track.videoId().isEmpty() ? track.videoId() : videoIds.get(track.query());
            m3u.append(id == null || id.isEmpty() ? "ytsearch:" + track.query() : WATCH_URL + id).append('\n');
        }
        return m3u.toString();
    }

    static void syncToYouTube(Playlist playlist) {
        String token = Settings.ASK_MUSIC_YOUTUBE_TOKEN.get().trim();
        if (token.isEmpty()) { Utils.showToastLong(str("morphe_music_ask_music_youtube_token_missing")); return; }
        Utils.showToastShort(str("morphe_music_ask_music_syncing"));
        Utils.runOnBackgroundThread(() -> {
            try {
                JSONObject created = postYouTube(token, "/playlists?part=snippet,status", new JSONObject()
                        .put("snippet", new JSONObject().put("title", playlist.title()).put("description", playlist.description()))
                        .put("status", new JSONObject().put("privacyStatus", Settings.ASK_MUSIC_YOUTUBE_PRIVACY.get())));
                String playlistId = created.getString("id");
                for (Track track : playlist.tracks()) {
                    String videoId = videoId(track);
                    if (videoId == null) continue;
                    postYouTube(token, "/playlistItems?part=snippet", new JSONObject()
                            .put("snippet", new JSONObject().put("playlistId", playlistId)
                                    .put("resourceId", new JSONObject().put("kind", "youtube#video").put("videoId", videoId))));
                }
                Utils.showToastLong(str("morphe_music_ask_music_synced"));
            } catch (Exception ex) {
                Logger.printInfo(() -> "Could not sync the playlist", ex);
                Utils.showToastLong(str("morphe_music_ask_music_sync_failed", ex.getMessage()));
            }
        });
    }

    private static JSONObject postYouTube(String token, String path, JSONObject body) throws Exception {
        HttpURLConnection connection = Requester.openConnection(YOUTUBE_API_URL + path);
        try {
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            connection.setDoOutput(true);
            Requester.writeBody(connection, body.toString().getBytes(StandardCharsets.UTF_8));
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) throw new IOException(code + " " + Requester.parseErrorString(connection));
            return Requester.parseJSONObject(connection);
        } finally {
            connection.disconnect();
        }
    }
}
