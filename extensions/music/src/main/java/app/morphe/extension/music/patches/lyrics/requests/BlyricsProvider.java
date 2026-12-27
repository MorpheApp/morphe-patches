/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2625
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.requests;

import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;

import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.parsers.TTMLParser;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.utils.JsonUtils;

public final class BlyricsProvider implements LyricsProvider {

    private static final String BASE_URL = "https://api.betterlyrics.org/getLyrics";

    private static String baseUrl() {
        return LyricsEndpoints.base(BASE_URL, Settings.BLYRICS_ENDPOINT.get());
    }

    @Override
    public String name() {
        return "bLyrics";
    }

    @Nullable
    @Override
    public FetchResult fetch(TrackInfo track) throws Exception {
        if (!track.hasTitleAndArtist()) {
            return null;
        }

        StringBuilder url = new StringBuilder(baseUrl());
        url.append("?s=").append(LyricsRequests.encode(track.title()));
        url.append("&a=").append(LyricsRequests.encode(track.artist()));
        if (track.durationSeconds() > 0) {
            url.append("&d=").append(track.durationSeconds());
        }
        if (!track.album().isEmpty()) {
            url.append("&al=").append(LyricsRequests.encode(track.album()));
        }

        HttpURLConnection connection = null;
        try {
            connection = LyricsRequests.openConnection(url.toString());
            final int code = connection.getResponseCode();
            // Only 404 is a definitive miss; other errors must fail, not return null
            // (null would be cached as NOT_FOUND and never retried).
            if (code == Requester.HTTP_STATUS_CODE_NOT_FOUND) {
                return null;
            }
            if (code != Requester.HTTP_STATUS_CODE_SUCCESS) {
                LyricsRequests.logFailure(name(), connection);
                throw new IOException("bLyrics HTTP " + code);
            }
            JSONObject root = Requester.parseJSONObject(connection);
            String ttml = JsonUtils.findString(root, "ttml");
            if (ttml == null) {
                return null;
            }
            return FetchResult.blind(TTMLParser.ttmlToLyrics(ttml, name(), null));
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }
}
