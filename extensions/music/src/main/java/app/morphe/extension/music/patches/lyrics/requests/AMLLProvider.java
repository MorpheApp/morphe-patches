/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2625
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.requests;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicLong;

import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.MetadataCleaner;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.parsers.TTMLParser;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.utils.JsonUtils;

public final class AMLLProvider implements LyricsProvider {

    private static final String BASE_URL = "https://api.amll.dev/v1/lyrics";

    private static String baseUrl() {
        return LyricsEndpoints.base(BASE_URL, Settings.AMLL_ENDPOINT.get());
    }

    private static final long REQUEST_THROTTLE_MS = 500;

    private static final AtomicLong lastRequestTime = new AtomicLong(0);

    @Nullable
    private static String sourceUrl(JSONObject getData, JSONObject best) {
        String file = firstPath(getData);
        if (file == null) {
            file = firstPath(best);
        }
        if (file == null || file.isEmpty()) {
            return null;
        }
        return "https://amlldb.bikonoo.com/view-lyric.html?file=" + file;
    }

    @Nullable
    private static String firstPath(JSONObject object) {
        for (String key : new String[]{"path", "file", "filename", "filePath"}) {
            String value = JsonUtils.findString(object, key);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    @Override
    public String name() {
        return "AMLL";
    }

    @Override
    public boolean hasCandidates() {
        return true;
    }

    @Nullable
    @Override
    public FetchResult fetch(TrackInfo track) throws Exception {
        if (!track.hasTitleAndArtist()) {
            return null;
        }

        String title = track.title().trim();
        String cleanArtist = MetadataCleaner.cleanArtist(track.artist());
        String artist = cleanArtist.isEmpty() ? track.artist().trim() : cleanArtist;

        List<Callable<JSONObject>> searches = new ArrayList<>();
        searches.add(() -> searchBest(title, artist, track.album()));
        if (track.album() != null && !track.album().isEmpty()) {
            searches.add(() -> searchBest(title, artist, null));
        }
        if (!artist.equalsIgnoreCase(track.artist().trim())) {
            searches.add(() -> searchBest(title, track.artist().trim(), null));
        }
        JSONObject best = LyricsRequests.firstResult(name(), searches, Callable::call);
        if (best == null) {
            return null;
        }
        final long lyricId = best.optLong("id", -1);
        if (lyricId < 0) {
            return null;
        }

        HttpURLConnection getConnection = null;
        try {
            LyricsRequests.throttle(lastRequestTime, REQUEST_THROTTLE_MS);
            getConnection = LyricsRequests.openConnection(
                    baseUrl() + "/get?id=" + lyricId + "&format=ttml");
            if (LyricsRequests.hasFailed(name(), getConnection)) {
                return null;
            }
            JSONObject getRoot = Requester.parseJSONObject(getConnection);
            JSONObject getData = getRoot.optJSONObject("data");
            if (getData == null) {
                return null;
            }
            String ttml = JsonUtils.findString(getData, "lyrics");
            if (ttml == null) {
                return null;
            }
            Lyrics lyrics = TTMLParser.ttmlToLyrics(ttml, name(), sourceUrl(getData, best));
            return FetchResult.searched(lyrics,
                    JsonUtils.strings(best.optJSONArray("musicNames")),
                    JsonUtils.strings(best.optJSONArray("artistNames")),
                    0L, track);
        } finally {
            if (getConnection != null) {
                getConnection.disconnect();
            }
        }
    }

    @Nullable
    private JSONObject searchBest(String title, String artist, @Nullable String album)
            throws IOException, JSONException {
        HttpURLConnection searchConnection = null;
        try {
            String searchUrl = String.format(
                    "%s/search?musicName=%s&artistName=%s",
                    baseUrl(),
                    LyricsRequests.encode(title),
                    LyricsRequests.encode(artist)
            );

            if (album != null && !album.isEmpty()) {
                searchUrl += "&albumName=" + LyricsRequests.encode(album);
            }

            LyricsRequests.throttle(lastRequestTime, REQUEST_THROTTLE_MS);
            searchConnection = LyricsRequests.openConnection(searchUrl);
            if (LyricsRequests.hasFailed(name(), searchConnection)) {
                return null;
            }
            JSONObject searchRoot = Requester.parseJSONObject(searchConnection);
            JSONObject searchData = searchRoot.optJSONObject("data");
            if (searchData == null) {
                return null;
            }
            JSONArray items = searchData.optJSONArray("items");
            if (items == null || items.length() == 0) {
                return null;
            }
            JSONObject best = items.optJSONObject(0);
            if (best == null || best.optLong("id", -1) < 0) {
                return null;
            }
            return best;
        } finally {
            if (searchConnection != null) {
                searchConnection.disconnect();
            }
        }
    }
}
