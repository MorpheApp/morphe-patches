/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3041
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.requests;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import app.morphe.extension.music.patches.lyrics.LyricsProviders;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.parsers.TTMLParser;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.utils.JsonUtils;

public final class LunaBeatProvider extends ScoredSongProvider {

    private static final String BASE_URL = "https://2755337087.github.io/ttml-hub/";

    private static String baseUrl() {
        return LyricsEndpoints.directory(BASE_URL, Settings.LUNABEAT_ENDPOINT.get());
    }

    private static final long REQUEST_THROTTLE_MS = 500;

    private static final AtomicLong lastRequestTime = new AtomicLong(0);
    private static final CountDownLatch lunabeatIndexLatch = new CountDownLatch(1);
    private static final AtomicBoolean lunabeatLoadStarted = new AtomicBoolean(false);
    private static volatile List<Song> lunabeatSongs = Collections.emptyList();
    private static volatile String lunabeatCachedRevision;

    public static void preloadIndex() {
        if (!Settings.LYRICS_ENABLED.get() || !LyricsProviders.isProviderEnabled("LunaBeat")) {
            return;
        }
        startIndexLoad();
    }

    private static void startIndexLoad() {
        if (!lunabeatLoadStarted.compareAndSet(false, true)) {
            return;
        }
        try {
            doPreloadIndex();
        } catch (Exception ex) {
            Logger.printInfo(() -> "LunaBeat index preload failed", ex);
        } finally {
            lunabeatIndexLatch.countDown();
        }
    }

    private static void doPreloadIndex() {
        String revision = fetchRevision();
        if (revision == null) {
            return;
        }
        if (revision.equals(lunabeatCachedRevision)) {
            return;
        }

        List<Song> songs = fetchSongIndex();
        if (songs == null || songs.isEmpty()) {
            return;
        }

        lunabeatSongs = songs;
        lunabeatCachedRevision = revision;
    }

    @Nullable
    private static String fetchRevision() {
        HttpURLConnection conn = null;
        try {
            LyricsRequests.throttle(lastRequestTime, REQUEST_THROTTLE_MS);
            conn = LyricsRequests.openConnection(baseUrl() + "api/v1/manifest.json");
            if (conn.getResponseCode() != Requester.HTTP_STATUS_CODE_SUCCESS) {
                return null;
            }
            JSONObject manifest = Requester.parseJSONObject(conn);
            String revision = manifest.optString("revision");
            return revision.isEmpty() ? null : revision;
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not fetch LunaBeat manifest revision", ex);
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    @Nullable
    private static List<Song> fetchSongIndex() {
        HttpURLConnection conn = null;
        try {
            LyricsRequests.throttle(lastRequestTime, REQUEST_THROTTLE_MS);
            conn = LyricsRequests.openConnection(baseUrl() + "api/v1/songs.json");
            if (conn.getResponseCode() != Requester.HTTP_STATUS_CODE_SUCCESS) {
                return null;
            }
            JSONObject root = Requester.parseJSONObject(conn);
            JSONArray songs = root.optJSONArray("songs");
            if (songs == null) return null;

            List<Song> result = new ArrayList<>(songs.length());
            for (JSONObject obj : JsonUtils.objects(songs)) {
                String id = obj.optString("id", "");
                String title = obj.optString("title", "");
                String path = obj.optString("path", "");
                if (id.isEmpty() || title.isEmpty() || path.isEmpty()) continue;

                JSONArray artistsArr = obj.optJSONArray("artists");
                String[] artists = new String[artistsArr != null ? artistsArr.length() : 0];
                for (int a = 0; a < artists.length; a++) {
                    artists[a] = artistsArr.optString(a, "");
                }

                String album = obj.optString("album", "");
                String sha256 = obj.optString("sha256", "");

                result.add(new Song(id, title, artists, album, path, sha256));
            }
            return result;
        } catch (Exception ex) {
            Logger.printInfo(() -> "LunaBeat songs.json fetch failed", ex);
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void ensureIndexLoaded() {
        if (lunabeatSongs != null && !lunabeatSongs.isEmpty()) {
            return;
        }
        startIndexLoad();
        try {
            boolean completed = lunabeatIndexLatch.await(5, TimeUnit.SECONDS);
            if (!completed) {
                Logger.printDebug(() -> "Timeout waiting for LunaBeat index latch");
            }
        } catch (InterruptedException ex) {
            Logger.printDebug(() -> "Interrupted waiting for LunaBeat index latch", ex);
            Thread.currentThread().interrupt();
        }
    }

    static String normalizeLunabeat(@Nullable String s) {
        if (s == null) return "";
        return Normalizer.normalize(s, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT)
                .replaceAll("[\\s·・.\\-_]", "");
    }

    @Override
    public String name() {
        return "LunaBeat";
    }

    @Override
    protected List<ScoredSong> fetchScoredSongs(TrackInfo track) throws Exception {
        ensureIndexLoaded();
        if (lunabeatSongs.isEmpty()) {
            throw new IOException("LunaBeat index is not loaded");
        }

        List<Song> matches = searchLunabeatIndex(track);
        if (matches.isEmpty()) {
            return Collections.emptyList();
        }

        List<ScoredSong> scored = new ArrayList<>(matches.size());
        Exception failure = null;
        for (Song song : matches) {
            if (scored.size() >= LyricsRequests.MAX_CANDIDATES) break;
            String artist = song.artists.length > 0 ? song.artists[0] : "";
            int trackScore = LyricsRequests.scoreTrackCandidate(song.title(), artist, 0, track);
            if (trackScore < LyricsRequests.SOFT_MIN && !scored.isEmpty()) {
                continue;
            }
            Lyrics lyrics;
            try {
                lyrics = fetchLunabeatLyrics(song);
            } catch (Exception ex) {
                Logger.printDebug(() -> "Could not fetch LunaBeat lyrics", ex);
                failure = ex;
                continue;
            }
            if (lyrics != null && !lyrics.isEmpty()) {
                int score = LyricsRequests.scoreTrackCandidate(song.title(), artist, 0, track)
                        + LyricsRequests.syncRank(lyrics);
                scored.add(new ScoredSong(score, lyrics, song.title(), artist, 0L));
            }
        }
        if (scored.isEmpty() && failure != null) {
            throw failure;
        }

        return scored;
    }

    private List<Song> searchLunabeatIndex(TrackInfo track) {
        String nt = normalizeLunabeat(track.title());
        String na = normalizeLunabeat(track.artist());

        List<Song> result = new ArrayList<>();
        for (Song song : lunabeatSongs) {
            if (!normalizeLunabeat(song.title()).equals(nt)) continue;

            boolean artistMatch = false;
            for (String a : song.artists) {
                if (normalizeLunabeat(a).equals(na)) {
                    artistMatch = true;
                    break;
                }
            }
            if (artistMatch) {
                result.add(song);
            }
        }
        return result;
    }

    @Nullable
    private Lyrics fetchLunabeatLyrics(Song song) throws IOException {
        String url = baseUrl() + song.path;
        HttpURLConnection conn = null;
        try {
            LyricsRequests.throttle(lastRequestTime, REQUEST_THROTTLE_MS);
            conn = LyricsRequests.openConnection(url);
            if (LyricsRequests.hasFailed(name(), conn)) {
                return null;
            }

            String ttml = Requester.parseString(conn);

            return TTMLParser.ttmlToLyrics(ttml, name(), null);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    record Song(String id, String title, String[] artists, String album,
                String path, String sha256) {
    }
}
