/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2625
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.requests;

import android.util.Base64;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.math.BigInteger;
import java.net.HttpURLConnection;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import app.morphe.extension.music.patches.lyrics.model.CreditLink;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.LyricsMerge;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.parsers.LRCParser;
import app.morphe.extension.music.patches.lyrics.parsers.TTMLParser;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.utils.HashUtils;
import app.morphe.extension.shared.utils.JsonUtils;

public final class UnisonProvider implements LyricsProvider {

    private static final String BASE_URL = "https://unison.betterlyrics.org/lyrics";

    private static String baseUrl() {
        return LyricsEndpoints.base(BASE_URL, Settings.UNISON_ENDPOINT.get());
    }

    /** How many song+artist matches to ask for; the search response carries their lyrics. */
    private static final int SEARCH_LIMIT = 10;

    private static final String FALLBACK_KEY_ID =
            "0000000000000000000000000000000000000000000000000000000000000000";
    private static volatile String cachedKeyId;

    private static String getKeyId() {
        String cached = cachedKeyId;
        if (cached != null) {
            return cached;
        }
        synchronized (UnisonProvider.class) {
            if (cachedKeyId != null) {
                return cachedKeyId;
            }
            cachedKeyId = computeKeyId();
            return cachedKeyId;
        }
    }

    private static String computeKeyId() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec("secp256r1"));
            ECPublicKey publicKey = (ECPublicKey) generator.generateKeyPair().getPublic();
            String x = base64Url(publicKey.getW().getAffineX());
            String y = base64Url(publicKey.getW().getAffineY());
            String canonical = "{\"crv\":\"P-256\",\"kty\":\"EC\",\"x\":\"" + x + "\",\"y\":\"" + y + "\"}";
            return HashUtils.hashHex(HashUtils.SHA_256, canonical);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not compute Unison key ID", ex);
            return FALLBACK_KEY_ID;
        }
    }

    static String base64Url(BigInteger value) {
        byte[] bytes = value.toByteArray();
        byte[] coordinate = new byte[32];
        int srcPos = 0;
        if (bytes.length > 32 && bytes[0] == 0) {
            srcPos = 1;
        }
        final int copyLen = Math.min(32, bytes.length - srcPos);
        System.arraycopy(bytes, srcPos, coordinate, 32 - copyLen, copyLen);
        return Base64.encodeToString(coordinate,
                Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
    }

    static String sourceUrl(String videoId, long lyricsId) {
        String url = "https://unison.betterlyrics.org/song/" + videoId;
        return lyricsId > 0 ? url + "?variantId=" + lyricsId : url;
    }

    /** Keeps the submitter credit and attaches a hidden link to their Unison profile. */
    @Nullable
    private static Lyrics withSubmitter(@Nullable Lyrics lyrics, @Nullable String submitter,
                                        @Nullable String submitterKeyId) {
        if (submitter == null || submitter.isEmpty()) {
            return lyrics;
        }
        String credit = "Submitted by " + submitter;
        if (submitterKeyId != null && !submitterKeyId.isEmpty()) {
            credit = CreditLink.withUrl(credit,
                    "https://unison.betterlyrics.org/curator/" + submitterKeyId);
        }
        return LyricsMerge.addCredit(lyrics, credit);
    }

    @Override
    public String name() {
        return "Unison";
    }

    @Override
    public boolean hasCandidates() {
        return true;
    }

    @Nullable
    @Override
    public FetchResult fetch(TrackInfo track) {
        return fetch(track, RequestContext.none());
    }

    @Nullable
    @Override
    public FetchResult fetch(TrackInfo track, RequestContext context) {
        String videoId = context.videoId();
        if (videoId == null || videoId.isEmpty()) {
            return null;
        }
        String title = track.title() != null ? track.title() : "";
        String artist = track.artist() != null ? track.artist() : "";
        final long videoLengthMs = context.videoLengthMs();
        final int duration = videoLengthMs > 0
                ? (int) (videoLengthMs / 1000)
                : track.durationSeconds();
        String album = track.album();

        return FetchResult.of(fetchByVideoId(videoId, title, artist, duration, album));
    }

    @Override
    public List<Lyrics.ScoredLyrics> fetchCandidates(TrackInfo track) throws IOException {
        return fetchCandidates(track, RequestContext.none());
    }

    @Override
    public List<Lyrics.ScoredLyrics> fetchCandidates(TrackInfo track, RequestContext context)
            throws IOException {
        String videoId = context.videoId();
        JSONObject root = videoId == null || videoId.isEmpty() ? null
                : request(baseUrl() + "/variants/" + LyricsRequests.encode(videoId));
        JSONArray data = JsonUtils.findArray(root, "data");
        if (data == null) {
            return Collections.emptyList();
        }
        return LyricsRequests.videoIdCandidates(visibleEntries(data), "voteCount",
                variant -> parseVariant(variant, videoId));
    }

    /**
     * Searches by the user's title and artist; automatic lookups stay keyed by video id.
     */
    @Nullable
    @Override
    public FetchResult fetchBySearch(TrackInfo track) {
        return LyricsRequests.firstSearchHitLyrics(searchHits(track),
                hit -> parseVariant(hit.variant(), hit.videoId()), track);
    }

    @Override
    public List<Lyrics.ScoredLyrics> fetchCandidatesBySearch(TrackInfo track) {
        return LyricsRequests.scoreSearchHitLyrics(searchHits(track),
                hit -> parseVariant(hit.variant(), hit.videoId()), track);
    }

    /** The song+artist matches worth parsing, the best first. */
    private List<SearchHit> searchHits(TrackInfo track) {
        if (!track.hasTitleAndArtist()) {
            return Collections.emptyList();
        }
        JSONObject root = request(baseUrl() + "/search?song=" + LyricsRequests.encode(track.title())
                + "&artist=" + LyricsRequests.encode(track.artist()) + "&limit=" + SEARCH_LIMIT);
        return rankSearchHits(JsonUtils.findArray(root, "data"), track);
    }

    /**
     * Ranks hits by the shared match score, keeping one fallback when none passes.
     */
    static List<SearchHit> rankSearchHits(@Nullable JSONArray data, TrackInfo track) {
        return LyricsRequests.rankSearchHits(visibleEntries(data), "song", "artist", "duration",
                track, (entry, videoId, title, artist, durationSec, score) ->
                        new SearchHit(videoId, title, artist, durationSec, score, entry));
    }

    /** The entries of a response that are not hidden. */
    private static List<JSONObject> visibleEntries(@Nullable JSONArray data) {
        List<JSONObject> entries = JsonUtils.objects(data);
        entries.removeIf(entry -> entry.optBoolean("hidden", false));
        return entries;
    }

    /** One song+artist match, with the lyric object the search response already carries. */
    record SearchHit(String videoId, String title, String artist, long durationSec, int score,
                     JSONObject variant) implements LyricsRequests.ScoredSearchHit {
    }

    @Nullable
    private Lyrics fetchByVideoId(String videoId, String title, String artist,
                                  int duration, String album) {
        StringBuilder url = new StringBuilder(baseUrl())
                .append("?v=").append(LyricsRequests.encode(videoId));
        if (!title.isEmpty()) {
            url.append("&song=").append(LyricsRequests.encode(title));
        }
        if (!artist.isEmpty()) {
            url.append("&artist=").append(LyricsRequests.encode(artist));
        }
        if (duration > 0) {
            url.append("&duration=").append(duration);
        }
        if (album != null && !album.isEmpty()) {
            url.append("&album=").append(LyricsRequests.encode(album));
        }
        JSONObject root = request(url.toString());
        JSONObject data = JsonUtils.findObject(root, "data");
        return data == null ? null : parseVariant(data, videoId);
    }

    /** The response of the API, or null when it has nothing for the video. */
    @Nullable
    private JSONObject request(String url) {
        HttpURLConnection connection = null;
        try {
            connection = LyricsRequests.openConnection(url);
            connection.setRequestProperty("X-Key-ID", getKeyId());
            final int code = connection.getResponseCode();
            if (code == 404) {
                return null;
            }
            if (LyricsRequests.hasFailed(name(), connection)) {
                return null;
            }
            return Requester.parseJSONObject(connection);
        } catch (IOException | JSONException ex) {
            Logger.printDebug(() -> "Could not fetch Unison lyrics", ex);
            return null;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /** One submitted lyric, in the format it was submitted in. */
    @Nullable
    private Lyrics parseVariant(JSONObject variant, String videoId) {
        String format = JsonUtils.findString(variant, "format");
        String lyrics = JsonUtils.findString(variant, "lyrics");
        if (format == null || lyrics == null) {
            return null;
        }
        JSONObject submitter = variant.optJSONObject("submitter");
        String submitterName = JsonUtils.findString(submitter, "displayName");
        String submitterKeyId = JsonUtils.findString(submitter, "keyId");
        final long lyricsId = variant.optLong("id", 0);
        return withSubmitter(withInfo(
                parseLyrics(format, lyrics, videoId, lyricsId), variant),
                submitterName, submitterKeyId);
    }

    @Nullable
    private Lyrics parseLyrics(String format, String lyrics, String videoId, long lyricsId) {
        switch (format.toLowerCase(Locale.ROOT)) {
            case "ttml":
                return TTMLParser.ttmlToLyrics(lyrics, name(), sourceUrl(videoId, lyricsId));
            case "lrc":
                LRCParser.LrcParseResult result = LRCParser.parseSyncedWithCreditLines(lyrics);
                if (result.lines.isEmpty()) {
                    return null;
                }
                return new Lyrics(result.lines, name(), true,
                        null, null, null,
                        null, result.creditLines.isEmpty() ? null : result.creditLines,
                        lyrics, "lrc", sourceUrl(videoId, lyricsId), null, null);
            case "plain":
                List<LyricsLine> plain = LRCParser.parsePlain(lyrics);
                if (plain.isEmpty()) {
                    return null;
                }
                return new Lyrics(plain, name(), false,
                        null, null, null, null, lyrics, "plain", sourceUrl(videoId, lyricsId));
            default:
                return null;
        }
    }

    private static final String UNISON_ALBUM_PREFIX = "Album: ";
    private static final String UNISON_ARTIST_PREFIX = "Artist: ";

    /**
     /** Surfaces Unison's song metadata as credits; {@link Lyrics} has no dedicated fields. */
    @Nullable
    private static Lyrics withInfo(@Nullable Lyrics lyrics, JSONObject variant) {
        if (lyrics == null) {
            return null;
        }
        String album = JsonUtils.findString(variant, "album");
        String artist = JsonUtils.findString(variant, "artist");
        Lyrics result = lyrics;
        if (album != null && !album.isEmpty()) {
            result = LyricsMerge.addCredit(result, UNISON_ALBUM_PREFIX + album);
        }
        if (artist != null && !artist.isEmpty()) {
            result = LyricsMerge.addCredit(result, UNISON_ARTIST_PREFIX + artist);
        }
        return result;
    }
}
