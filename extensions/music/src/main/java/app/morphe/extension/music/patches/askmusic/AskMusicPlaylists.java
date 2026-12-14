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

import android.app.SearchManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.MediaStore;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import app.morphe.extension.music.patches.askmusic.AskMusicData.Playlist;
import app.morphe.extension.music.patches.askmusic.AskMusicData.Track;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;

/**
 * Resolves, verifies, plays, exports and syncs Ask Music tracks and playlists.
 */
final class AskMusicPlaylists {

    private static final String YOUTUBE_API_URL = "https://www.googleapis.com/youtube/v3";
    private static final String WATCH_URL = "https://music.youtube.com/watch?v=";
    private static final String TEMP_PLAYLIST_URL = "https://www.youtube.com/watch_videos?video_ids=";
    private static final Set<String> NON_TRACK_TYPES = Set.of("artist", "album", "playlist", "ep", "single", "podcast");
    private static final Pattern GENERIC_WORDS = Pattern.compile(
            "(?i)\\b(song|songs|theme|drama|teledrama|ost|soundtrack|official|music|video|audio|lyrics|full|hd|4k|version|mix)\\b");
    private static final Pattern TOKEN_SPLIT = Pattern.compile("[\\s\\p{Punct}—–|•·]+");

    private static final Map<String, String> videoIds = new ConcurrentHashMap<>();

    record SearchHit(String videoId, String title, String artist, String subtitle, String kind) {
        String promptLine() {
            return "[id:" + videoId + "] " + title + (artist.isEmpty() ? "" : " - " + artist)
                    + " (" + kind + ")";
        }
    }

    private AskMusicPlaylists() {
    }

    static void findVideoId(Track track, Consumer<String> onFound) {
        if (!track.videoId().isEmpty()) {
            videoIds.put(track.query(), track.videoId());
            onFound.accept(track.videoId());
            return;
        }
        String saved = videoIds.get(track.query());
        if (saved != null) {
            onFound.accept(saved.isEmpty() ? null : saved);
            return;
        }
        Utils.runOnBackgroundThread(() -> {
            String id = resolveVideoId(track);
            Utils.runOnMainThread(() -> onFound.accept(id));
        });
    }

    @Nullable
    private static String resolveVideoId(Track track) {
        if (!track.videoId().isEmpty()) {
            videoIds.put(track.query(), track.videoId());
            return track.videoId();
        }
        String query = track.query();
        String cached = videoIds.get(query);
        if (cached != null) return cached.isEmpty() ? null : cached;

        String coreTitle = stripGenericWords(track.title());
        List<String> cascade = new ArrayList<>();
        cascade.add(query);
        if (!coreTitle.isEmpty() && !coreTitle.equalsIgnoreCase(track.title())) {
            cascade.add(track.artist().isEmpty() ? coreTitle : coreTitle + " " + track.artist());
        }
        if (!coreTitle.isEmpty()) {
            cascade.add((track.artist().isEmpty() ? coreTitle : coreTitle + " " + track.artist()) + " official");
        }

        List<String> coreTokens = coreTokens(coreTitle.isEmpty() ? track.title() : coreTitle);
        List<String> artistTokens = coreTokens(track.artist());

        SearchHit bestHit = null;
        int bestScore = Integer.MIN_VALUE;

        for (String q : cascade) {
            for (SearchHit hit : searchCandidates(q, true, 8)) {
                int score = scoreHit(hit, coreTokens, artistTokens);
                if (score > bestScore) {
                    bestScore = score;
                    bestHit = hit;
                }
            }
            if (bestScore >= 55) break;
        }

        String resolved = null;
        if (bestHit != null && bestScore >= 25 && verifyOEmbed(bestHit.videoId(), coreTokens)) {
            resolved = bestHit.videoId();
        }
        videoIds.put(query, resolved == null ? "" : resolved);
        return resolved;
    }

    static List<SearchHit> searchCandidates(String query, boolean includeVideos, int maxResults) {
        Map<String, SearchHit> hits = new LinkedHashMap<>();
        try {
            if (includeVideos) {
                parseSearchResponse(requestWebRemix(SEARCH_URL, new JSONObject().put("query", query)), hits, maxResults);
            }
            if (hits.size() < maxResults) {
                parseSearchResponse(requestWebRemix(SEARCH_URL,
                        new JSONObject().put("query", query).put("params", SONGS_FILTER)), hits, maxResults);
            }
        } catch (Exception ex) {
            Logger.printInfo(() -> "YTM search failed for: " + query, ex);
        }
        return new ArrayList<>(hits.values());
    }

    private static void parseSearchResponse(JSONObject root, Map<String, SearchHit> hits, int max) {
        List<JSONObject> cards = new ArrayList<>();
        collectRenderers(root, "musicCardShelfRenderer", cards);
        for (JSONObject card : cards) {
            if (hits.size() >= max) return;
            String title = runsText(card.optJSONObject("title"));
            String subtitle = runsText(card.optJSONObject("subtitle"));
            if (title.isEmpty() || isNonTrackSubtitle(subtitle)) continue;

            String vid = extractEndpointVideoId(card.optJSONObject("onTap"));
            if (vid.isEmpty()) vid = extractOverlayVideoId(card);
            if (!vid.isEmpty()) {
                hits.putIfAbsent(vid, new SearchHit(vid, title, cleanBylineArtist(subtitle), subtitle, "top"));
            }
        }

        List<JSONObject> rows = new ArrayList<>();
        collectRenderers(root, "musicResponsiveListItemRenderer", rows);
        for (JSONObject row : rows) {
            if (hits.size() >= max) return;
            JSONArray cols = row.optJSONArray("flexColumns");
            if (cols == null || cols.length() == 0) continue;
            String title = flexText(cols.optJSONObject(0));
            String subtitle = cols.length() > 1 ? flexText(cols.optJSONObject(1)) : "";
            if (title.isEmpty() || isNonTrackSubtitle(subtitle)) continue;

            String vid = extractRowVideoId(row);
            if (!vid.isEmpty()) {
                String kind = subtitle.toLowerCase(Locale.US).contains("video") ? "video" : "song";
                hits.putIfAbsent(vid, new SearchHit(vid, title, cleanBylineArtist(subtitle), subtitle, kind));
            }
        }
    }

    private static int scoreHit(SearchHit hit, List<String> coreTokens, List<String> artistTokens) {
        List<String> titleTokens = tokenize(hit.title());
        int titleMatches = countMatches(coreTokens, titleTokens);
        if (!coreTokens.isEmpty() && titleMatches == 0) return -100;

        int score = coreTokens.isEmpty() ? 30 : Math.round(55f * titleMatches / coreTokens.size());
        if (!artistTokens.isEmpty()) {
            List<String> metaTokens = tokenize(hit.title() + " " + hit.subtitle());
            int aMatches = countMatches(artistTokens, metaTokens);
            score += Math.round(25f * aMatches / artistTokens.size());
        }

        String lowerTitle = hit.title().toLowerCase(Locale.US);
        if (lowerTitle.contains("official")) score += 8;
        if (lowerTitle.contains("remix") || lowerTitle.contains("dj ")) score -= 18;
        if (lowerTitle.contains("cover")) score -= 12;
        if (lowerTitle.contains("karaoke") || lowerTitle.contains("instrumental")) score -= 15;
        if (lowerTitle.contains("whatsapp status") || lowerTitle.contains("status video")) score -= 25;
        return score;
    }

    private static boolean verifyOEmbed(String videoId, List<String> coreTokens) {
        if (coreTokens.isEmpty()) return true;
        HttpURLConnection conn = null;
        try {
            String url = "https://www.youtube.com/oembed?url="
                    + URLEncoder.encode("https://www.youtube.com/watch?v=" + videoId, "UTF-8")
                    + "&format=json";
            conn = Requester.openConnection(url);
            conn.setConnectTimeout(4_000);
            conn.setReadTimeout(4_000);
            int code = conn.getResponseCode();
            if (code == 401 || code == 403) return true; // Embedding disabled: inconclusive, trust YTM score
            if (code < 200 || code >= 300) return true;
            JSONObject obj = Requester.parseJSONObject(conn);
            String ytTitle = obj.optString("title", "");
            return ytTitle.isEmpty() || countMatches(coreTokens, tokenize(ytTitle)) > 0;
        } catch (Exception ignored) {
            return true;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    @Nullable
    static Track fetchOEmbedTrack(String videoId) {
        if (videoId == null || videoId.isEmpty()) return null;
        HttpURLConnection conn = null;
        try {
            String url = "https://www.youtube.com/oembed?url="
                    + URLEncoder.encode("https://www.youtube.com/watch?v=" + videoId, "UTF-8")
                    + "&format=json";
            conn = Requester.openConnection(url);
            conn.setConnectTimeout(4_000);
            conn.setReadTimeout(4_000);
            if (conn.getResponseCode() < 200 || conn.getResponseCode() >= 300) return null;
            JSONObject obj = Requester.parseJSONObject(conn);
            String title = obj.optString("title", "").trim();
            String author = obj.optString("author_name", "").replace(" - Topic", "").trim();
            return title.isEmpty() ? null : new Track(title, author, videoId);
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static void play(Context context, List<Track> tracks) {
        if (tracks.isEmpty()) return;
        Utils.showToastShort(str("morphe_music_ask_music_playing"));
        Utils.runOnBackgroundThread(() -> {
            try {
                List<Future<String>> futures = new ArrayList<>();
                for (Track t : tracks) {
                    futures.add(Utils.submitOnBackgroundThread(() -> resolveVideoId(t)));
                }
                List<String> ids = new ArrayList<>();
                for (Future<String> f : futures) {
                    String id = f.get();
                    if (id != null && !id.isEmpty() && !ids.contains(id)) ids.add(id);
                }

                if (ids.isEmpty()) {
                    Intent searchPlay = new Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
                            .putExtra(SearchManager.QUERY, tracks.get(0).query())
                            .setPackage(context.getPackageName())
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(searchPlay);
                    return;
                }

                Uri uri = Uri.parse(WATCH_URL + ids.get(0));
                if (ids.size() > 1) {
                    String listId = createTemporaryPlaylistId(ids);
                    if (listId != null && !listId.isEmpty()) {
                        uri = uri.buildUpon().appendQueryParameter("list", listId).build();
                    }
                }
                context.startActivity(new Intent(Intent.ACTION_VIEW, uri)
                        .setPackage(context.getPackageName())
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception ex) {
                Logger.printInfo(() -> "Could not play: " + tracks, ex);
                Utils.showToastLong(str("morphe_music_ask_music_not_found"));
            }
        });
    }

    @Nullable
    private static String createTemporaryPlaylistId(List<String> ids) {
        HttpURLConnection conn = null;
        try {
            conn = Requester.openConnection(TEMP_PLAYLIST_URL + String.join(",", ids.subList(0, Math.min(50, ids.size()))));
            conn.setInstanceFollowRedirects(false);
            String location = conn.getHeaderField("Location");
            return location == null ? null : Uri.parse(location).getQueryParameter("list");
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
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
        if (token.isEmpty()) {
            Utils.showToastLong(str("morphe_music_ask_music_youtube_token_missing"));
            return;
        }
        Utils.showToastShort(str("morphe_music_ask_music_syncing"));
        Utils.runOnBackgroundThread(() -> {
            try {
                JSONObject created = postYouTube(token, "/playlists?part=snippet,status", new JSONObject()
                        .put("snippet", new JSONObject().put("title", playlist.title()).put("description", playlist.description()))
                        .put("status", new JSONObject().put("privacyStatus", Settings.ASK_MUSIC_YOUTUBE_PRIVACY.get())));
                String playlistId = created.getString("id");
                for (Track track : playlist.tracks()) {
                    String videoId = resolveVideoId(track);
                    if (videoId == null) continue;
                    postYouTube(token, "/playlistItems?part=snippet", new JSONObject()
                            .put("snippet", new JSONObject()
                                    .put("playlistId", playlistId)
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
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (connection.getResponseCode() < 200 || connection.getResponseCode() >= 300) {
                throw new IOException(connection.getResponseCode() + " " + Requester.parseErrorString(connection));
            }
            return Requester.parseJSONObject(connection);
        } finally {
            connection.disconnect();
        }
    }

    // --- Search parsing & tokenization helpers ---

    private static boolean isNonTrackSubtitle(String subtitle) {
        if (subtitle.isEmpty()) return false;
        String firstPart = subtitle.split("[•·]", 2)[0].trim().toLowerCase(Locale.US);
        return NON_TRACK_TYPES.contains(firstPart);
    }

    private static String cleanBylineArtist(String subtitle) {
        if (subtitle.isEmpty()) return "";
        List<String> parts = new ArrayList<>();
        for (String p : subtitle.split("[•·]")) {
            String t = p.trim();
            String l = t.toLowerCase(Locale.US);
            if (t.isEmpty() || l.equals("song") || l.equals("video") || l.contains("views")
                    || l.contains("plays") || t.matches("\\d{1,2}:\\d{2}") || t.matches("\\d{4}")) {
                continue;
            }
            parts.add(t);
        }
        return parts.isEmpty() ? "" : parts.get(0);
    }

    private static String extractRowVideoId(JSONObject row) {
        List<JSONObject> found = new ArrayList<>();
        collectRenderers(row, "playlistItemData", found);
        if (!found.isEmpty()) {
            String vid = found.get(0).optString("videoId");
            if (!vid.isEmpty()) return vid;
        }
        return extractOverlayVideoId(row);
    }

    private static String extractOverlayVideoId(JSONObject root) {
        List<JSONObject> overlays = new ArrayList<>();
        collectRenderers(root, "musicItemThumbnailOverlayRenderer", overlays);
        for (JSONObject ov : overlays) {
            List<JSONObject> eps = new ArrayList<>();
            collectRenderers(ov, "watchEndpoint", eps);
            if (!eps.isEmpty()) {
                String vid = eps.get(0).optString("videoId");
                if (!vid.isEmpty()) return vid;
            }
        }
        return "";
    }

    private static String extractEndpointVideoId(@Nullable JSONObject onTap) {
        if (onTap == null) return "";
        JSONObject watch = onTap.optJSONObject("watchEndpoint");
        return watch == null ? "" : watch.optString("videoId");
    }

    private static String flexText(@Nullable JSONObject col) {
        JSONObject renderer = col == null ? null : col.optJSONObject("musicResponsiveListItemFlexColumnRenderer");
        return renderer == null ? "" : runsText(renderer.optJSONObject("text"));
    }

    private static String runsText(@Nullable JSONObject textObj) {
        JSONArray runs = textObj == null ? null : textObj.optJSONArray("runs");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; runs != null && i < runs.length(); i++) {
            JSONObject r = runs.optJSONObject(i);
            if (r != null) sb.append(r.optString("text"));
        }
        return sb.toString().trim();
    }

    private static String stripGenericWords(String text) {
        return GENERIC_WORDS.matcher(text).replaceAll(" ").replaceAll("\\s+", " ").trim();
    }

    private static List<String> coreTokens(String text) {
        return tokenize(stripGenericWords(text));
    }

    private static List<String> tokenize(String text) {
        List<String> out = new ArrayList<>();
        for (String raw : TOKEN_SPLIT.split(text.toLowerCase(Locale.US))) {
            String norm = raw.replace('w', 'v').trim();
            if (!norm.isEmpty()) out.add(norm);
        }
        return out;
    }

    private static int countMatches(List<String> expected, List<String> actual) {
        int count = 0;
        for (String e : expected) {
            for (String a : actual) {
                if (a.equals(e) || (e.length() >= 4 && a.contains(e))) {
                    count++;
                    break;
                }
            }
        }
        return count;
    }
}
