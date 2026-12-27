/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2625
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.requests;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;

import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.LyricsMerge;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.parsers.KRCParser;
import app.morphe.extension.music.patches.lyrics.parsers.LRCParser;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.utils.JsonUtils;

public final class LunaProvider extends ScoredSongProvider {

    private static final String SEARCH_URL = "https://api.qishui.com/luna/search/track";
    private static final String DETAIL_URL = "https://beta-luna.douyin.com/luna/h5/seo_track";

    private static final String SEARCH_UA =
            "com.luna.music/100198030 (Linux; U; Android 15; zh_CN_#Hans; ABR-AL80; Build/V417IR;tt-ok/3.12.13.19)";
    private static final String WEB_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";

    private static final long REQUEST_THROTTLE_MS = 250;
    private static final AtomicLong lastRequestTime = new AtomicLong(0);

    static String firstArtistName(JSONObject trackObj) {
        JSONArray artists = trackObj.optJSONArray("artists");
        if (artists != null && artists.length() > 0) {
            JSONObject first = artists.optJSONObject(0);
            if (first != null) {
                return first.optString("name", "");
            }
        }
        return "";
    }

    private static int scoreCandidate(JSONObject trackObj, TrackInfo track) {
        String title = trackObj.optString("name", "");
        String artist = "";
        JSONArray artists = trackObj.optJSONArray("artists");
        if (artists != null && artists.length() > 0) {
            JSONObject first = artists.optJSONObject(0);
            if (first != null) {
                artist = first.optString("name", "");
            }
        }
        final long durationMs = trackObj.optLong("duration", 0);
        return LyricsRequests.scoreTrackCandidate(title, artist,
                durationMs > 0 ? durationMs / 1000 : 0, track);
    }

    static boolean isOriginalTrack(JSONObject trackObj) {
        JSONObject label = trackObj.optJSONObject("label_info");
        return label != null && label.optBoolean("is_original", false);
    }

    private static HttpURLConnection openConnection(String url, String userAgent) throws IOException {
        return LyricsRequests.openConnection(url, Map.of("User-Agent", userAgent, "Accept", "*/*"));
    }

    private static String generateClientId() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        return String.valueOf(random.nextLong(10_000_000, 99_999_999))
                + random.nextLong(10_000_000, 99_999_999);
    }

    @Override
    public String name() {
        return "Luna";
    }

    @Override
    protected List<ScoredSong> fetchScoredSongs(TrackInfo track) throws Exception {
        return LyricsRequests.fetchCandidatesOrThrow(name(), searchTracks(track), trackObj -> {
            String trackId = trackObj.optString("id", "");
            Lyrics lyrics = trackId.isEmpty() ? null : fetchLyricsByTrackId(trackId);
            if (lyrics == null) {
                return null;
            }
            String title = trackObj.optString("name", "");
            String artist = firstArtistName(trackObj);
            final long durationSec = trackObj.optLong("duration", 0) / 1000;
            final int score = LyricsRequests.scoreLyricsCandidate(title, artist, durationSec, lyrics, track);
            return new ScoredSong(score, lyrics, title, artist, durationSec);
        });
    }

    private List<JSONObject> searchTracks(TrackInfo track) throws Exception {
        LyricsRequests.throttle(lastRequestTime, REQUEST_THROTTLE_MS);

        String keyword = track.artist() + " " + track.title();
        String deviceId = generateClientId();
        String installId = generateClientId();

        String url = SEARCH_URL
                + "?device_platform=android"
                + "&os=android"
                + "&ssmix=a"
                + "&cdid=46556f98-1720-4248-83da-62b74b60b46a"
                + "&channel=xiaomi_8478_64"
                + "&aid=386088"
                + "&app_name=luna"
                + "&version_code=100198030"
                + "&version_name=19.8.0"
                + "&manifest_version_code=100198030"
                + "&update_version_code=100198030"
                + "&resolution=1080*1920"
                + "&dpi=480"
                + "&device_type=ABR-AL80"
                + "&device_brand=HUAWEI"
                + "&language=zh"
                + "&os_api=35"
                + "&os_version=15"
                + "&ac=wifi"
                + "&device_model=ABR-AL80"
                + "&tz_name=Asia/Shanghai"
                + "&tz_offset=28800"
                + "&package=com.luna.music"
                + "&sim_region=cn"
                + "&iid=" + installId
                + "&device_id=" + deviceId
                + "&_rticket=" + System.currentTimeMillis()
                + "&q=" + LyricsRequests.encode(keyword)
                + "&cursor=0"
                + "&count=20";

        HttpURLConnection connection = openConnection(url, SEARCH_UA);
        if (LyricsRequests.hasFailed("Luna", connection)) {
            return new ArrayList<>();
        }

        JSONObject response = Requester.parseJSONObject(connection);
        JSONArray resultGroups = response.optJSONArray("result_groups");
        if (resultGroups == null || resultGroups.length() == 0) {
            return new ArrayList<>();
        }

        List<JSONObject> trackList = new ArrayList<>();
        for (JSONObject group : JsonUtils.objects(resultGroups)) {
            JSONArray data = group.optJSONArray("data");
            if (data == null) continue;
            for (JSONObject item : JsonUtils.objects(data)) {
                JSONObject meta = item.optJSONObject("meta");
                if (meta == null) continue;
                String itemType = meta.optString("item_type", "");
                if (!"track".equals(itemType)) continue;
                JSONObject entity = item.optJSONObject("entity");
                if (entity == null) continue;
                JSONObject trackObj = entity.optJSONObject("track");
                if (trackObj == null) continue;
                String id = trackObj.optString("id", "");
                if (!id.isEmpty()) {
                    trackList.add(trackObj);
                }
            }
        }

        trackList.sort((a, b) -> {
            int sa = scoreCandidate(a, track);
            int sb = scoreCandidate(b, track);
            if (isOriginalTrack(a)) sa += 10;
            if (isOriginalTrack(b)) sb += 10;
            return sb - sa;
        });
        return LyricsRequests.passingOrFirst(trackList, item -> scoreCandidate(item, track));
    }

    @Nullable
    private Lyrics fetchLyricsByTrackId(String trackId) throws Exception {
        LyricsRequests.throttle(lastRequestTime, REQUEST_THROTTLE_MS);

        String url = DETAIL_URL
                + "?track_id=" + LyricsRequests.encode(trackId)
                + "&device_platform=web";

        HttpURLConnection connection = openConnection(url, WEB_UA);
        if (LyricsRequests.hasFailed("Luna", connection)) {
            return null;
        }

        JSONObject response = Requester.parseJSONObject(connection);
        JSONObject lyricInfo = response.optJSONObject("lyric");
        if (lyricInfo == null) {
            return null;
        }

        String content = lyricInfo.optString("content", "");
        if (content.isEmpty()) {
            return null;
        }

        String type = lyricInfo.optString("type", "lrc");

        List<LyricsLine> lines;
        String formatType;

        if ("krc".equals(type)) {
            List<LyricsLine> yrcLines = KRCParser.parse(content);
            if (!yrcLines.isEmpty()) {
                lines = yrcLines;
                formatType = "krc";
            } else {
                lines = LRCParser.parseSynced(content);
                formatType = lines.isEmpty() ? "txt" : "lrc";
            }
        } else {
            List<LyricsLine> lrcLines = LRCParser.parseSynced(content);
            if (!lrcLines.isEmpty()) {
                lines = lrcLines;
                formatType = "lrc";
            } else {
                lines = LyricsRequests.parsePlainTextLines(content);
                formatType = "txt";
            }
        }

        if (lines.isEmpty()) {
            return null;
        }

        Map<String, List<LyricsLine>> translations = parseTranslations(lyricInfo, lines);
        List<String> songwriters = extractSongwriters(response);
        String sourceUrl = "https://www.douyin.com/qishui/song/" + trackId;

        return new Lyrics(lines, name(), !"txt".equals(formatType), null,
                translations != null && !translations.isEmpty() ? translations : null,
                null, songwriters, content, formatType, sourceUrl);
    }

    @Nullable
    private Map<String, List<LyricsLine>> parseTranslations(JSONObject lyricInfo, List<LyricsLine> original) {
        Map<String, List<LyricsLine>> result = new HashMap<>();

        JSONObject langTranslations = lyricInfo.optJSONObject("lang_translations");
        if (langTranslations != null) {
            Iterator<String> keys = langTranslations.keys();
            while (keys.hasNext()) {
                String lang = keys.next();
                JSONObject transObj = langTranslations.optJSONObject(lang);
                if (transObj == null) continue;
                String transContent = transObj.optString("content", "");
                if (transContent.isEmpty()) continue;
                String transType = transObj.optString("type", "lrc");

                List<LyricsLine> transLines;
                if ("krc".equals(transType)) {
                    transLines = KRCParser.parse(transContent);
                } else {
                    transLines = LRCParser.parseSynced(transContent);
                }

                if (!transLines.isEmpty()) {
                    List<LyricsLine> merged = LyricsMerge.mergeRomanization(original, transLines);
                    if (LyricsMerge.hasText(merged)) {
                        result.put(lang, merged);
                    }
                }
            }
        }

        if (result.isEmpty() && LyricsRequests.isSimplifiedChinese()) {
            JSONObject translations = lyricInfo.optJSONObject("translations");
            if (translations != null) {
                String cnContent = JsonUtils.findString(translations, "cn");
                if (cnContent != null && !cnContent.isEmpty()) {
                    List<LyricsLine> cnLines = LRCParser.parseSynced(cnContent);
                    if (!cnLines.isEmpty()) {
                        List<LyricsLine> merged = LyricsMerge.mergeRomanization(original, cnLines);
                        if (LyricsMerge.hasText(merged)) {
                            result.put(LyricsRequests.SIMPLIFIED_CHINESE, merged);
                        }
                    }
                }
            }
        }

        return result.isEmpty() ? null : result;
    }

    @Nullable
    private List<String> extractSongwriters(JSONObject response) {
        List<String> songwriters = new ArrayList<>();

        JSONObject track = response.optJSONObject("track");
        if (track == null) {
            JSONObject seoTrack = response.optJSONObject("seo_track");
            if (seoTrack != null) {
                track = seoTrack.optJSONObject("track");
            }
        }
        if (track == null) return null;

        JSONObject songMakerTeam = track.optJSONObject("song_maker_team");
        if (songMakerTeam == null) return null;

        songwriters.addAll(JsonUtils.strings(songMakerTeam.optJSONArray("composers"), "name"));
        songwriters.addAll(JsonUtils.strings(songMakerTeam.optJSONArray("lyricists"), "name"));
        return songwriters.isEmpty() ? null : songwriters;
    }
}
