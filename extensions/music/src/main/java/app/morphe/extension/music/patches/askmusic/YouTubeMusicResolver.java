package app.morphe.extension.music.patches.askmusic;

import static app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.SEARCH_URL;
import static app.morphe.extension.music.shared.WebRequests.SONGS_FILTER;
import static app.morphe.extension.music.shared.WebRequests.collectRenderers;
import static app.morphe.extension.music.shared.WebRequests.requestWebRemix;

import android.app.SearchManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.LruCache;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.requests.Requester;

public final class YouTubeMusicResolver {

    private static final String TEMPORARY_PLAYLIST_URL =
            "https://www.youtube.com/watch_videos?video_ids=";
    private static final String YT_MUSIC_WATCH_URL =
            "https://music.youtube.com/watch?v=";

    private static final LruCache<String, Bitmap> THUMB_CACHE = new LruCache<>(48);
    private static final ExecutorService IMAGE_EXECUTOR = Executors.newFixedThreadPool(4);
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    public interface ThumbnailCallback {
        void onLoaded(@Nullable Bitmap bitmap);
    }

    private YouTubeMusicResolver() {}

    /**
     * Fetches verified facts/summaries from Wikipedia public API (free, no CAPTCHA, no key).
     */
    public static String searchWikipediaFacts(String query) {
        try {
            String encoded = URLEncoder.encode(query, "UTF-8");
            String searchJson = fetchText(
                    "https://en.wikipedia.org/w/api.php?action=query&list=search&srlimit=2&utf8=&format=json&srsearch=" + encoded);
            if (searchJson.isEmpty()) return "";

            JSONObject qObj = new JSONObject(searchJson).optJSONObject("query");
            if (qObj == null) return "";
            JSONArray results = qObj.optJSONArray("search");
            if (results == null || results.length() == 0) return "";

            StringBuilder sb = new StringBuilder();
            String topTitle = results.getJSONObject(0).optString("title", "").trim();
            if (!topTitle.isEmpty()) {
                String summaryUrl = "https://en.wikipedia.org/api/rest_v1/page/summary/"
                        + URLEncoder.encode(topTitle.replace(" ", "_"), "UTF-8");
                String sumJson = fetchText(summaryUrl);
                if (!sumJson.isEmpty()) {
                    String extract = new JSONObject(sumJson).optString("extract", "").trim();
                    if (!extract.isEmpty()) {
                        if (extract.length() > 450) extract = extract.substring(0, 450) + "...";
                        sb.append(topTitle).append(": ").append(extract).append("\n");
                    }
                }
            }

            for (int i = 0; i < results.length(); i++) {
                JSONObject item = results.optJSONObject(i);
                if (item == null) continue;
                String title = item.optString("title", "").trim();
                String snippet = item.optString("snippet", "").replaceAll("<[^>]*>", "").trim();
                if (!title.isEmpty() && !snippet.isEmpty()) {
                    sb.append("- ").append(title).append(": ").append(snippet).append("\n");
                }
            }

            String out = sb.toString().trim();
            return out.length() > 750 ? out.substring(0, 750) : out;
        } catch (Exception ex) {
            Logger.printDebug(() -> "Wikipedia lookup skipped: " + ex.getMessage());
            return "";
        }
    }

    public static List<String> searchITunesCatalog(String query, int maxResults) {
        Set<String> results = new LinkedHashSet<>();
        try {
            String encoded = URLEncoder.encode(query, "UTF-8");

            String albumJson = fetchText("https://itunes.apple.com/search?term=" + encoded + "&entity=album&limit=2");
            if (!albumJson.isEmpty()) {
                JSONArray albums = new JSONObject(albumJson).optJSONArray("results");
                if (albums != null && albums.length() > 0) {
                    long collectionId = albums.getJSONObject(0).optLong("collectionId", 0);
                    if (collectionId > 0) {
                        String lookupJson = fetchText("https://itunes.apple.com/lookup?id=" + collectionId + "&entity=song");
                        if (!lookupJson.isEmpty()) {
                            JSONArray items = new JSONObject(lookupJson).optJSONArray("results");
                            if (items != null) {
                                for (int i = 0; i < items.length() && results.size() < maxResults; i++) {
                                    JSONObject item = items.optJSONObject(i);
                                    if (item != null && "track".equals(item.optString("wrapperType"))) {
                                        String track = item.optString("trackName", "").trim();
                                        String artist = item.optString("artistName", "").trim();
                                        String album = item.optString("collectionName", "").trim();
                                        if (!track.isEmpty()) {
                                            results.add(track + " — " + artist + (album.isEmpty() ? "" : " [Album: " + album + "]"));
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            String songJson = fetchText("https://itunes.apple.com/search?term=" + encoded + "&entity=song&limit=15");
            if (!songJson.isEmpty()) {
                JSONArray songs = new JSONObject(songJson).optJSONArray("results");
                if (songs != null) {
                    for (int i = 0; i < songs.length() && results.size() < maxResults; i++) {
                        JSONObject item = songs.optJSONObject(i);
                        if (item == null) continue;
                        String track = item.optString("trackName", "").trim();
                        String artist = item.optString("artistName", "").trim();
                        String album = item.optString("collectionName", "").trim();
                        if (!track.isEmpty()) {
                            results.add(track + " — " + artist + (album.isEmpty() ? "" : " [Album: " + album + "]"));
                        }
                    }
                }
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "iTunes catalog lookup skipped: " + ex.getMessage());
        }
        return new ArrayList<>(results);
    }

    public static List<String> searchLiveCandidates(String query, int maxResults) {
        Set<String> candidates = new LinkedHashSet<>();
        try {
            // 1. Unfiltered YTM search (catches Top Results, Music Videos & TV Theme Songs)
            collectCandidatesFromRequest(new JSONObject().put("query", query), candidates, maxResults);

            // 2. Songs-filtered YTM search to fill remaining slots with official audio tracks
            if (candidates.size() < maxResults) {
                collectCandidatesFromRequest(
                        new JSONObject().put("query", query).put("params", SONGS_FILTER),
                        candidates, maxResults);
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "Live candidate search skipped: " + ex.getMessage());
        }
        return new ArrayList<>(candidates);
    }

    private static void collectCandidatesFromRequest(JSONObject request, Set<String> out, int maxResults) {
        try {
            JSONObject results = requestWebRemix(SEARCH_URL, request);
            List<JSONObject> rows = new ArrayList<>();
            collectRenderers(results, "musicResponsiveListItemRenderer", rows);

            for (int i = 0; i < rows.size() && out.size() < maxResults; i++) {
                String label = extractRowLabel(rows.get(i));
                if (label != null && !label.isEmpty()) {
                    out.add(label);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static String fetchText(String url) {
        HttpURLConnection conn = null;
        try {
            conn = Requester.openConnection(url);
            conn.setConnectTimeout(5_000);
            conn.setReadTimeout(6_000);
            conn.setRequestProperty("User-Agent", "MorpheAskMusic/1.0 (Android)");
            if (conn.getResponseCode() < 200 || conn.getResponseCode() >= 300) return "";
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
                return sb.toString();
            }
        } catch (Exception ignored) {
            return "";
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    @Nullable
    private static String extractRowLabel(JSONObject row) {
        try {
            JSONArray flexCols = row.optJSONArray("flexColumns");
            if (flexCols == null || flexCols.length() == 0) return null;

            String title = readFlexColumnText(flexCols.optJSONObject(0));
            String subtitle = flexCols.length() > 1 ? readFlexColumnText(flexCols.optJSONObject(1)) : "";
            if (title.isEmpty()) return null;
            return subtitle.isEmpty() ? title : (title + " — " + subtitle);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String readFlexColumnText(@Nullable JSONObject col) {
        if (col == null) return "";
        JSONObject renderer = col.optJSONObject("musicResponsiveListItemFlexColumnRenderer");
        if (renderer == null) return "";
        JSONObject textObj = renderer.optJSONObject("text");
        if (textObj == null) return "";
        JSONArray runs = textObj.optJSONArray("runs");
        if (runs == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < runs.length(); i++) {
            JSONObject run = runs.optJSONObject(i);
            if (run != null) sb.append(run.optString("text", ""));
        }
        return sb.toString().trim();
    }

    public static int resolveAllTracks(List<PlaylistPlan.TrackSuggestion> tracks) {
        if (tracks == null || tracks.isEmpty()) return 0;

        ExecutorService pool = Executors.newFixedThreadPool(8);
        int resolvedCount = 0;
        try {
            List<Future<String>> futures = new ArrayList<>();
            for (PlaylistPlan.TrackSuggestion track : tracks) {
                futures.add(pool.submit(() -> {
                    if (track.getResolvedVideoId() != null && !track.getResolvedVideoId().isEmpty()) {
                        return track.getResolvedVideoId();
                    }
                    String id = searchSongVideoId(track.getSearchQuery());
                    if (id == null || id.isEmpty()) {
                        id = searchSongVideoId(track.getTitle() + " " + track.getArtist());
                    }
                    if (id != null && !id.isEmpty()) {
                        track.setResolvedVideoId(id);
                    }
                    return id;
                }));
            }
            for (Future<String> f : futures) {
                try {
                    String id = f.get();
                    if (id != null && !id.isEmpty()) resolvedCount++;
                } catch (Exception ignored) {
                }
            }
        } finally {
            pool.shutdownNow();
        }
        return resolvedCount;
    }

    private static boolean prefersUnfilteredSearch(String query) {
        String q = query.toLowerCase(Locale.US);
        return q.contains("theme") || q.contains("teledrama") || q.contains("ost")
                || q.contains("video") || q.contains("live") || q.contains("cover")
                || q.contains("mashup") || q.contains("unplugged") || q.contains("remix");
    }

    @Nullable
    public static String searchSongVideoId(String query) {
        try {
            if (prefersUnfilteredSearch(query)) {
                String unfilteredId = queryFirstVideoId(new JSONObject().put("query", query));
                if (unfilteredId != null) return unfilteredId;
                return queryFirstVideoId(new JSONObject().put("query", query).put("params", SONGS_FILTER));
            }

            String songId = queryFirstVideoId(new JSONObject().put("query", query).put("params", SONGS_FILTER));
            if (songId != null) return songId;

            // Fallback to unfiltered search (videos/top results) when Songs filter returns nothing
            return queryFirstVideoId(new JSONObject().put("query", query));
        } catch (Exception ex) {
            Logger.printDebug(() -> "Track search failed for: " + query + " -> " + ex.getMessage());
            return null;
        }
    }

    @Nullable
    private static String queryFirstVideoId(JSONObject request) {
        try {
            JSONObject results = requestWebRemix(SEARCH_URL, request);
            List<JSONObject> rows = new ArrayList<>();
            collectRenderers(results, "musicResponsiveListItemRenderer", rows);
            if (rows.isEmpty()) return null;

            for (int i = 0; i < Math.min(3, rows.size()); i++) {
                List<JSONObject> found = new ArrayList<>();
                collectRenderers(rows.get(i), "playlistItemData", found);
                String id = found.isEmpty() ? "" : found.get(0).optString("videoId", "");
                if (!id.isEmpty()) return id;
            }
            return null;
        } catch (Exception ignored) {
            return null;
        }
    }

    public static void playPlaylistInApp(Context context, PlaylistPlan plan) {
        List<String> ids = new ArrayList<>();
        for (PlaylistPlan.TrackSuggestion t : plan.getTracks()) {
            String vid = t.getResolvedVideoId();
            if (vid != null && !vid.isEmpty() && !ids.contains(vid)) {
                ids.add(vid);
            }
            if (ids.size() >= 50) break;
        }

        if (ids.isEmpty()) {
            if (!plan.getTracks().isEmpty()) {
                PlaylistPlan.TrackSuggestion first = plan.getTracks().get(0);
                launchSearchPlay(context, first.getTitle() + " " + first.getArtist());
            }
            return;
        }

        if (ids.size() == 1) {
            launchWatchUri(context, Uri.parse(YT_MUSIC_WATCH_URL + ids.get(0)));
            return;
        }

        String listId = createTemporaryPlaylistId(ids);
        Uri watchUri = Uri.parse(YT_MUSIC_WATCH_URL + ids.get(0));
        if (listId != null && !listId.isEmpty()) {
            watchUri = watchUri.buildUpon().appendQueryParameter("list", listId).build();
        }
        launchWatchUri(context, watchUri);
    }

    public static void playSingleTrackInApp(Context context, PlaylistPlan.TrackSuggestion track) {
        String vid = track.getResolvedVideoId();
        if (vid != null && !vid.isEmpty()) {
            launchWatchUri(context, Uri.parse(YT_MUSIC_WATCH_URL + vid));
        } else {
            launchSearchPlay(context, track.getTitle() + " " + track.getArtist());
        }
    }

    @Nullable
    private static String createTemporaryPlaylistId(List<String> ids) {
        try {
            String url = TEMPORARY_PLAYLIST_URL + String.join(",", ids);
            HttpURLConnection conn = Requester.openConnection(url);
            conn.setConnectTimeout(6_000);
            conn.setReadTimeout(8_000);
            conn.setInstanceFollowRedirects(false);
            String location = conn.getHeaderField("Location");
            conn.disconnect();
            if (location == null) return null;
            return Uri.parse(location).getQueryParameter("list");
        } catch (Exception ex) {
            Logger.printDebug(() -> "Temporary playlist creation failed: " + ex.getMessage());
            return null;
        }
    }

    private static void launchWatchUri(Context context, Uri uri) {
        Intent intent = new Intent(Intent.ACTION_VIEW, uri);
        intent.setPackage(context.getPackageName());
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    private static void launchSearchPlay(Context context, String query) {
        Intent intent = new Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH);
        intent.putExtra(SearchManager.QUERY, query);
        intent.setPackage(context.getPackageName());
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    public static void loadThumbnail(@Nullable String videoId, ThumbnailCallback callback) {
        if (videoId == null || videoId.isEmpty()) {
            callback.onLoaded(null);
            return;
        }
        Bitmap cached = THUMB_CACHE.get(videoId);
        if (cached != null) {
            callback.onLoaded(cached);
            return;
        }
        IMAGE_EXECUTOR.execute(() -> {
            Bitmap bmp = null;
            HttpURLConnection conn = null;
            try {
                String thumbUrl = "https://i.ytimg.com/vi/" + videoId + "/mqdefault.jpg";
                conn = Requester.openConnection(thumbUrl);
                conn.setConnectTimeout(5_000);
                conn.setReadTimeout(6_000);
                try (InputStream is = conn.getInputStream()) {
                    bmp = BitmapFactory.decodeStream(is);
                }
                if (bmp != null) THUMB_CACHE.put(videoId, bmp);
            } catch (Exception ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
            final Bitmap finalBmp = bmp;
            MAIN_HANDLER.post(() -> callback.onLoaded(finalBmp));
        });
    }
}
