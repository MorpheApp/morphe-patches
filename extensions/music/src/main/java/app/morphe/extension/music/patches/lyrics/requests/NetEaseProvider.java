/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2625
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.requests;

import android.os.SystemClock;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.LyricsMerge;
import app.morphe.extension.music.patches.lyrics.model.Word;
import app.morphe.extension.music.patches.lyrics.parsers.LRCParser;
import app.morphe.extension.music.patches.lyrics.utils.HtmlEntities;
import app.morphe.extension.music.patches.lyrics.utils.LyricsCrypto;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.utils.HashUtils;
import app.morphe.extension.shared.utils.JsonUtils;

/**
 * NetEase Cloud Music lyrics. Uses the EAPI endpoint, which exposes word-synced
 * (YRC) lyrics when available, otherwise line-synced LRC. Translations and
 * romanizations are intentionally ignored.
 */
public final class NetEaseProvider extends SongSearchProvider {

    private static final String EAPI_HOST = "https://interface.music.163.com";
    private static final String EAPI_KEY = "e82ckenh8dichen8";
    private static final String REGISTER_PATH = "/eapi/register/anonimous";

    private static final String NETEASE_USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; WOW64) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Safari/537.36 Chrome/91.0.4472.164 "
            + "NeteaseMusicDesktop/3.1.3.203419";
    private static final String APP_VER = "3.1.3.203419";
    private static final String DEVICEID_XOR_KEY = "3go8&$8*3*3h0k(2)2";

    private static final String[] MOTHERBOARD_MODES = {
            "MS-iCraft B760M WIFI", "ASUS ROG STRIX Z790", "MSI MAG B550 TOMAHAWK",
            "ASRock X670E Taichi", "GIGABYTE Z790 AORUS ELITE"
    };

    private static final Random RANDOM = new Random();

    private static final String deviceId = randomChars(32, "0123456789abcdef");
    private static final String clientSign = generateClientSign();
    private static final String osver = "Microsoft-Windows-10--build-" + (20000 + RANDOM.nextInt(10000)) + "-64bit";
    private static final String mode = MOTHERBOARD_MODES[RANDOM.nextInt(MOTHERBOARD_MODES.length)];
    private static final Map<String, String> cookieJar = new ConcurrentHashMap<>();
    private static final Pattern YRC_LINE = Pattern.compile("^\\[(\\d+),(\\d+)](.*)");
    private static final Pattern YRC_WORD = Pattern.compile("\\((\\d+),(\\d+),\\d+\\)([^()]*)");
    private static final Pattern LRC_TIME = Pattern.compile("\\[(\\d+):(\\d{2})(?:[.:](\\d{1,3}))?]");
    private static final Pattern RICH_JSON = Pattern.compile("^\\s*\\{\"");
    /** How long to wait before the next anonymous login after NetEase refused one. */
    private static final long LOGIN_RETRY_DELAY_MS = 30 * 60 * 1000;
    private static boolean initialized;
    /** {@link SystemClock#elapsedRealtime()} before which no anonymous login is tried. */
    private static long nextLoginTime;

    /** YRC files carry the credits as JSON lines mixed in with the timed lines. */
    private static List<String> parseYrcCredits(String yrc) {
        List<String> creditLines = new ArrayList<>();
        if (yrc.isEmpty()) {
            return creditLines;
        }
        for (String rawLine : yrc.split("\\r?\\n")) {
            String trimmed = rawLine.trim();
            if (!trimmed.startsWith("{")) {
                continue;
            }
            try {
                JSONObject obj = new JSONObject(trimmed);
                JSONArray parts = obj.optJSONArray("c");
                if (parts == null) {
                    continue;
                }
                String value = joinParts(parts);
                if (!value.isEmpty()) {
                    creditLines.add(value);
                }
            } catch (Exception ex) {
                Logger.printDebug(() -> "Could not parse NetEase user description", ex);
            }
        }
        return creditLines;
    }

    /**
     * @return The text of a line that is sent as JSON, such as a credit.
     */
    private static String joinParts(JSONArray parts) {
        StringBuilder text = new StringBuilder();
        for (JSONObject part : JsonUtils.objects(parts)) {
            text.append(HtmlEntities.decode(part.optString("tx", "")));
        }
        return text.toString().trim();
    }

    private static String optLyric(JSONObject root, String key) {
        JSONObject section = root.optJSONObject(key);
        return section == null ? "" : section.optString("lyric", "");
    }

    private static String filterJsonLines(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        StringBuilder builder = new StringBuilder(text.length());
        for (String rawLine : text.split("\\r?\\n")) {
            String trimmed = rawLine.trim();
            if (trimmed.startsWith("{")) {
                continue;
            }
            if (Utils.isNotEmpty(builder)) {
                builder.append('\n');
            }
            builder.append(rawLine);
        }
        return builder.toString();
    }

    @Override
    protected List<Song> searchSongs(String keyword) throws IOException, JSONException {
        List<JSONObject> candidates = searchCandidates(keyword);
        List<Song> songs = new ArrayList<>(candidates.size());
        for (JSONObject song : candidates) {
            songs.add(new Song(song, song.optString("name", ""), song.optString("artist", ""),
                    Math.max(0, song.optLong("duration", 0)) / 1000, null));
        }
        return songs;
    }

    private static List<JSONObject> searchCandidates(String keyword) throws IOException, JSONException {
        // NetEase refuses the EAPI search without a login.
        if (ensureInit()) {
            try {
                return searchByEapi(keyword);
            } catch (Exception ex) {
                Logger.printDebug(() -> "Could not search NetEase by EAPI", ex);
            }
        }
        return searchByCloudSearch(keyword);
    }

    private static List<JSONObject> searchByEapi(String keyword) throws IOException, JSONException {
        JSONObject root = eapiRequest("/eapi/search/song/list/page", new JSONObject()
                .put("limit", "30")
                .put("offset", "0")
                .put("keyword", keyword)
                .put("scene", "NORMAL")
                .put("needCorrect", "true"));
        if (!isSuccess(root)) {
            throw new IOException("NetEase search failed: " + root);
        }

        JSONArray resources = JsonUtils.findArray(root, "data", "resources");
        List<JSONObject> songs = new ArrayList<>();
        if (resources == null) {
            return songs;
        }
        for (JSONObject resource : JsonUtils.objects(resources)) {
            JSONObject simple = JsonUtils.findObject(resource, "baseInfo", "simpleSongData");
            if (simple != null) {
                JSONObject mapped = mapSong(simple);
                if (mapped != null) {
                    songs.add(mapped);
                }
            }
        }
        return songs;
    }

    private static List<JSONObject> searchByCloudSearch(String keyword) throws IOException, JSONException {
        String form = "s=" + LyricsRequests.encode(keyword) + "&type=1&offset=0&limit=30";
        HttpURLConnection connection = LyricsRequests.postForm(
                "https://music.163.com/api/cloudsearch/pc", form);
        if (LyricsRequests.hasFailed("NetEase", connection)) {
            return new ArrayList<>();
        }

        JSONObject root = Requester.parseJSONObject(connection);
        JSONArray songs = JsonUtils.findArray(root, "result", "songs");
        List<JSONObject> mapped = new ArrayList<>();
        if (songs == null) {
            return mapped;
        }
        for (JSONObject song : JsonUtils.objects(songs)) {
            JSONObject mappedSong = mapSong(song);
            if (mappedSong != null) {
                mapped.add(mappedSong);
            }
        }
        return mapped;
    }

    @Nullable
    private static JSONObject mapSong(JSONObject song) throws JSONException {
        if (song == null || !song.has("id")) {
            return null;
        }

        JSONObject mapped = new JSONObject();
        mapped.put("id", song.optLong("id"));
        mapped.put("name", song.optString("name", ""));

        JSONArray artists = song.optJSONArray("artists") != null
                ? song.optJSONArray("artists") : song.optJSONArray("ar");
        mapped.put("artist", joinArtists(artists));

        JSONObject album = song.optJSONObject("album") != null
                ? song.optJSONObject("album") : song.optJSONObject("al");
        mapped.put("album", album == null ? "" : album.optString("name", ""));

        long duration = song.optLong("duration", song.optLong("dt", 0));
        mapped.put("duration", duration);

        return mapped;
    }

    private static String joinArtists(JSONArray artists) {
        return String.join("/", JsonUtils.strings(artists, "name"));
    }

    /**
     * Logs in anonymously if needed. Requests at the same time wait for the same login.
     *
     * @return If the session is logged in.
     */
    private static synchronized boolean ensureInit() {
        if (initialized) {
            return true;
        }
        if (SystemClock.elapsedRealtime() < nextLoginTime) {
            return false;
        }
        resetPreCookies();
        try {
            String username = getAnonimousUsername();
            JSONObject root = registerAnonimous(
                    new JSONObject().put("username", username).put("e_r", true));
            if (!isSuccess(root)) {
                nextLoginTime = SystemClock.elapsedRealtime() + LOGIN_RETRY_DELAY_MS;
                Logger.printInfo(() -> "NetEase anonymous login refused: " + root);
                return false;
            }
            if (!cookieJar.containsKey("WNMCID")) {
                cookieJar.put("WNMCID", randomChars(6, "abcdefghijklmnopqrstuvwxyz") + "." + System.currentTimeMillis() + ".01.0");
            }
            initialized = true;
            return true;
        } catch (Exception ex) {
            Logger.printInfo(() -> "NetEase anonymous login error", ex);
            return false;
        }
    }

    private static synchronized void endSession() {
        initialized = false;
        resetPreCookies();
    }

    private static boolean isSuccess(JSONObject root) {
        return root.optInt("code") == 200;
    }

    private static void resetPreCookies() {
        cookieJar.clear();
        cookieJar.put("os", "pc");
        cookieJar.put("deviceId", deviceId);
        cookieJar.put("osver", osver);
        cookieJar.put("clientSign", clientSign);
        cookieJar.put("channel", "netease");
        cookieJar.put("mode", mode);
        cookieJar.put("appver", APP_VER);
    }

    private static JSONObject eapiRequest(String path, JSONObject params) throws IOException, JSONException {
        ensureInit();

        HttpURLConnection connection = postEapi(path, params);
        if (LyricsRequests.hasFailed("NetEase", connection)) {
            return new JSONObject();
        }

        String decrypted = readEapi(connection);
        if (decrypted.isEmpty()) {
            return new JSONObject();
        }

        JSONObject root = new JSONObject(decrypted);
        String code = String.valueOf(root.opt("code"));
        if ("301".equals(code) || "401".equals(code)) {
            endSession();
            throw new IOException("NetEase session invalid: " + decrypted);
        }
        return root;
    }

    private static JSONObject registerAnonimous(JSONObject params) throws IOException, JSONException {
        HttpURLConnection connection = postEapi(REGISTER_PATH, params);
        if (connection.getResponseCode() != Requester.HTTP_STATUS_CODE_SUCCESS) {
            // Counts as a refused login, which is not repeated right away.
            LyricsRequests.logFailure("NetEase", connection);
            return new JSONObject();
        }
        String decrypted = readEapi(connection);
        return decrypted.isEmpty() ? new JSONObject() : new JSONObject(decrypted);
    }

    private static HttpURLConnection postEapi(String path, JSONObject params) throws IOException, JSONException {
        String body = "params=" + buildEapiParams(path, params);
        Map<String, String> headers = new HashMap<>();
        headers.put("Referer", "https://music.163.com/");
        headers.put("User-Agent", NETEASE_USER_AGENT);
        headers.put("Accept", "*/*");
        headers.put("Host", "interface.music.163.com");
        String cookie = cookieHeader();
        if (!cookie.isEmpty()) {
            headers.put("Cookie", cookie);
        }
        return LyricsRequests.postForm(EAPI_HOST + path, body, headers);
    }

    /**
     * @return The decrypted response.
     */
    private static String readEapi(HttpURLConnection connection) throws IOException {
        captureCookies(connection);

        return decryptEapiResponse(connection);
    }

    private static String buildEapiParams(String path, JSONObject params) throws JSONException {
        JSONObject header = new JSONObject();
        header.put("clientSign", clientSign);
        header.put("osver", osver);
        header.put("deviceId", deviceId);
        header.put("os", "pc");
        header.put("appver", APP_VER);
        header.put("requestId", String.valueOf(System.currentTimeMillis()));

        params.put("header", header.toString());
        if (!params.has("e_r")) {
            params.put("e_r", true);
        }

        String actualPath = path.replace("/eapi/", "/api/");
        String paramsText = params.toString();
        String digest = HashUtils.hashHex(HashUtils.MD5,
                "nobody" + actualPath + "use" + paramsText + "md5forencrypt");
        String data = actualPath + "-36cd479b6b5-" + paramsText + "-36cd479b6b5-" + digest;
        return LyricsCrypto.aesEcbPkcs5EncryptHex(data, EAPI_KEY);
    }

    private static String decryptEapiResponse(HttpURLConnection connection) throws IOException {
        return LyricsCrypto.aesEcbPkcs5DecryptToString(Requester.parseBytes(connection), EAPI_KEY);
    }

    private static String getAnonimousUsername() {
        StringBuilder xored = new StringBuilder();
        for (int i = 0; i < deviceId.length(); i++) {
            char left = deviceId.charAt(i);
            char right = DEVICEID_XOR_KEY.charAt(i % DEVICEID_XOR_KEY.length());
            xored.append((char) (left ^ right));
        }
        byte[] md5 = HashUtils.hash(HashUtils.MD5, xored.toString());
        String base64Md5 = Base64.getEncoder().encodeToString(md5);
        String combined = deviceId + " " + base64Md5;
        return Base64.getEncoder().encodeToString(combined.getBytes(StandardCharsets.UTF_8));
    }

    private static void captureCookies(HttpURLConnection connection) {
        Map<String, List<String>> headerFields = connection.getHeaderFields();
        List<String> setCookies = headerFields.get("Set-Cookie");
        if (setCookies == null) {
            setCookies = headerFields.get("set-cookie");
        }
        if (setCookies == null) {
            return;
        }
        for (String line : setCookies) {
            if (line == null) {
                continue;
            }
            String pair = line.split(";", 2)[0];
            int index = pair.indexOf('=');
            if (index <= 0) {
                continue;
            }
            String key = pair.substring(0, index).trim();
            String value = pair.substring(index + 1).trim();
            if (!key.isEmpty() && !value.isEmpty()) {
                cookieJar.put(key, value);
            }
        }
    }

    private static String cookieHeader() {
        StringBuilder builder = new StringBuilder();
        for (Map.Entry<String, String> entry : cookieJar.entrySet()) {
            if (Utils.isNotEmpty(builder)) {
                builder.append("; ");
            }
            builder.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return builder.toString();
    }

    private static List<LyricsLine> parseNeteaseOriginalLyrics(String yrc, String lrc) {
        if (yrc != null && !yrc.isEmpty()) {
            List<LyricsLine> lines = parseYrc(yrc);
            if (!lines.isEmpty()) {
                return lines;
            }
        }

        if (lrc != null && RICH_JSON.matcher(lrc).find()) {
            return parseMixedNeteaseLyrics(lrc);
        }

        return parseLrc(lrc);
    }

    private static List<LyricsLine> parseYrc(String text) {
        List<LyricsLine> lines = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return lines;
        }

        for (String rawLine : text.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.startsWith("{")) {
                continue;
            }

            Matcher lineMatch = YRC_LINE.matcher(line);
            if (!lineMatch.matches()) {
                continue;
            }

            long lineStart = Long.parseLong(Objects.requireNonNull(lineMatch.group(1)));
            long lineDuration = Long.parseLong(Objects.requireNonNull(lineMatch.group(2)));
            long lineEnd = lineStart + lineDuration;
            String content = Objects.requireNonNull(lineMatch.group(3));

            List<Long> starts = new ArrayList<>();
            List<Long> durations = new ArrayList<>();
            List<int[]> marks = new ArrayList<>();
            Matcher wordMatch = YRC_WORD.matcher(content);
            while (wordMatch.find()) {
                starts.add(Long.parseLong(Objects.requireNonNull(wordMatch.group(1))));
                durations.add(Long.parseLong(Objects.requireNonNull(wordMatch.group(2))));
                marks.add(new int[]{wordMatch.start(), wordMatch.start(3)});
            }

            List<Word> words = new ArrayList<>();
            StringBuilder full = new StringBuilder();
            if (!marks.isEmpty() && marks.get(0)[0] > 0) {
                full.append(HtmlEntities.decode(content.substring(0, marks.get(0)[0])));
            }
            for (int i = 0; i < starts.size(); i++) {
                long wordStart = starts.get(i);
                long wordEnd = wordStart + durations.get(i);
                int segmentStart = marks.get(i)[1];
                int segmentEnd = i + 1 < marks.size() ? marks.get(i + 1)[0] : content.length();
                String wordText = HtmlEntities.decode(content.substring(segmentStart, segmentEnd));
                full.append(wordText);
                String trimmed = wordText.trim();
                if (trimmed.isEmpty()) {
                    // A timed space between words is kept in the line text only.
                    continue;
                }
                boolean endsWithSpace =
                        Character.isWhitespace(wordText.charAt(wordText.length() - 1));
                words.add(new Word(wordStart, wordEnd, trimmed, null, endsWithSpace));
            }
            if (words.isEmpty() && Utils.isEmpty(full) && !content.isEmpty()) {
                full.append(HtmlEntities.decode(content));
            }

            String fullText = full.toString().trim();
            if (fullText.isEmpty()) {
                continue;
            }
            lines.add(new LyricsLine(lineStart, lineEnd, fullText, words));
        }

        lines.sort(Comparator.comparingLong(LyricsLine::startTimeMs));
        return lines;
    }

    private static List<LyricsLine> parseLrc(String text) {
        if (text == null || text.isEmpty()) {
            return new ArrayList<>();
        }

        List<Item> items = new ArrayList<>();
        for (String rawLine : text.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            addTimeTaggedLine(line, items);
        }
        return toSortedLines(items);
    }

    private static List<LyricsLine> parseMixedNeteaseLyrics(String text) {
        List<Item> items = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return new ArrayList<>();
        }

        for (String rawLine : text.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }

            if (line.charAt(0) == '{') {
                try {
                    JSONObject obj = new JSONObject(line);
                    long start = obj.optLong("t", 0);
                    JSONArray parts = obj.optJSONArray("c");
                    if (parts == null) {
                        continue;
                    }
                    String value = joinParts(parts);
                    if (!value.isEmpty()) {
                        items.add(new Item(start, value));
                    }
                } catch (Exception ex) {
                    Logger.printDebug(() -> "Could not parse NetEase LRC item", ex);
                }
                continue;
            }

            addTimeTaggedLine(line, items);
        }
        return toSortedLines(items);
    }

    /**
     * Adds one line of {@code [mm:ss.xx] text}, once per timestamp it carries. A line with no
     * timestamp, or with nothing after the last one, adds nothing.
     */
    private static void addTimeTaggedLine(String line, List<Item> items) {
        Matcher timeMatch = LRC_TIME.matcher(line);
        List<Long> starts = new ArrayList<>();
        int lastEnd = -1;
        while (timeMatch.find()) {
            starts.add(parseTimeMs(timeMatch.group(1), timeMatch.group(2), timeMatch.group(3)));
            lastEnd = timeMatch.end();
        }
        if (starts.isEmpty()) {
            return;
        }
        String content = HtmlEntities.decode(line.substring(lastEnd).trim());
        if (content.isEmpty()) {
            return;
        }
        for (Long start : starts) {
            items.add(new Item(start, content));
        }
    }

    private static List<LyricsLine> toSortedLines(List<Item> items) {
        items.sort(Comparator.comparingLong(Item::start));
        List<LyricsLine> lines = new ArrayList<>(items.size());
        for (Item item : items) {
            lines.add(new LyricsLine(item.start(), item.text()));
        }
        return lines;
    }

    private static long parseTimeMs(String minutes, String seconds, String fraction) {
        long min = Long.parseLong(minutes);
        long sec = Long.parseLong(seconds);
        StringBuilder fractionText = new StringBuilder(fraction == null ? "0" : fraction);
        while (fractionText.length() < 3) {
            fractionText.append('0');
        }
        return (min * 60 + sec) * 1000 + Long.parseLong(fractionText.substring(0, 3));
    }

    private static String randomChars(int length, String alphabet) {
        StringBuilder builder = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            builder.append(alphabet.charAt(RANDOM.nextInt(alphabet.length())));
        }
        return builder.toString();
    }

    private static String randomMac() {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < 6; i++) {
            if (i > 0) {
                builder.append(':');
            }
            // The signature is read by the server, so the digits must always be ASCII.
            builder.append(String.format(Locale.US, "%02X", RANDOM.nextInt(256)));
        }
        return builder.toString();
    }

    private static String generateClientSign() {
        return randomMac() + "@@@" + randomChars(8, "ABCDEFGHIJKLMNOPQRSTUVWXYZ") + "@@@@@@" + randomChars(64, "0123456789abcdef");
    }

    public NetEaseProvider() {
        super(LyricsRequests.SOFT_MIN);
    }

    @Override
    public String name() {
        return "NetEase";
    }

    @Nullable
    @Override
    protected Lyrics fetchLyrics(JSONObject song) throws Exception {
        JSONObject root = eapiRequest("/eapi/song/lyric/v1", new JSONObject()
                .put("id", song.getLong("id"))
                .put("lv", "-1")
                .put("tv", "-1")
                .put("rv", "-1")
                .put("yv", "-1"));

        String yrc = optLyric(root, "yrc");
        String lrc = optLyric(root, "lrc");
        String tlyric = optLyric(root, "tlyric");
        String romalrc = optLyric(root, "romalrc");

        List<LyricsLine> lines = parseNeteaseOriginalLyrics(yrc, lrc);
        if (lines.isEmpty()) {
            return null;
        }

        List<String> creditLines = parseYrcCredits(yrc);

        List<LyricsLine> romaLines = romalrc.isEmpty() ? null : LRCParser.parseSynced(romalrc);
        List<LyricsLine> romanization = LyricsMerge.mergeRomanization(lines, romaLines);

        // NetEase writes this translation itself, in the Chinese the mainland uses.
        Map<String, List<LyricsLine>> translations = null;
        if (LyricsRequests.isSimplifiedChinese()) {
            List<LyricsLine> transLines = tlyric.isEmpty() ? null : LRCParser.parseSynced(tlyric);
            List<LyricsLine> translation = LyricsMerge.mergeRomanization(lines, transLines);
            translations = LyricsMerge.singleLanguageTranslations(
                    translation, LyricsRequests.SIMPLIFIED_CHINESE);
        }

        String rawFormat = filterJsonLines(!yrc.isEmpty() ? yrc : lrc);
        String formatType = !yrc.isEmpty() ? "yrc" : "lrc";
        long songId = song.getLong("id");
        String sourceUrl = "https://music.163.com/song?id=" + songId;
        return new Lyrics(lines, name(), true, romanization, translations, null,
                null, creditLines.isEmpty() ? null : creditLines, rawFormat, formatType, sourceUrl,
                null, null);
    }

    private record Item(long start, String text) {
    }
}
