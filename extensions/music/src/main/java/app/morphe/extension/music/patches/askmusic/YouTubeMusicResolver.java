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

import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.List;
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
     * Resolves videoIds for all tracks in parallel using Morphe's built-in WebRequests search.
     */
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

    @Nullable
    public static String searchSongVideoId(String query) {
        try {
            JSONObject request = new JSONObject()
                    .put("query", query)
                    .put("params", SONGS_FILTER);
            JSONObject results = requestWebRemix(SEARCH_URL, request);
            List<JSONObject> rows = new ArrayList<>();
            collectRenderers(results, "musicResponsiveListItemRenderer", rows);
            if (rows.isEmpty()) return null;

            List<JSONObject> found = new ArrayList<>();
            collectRenderers(rows.get(0), "playlistItemData", found);
            String id = found.isEmpty() ? "" : found.get(0).optString("videoId", "");
            return id.isEmpty() ? null : id;
        } catch (Exception ex) {
            Logger.printDebug(() -> "Track search failed for: " + query + " -> " + ex.getMessage());
            return null;
        }
    }

    /**
     * Loads and plays all resolved tracks inside YouTube Music as a temporary playable queue.
     */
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
                if (bmp != null) {
                    THUMB_CACHE.put(videoId, bmp);
                }
            } catch (Exception ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
            final Bitmap finalBmp = bmp;
            MAIN_HANDLER.post(() -> callback.onLoaded(finalBmp));
        });
    }
}
