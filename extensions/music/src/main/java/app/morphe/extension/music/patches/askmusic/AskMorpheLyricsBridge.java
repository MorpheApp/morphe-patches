package app.morphe.extension.music.patches.askmusic;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.music.patches.lyrics.LyricsMatch;
import app.morphe.extension.music.patches.lyrics.LyricsProviders;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.requests.LyricsProvider;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.requests.Requester;

public final class AskMorpheLyricsBridge {

    private static final String ALL_SEARCHABLE_FALLBACK_ORDER =
            "LRCLIB,Genius,LyricsPlus,SimpMusic,Musixmatch,Apple,NetEase,QQ,KuGou,";

    public static final class LyricsCardData {
        public final String title;
        public final String artist;
        public final String provider;
        public final String lyricsText;
        public final String meaningText;
        @Nullable public final String videoId;
        public final boolean showMeaningFirst;

        public LyricsCardData(String title, String artist, String provider,
                              String lyricsText, String meaningText,
                              @Nullable String videoId, boolean showMeaningFirst) {
            this.title = title;
            this.artist = artist;
            this.provider = provider;
            this.lyricsText = lyricsText;
            this.meaningText = meaningText;
            this.videoId = videoId;
            this.showMeaningFirst = showMeaningFirst;
        }
    }

    private AskMorpheLyricsBridge() {}

    @Nullable
    public static LyricsCardData fetchVerifiedLyrics(String rawTitle, String rawArtist) {
        String title = cleanMeta(rawTitle);
        String artist = cleanMeta(rawArtist);
        if (title.isEmpty()) return null;

        String videoId = YouTubeMusicResolver.searchSongVideoId(
                artist.isEmpty() ? title : (title + " " + artist));

        if (artist.isEmpty()) {
            List<String> ytm = YouTubeMusicResolver.searchLiveCandidates(title, 1);
            if (!ytm.isEmpty() && ytm.get(0).contains("—")) {
                String[] parts = ytm.get(0).split("—", 2);
                String candidateTitle = cleanMeta(parts[0]);
                String candidateArtist = cleanMeta(parts[1].split("•", 2)[0]);
                if (!candidateTitle.isEmpty()) title = candidateTitle;
                if (!candidateArtist.isEmpty()) artist = candidateArtist;
            }
        }

        // Split multi-artist strings (e.g. "Pritam & Arijit Singh" -> try primary too)
        String primaryArtist = artist;
        if (artist.contains("&")) {
            String[] split = artist.split("&");
            primaryArtist = split[split.length - 1].trim();
        } else if (artist.contains(",")) {
            primaryArtist = artist.split(",", 2)[0].trim();
        }

        // 1. Try user-configured Morphe providers
        List<LyricsProvider> userProviders = LyricsProviders.searchableProviders(
                LyricsProviders.providersInOrder(Settings.LYRICS_SOURCE.get()));
        LyricsCardData found = queryProviderList(userProviders, title, artist, videoId);
        if (found != null) return found;

        // 2. Fallback to all searchable Morphe providers (includes Genius, LyricsPlus, Musixmatch, LRCLIB, etc.)
        List<LyricsProvider> allProviders = LyricsProviders.searchableProviders(
                LyricsProviders.providersInOrder(ALL_SEARCHABLE_FALLBACK_ORDER));
        found = queryProviderList(allProviders, title, primaryArtist, videoId);
        if (found != null) return found;

        // 3. Final safety net: direct LRCLIB public search (ignores unknown duration=0)
        return fetchFromLrclibSearch(title, primaryArtist, videoId);
    }

    @Nullable
    private static LyricsCardData queryProviderList(List<LyricsProvider> providers,
                                                      String title,
                                                      String artist,
                                                      @Nullable String videoId) {
        if (providers == null || providers.isEmpty()) return null;
        TrackInfo track = new TrackInfo(title, artist, "", 0);

        int batchSize = 6;
        for (int start = 0; start < providers.size(); start += batchSize) {
            int end = Math.min(providers.size(), start + batchSize);
            List<LyricsProvider> batch = providers.subList(start, end);

            ExecutorService pool = Executors.newFixedThreadPool(batch.size());
            try {
                List<Future<LyricsProvider.FetchResult>> futures = new ArrayList<>();
                for (LyricsProvider provider : batch) {
                    futures.add(pool.submit(() -> {
                        try {
                            LyricsProvider.FetchResult res = provider.fetchBySearch(track);
                            if (res != null && LyricsMatch.isValidLyrics(res.lyrics(), track)) {
                                return res;
                            }
                        } catch (Exception ex) {
                            Logger.printDebug(() -> "Ask Morphe provider "
                                    + provider.name() + " skipped: " + ex.getMessage());
                        }
                        return null;
                    }));
                }

                for (Future<LyricsProvider.FetchResult> f : futures) {
                    try {
                        LyricsProvider.FetchResult res = f.get(7, TimeUnit.SECONDS);
                        if (res != null && res.lyrics() != null) {
                            String plain = toPlainText(res.lyrics());
                            if (!plain.isEmpty()) {
                                String finalTitle = (res.sourceTitle() != null && !res.sourceTitle().isEmpty())
                                        ? res.sourceTitle() : title;
                                String finalArtist = (res.sourceArtist() != null && !res.sourceArtist().isEmpty())
                                        ? res.sourceArtist() : artist;
                                String source = (res.lyrics().providerName() != null && !res.lyrics().providerName().isEmpty())
                                        ? res.lyrics().providerName() : "Morphe Lyrics";
                                return new LyricsCardData(finalTitle, finalArtist, source, plain, "", videoId, false);
                            }
                        }
                    } catch (Exception ignored) {
                    }
                }
            } finally {
                pool.shutdownNow();
            }
        }
        return null;
    }

    @Nullable
    private static LyricsCardData fetchFromLrclibSearch(String title, String artist, @Nullable String videoId) {
        HttpURLConnection conn = null;
        try {
            String query = artist.isEmpty() ? title : (title + " " + artist);
            String url = "https://lrclib.net/api/search?q=" + URLEncoder.encode(query, "UTF-8");
            conn = Requester.openConnection(url);
            conn.setConnectTimeout(6_000);
            conn.setReadTimeout(7_000);
            conn.setRequestProperty("User-Agent", "MorpheAskMusic/1.0");
            if (conn.getResponseCode() < 200 || conn.getResponseCode() >= 300) return null;

            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }

            JSONArray arr = new JSONArray(sb.toString());
            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item == null) continue;
                String plain = item.optString("plainLyrics", "").trim();
                if (plain.isEmpty()) {
                    String synced = item.optString("syncedLyrics", "").trim();
                    if (!synced.isEmpty()) {
                        plain = synced.replaceAll("\\[\\d+:\\d+(?:\\.\\d+)?\\]\\s*", "").trim();
                    }
                }
                if (!plain.isEmpty()) {
                    return new LyricsCardData(
                            item.optString("trackName", title),
                            item.optString("artistName", artist),
                            "LRCLIB",
                            plain,
                            "",
                            videoId,
                            false
                    );
                }
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "LRCLIB direct search failed: " + ex.getMessage());
        } finally {
            if (conn != null) conn.disconnect();
        }
        return null;
    }

    private static String cleanMeta(@Nullable String input) {
        if (input == null) return "";
        String s = input.replace("**", "").replace("*", "").replace("\"", "").trim();
        // Remove movie/video suffixes like (From "Ae Dil Hai Mushkil") or [Official Video]
        s = s.replaceAll("(?i)\\s*\\((?:from|feat\\.|ft\\.|official|video|audio|lyrics).*?\\)", "");
        s = s.replaceAll("(?i)\\s*\\[.*?\\]", "");
        return s.trim();
    }

    private static String toPlainText(Lyrics lyrics) {
        StringBuilder sb = new StringBuilder();
        for (LyricsLine line : lyrics.lines()) {
            if (line == null) continue;
            String text = line.text();
            if (text != null) {
                String trimmed = text.trim();
                if (!trimmed.isEmpty()) {
                    sb.append(trimmed).append("\n");
                }
            }
        }
        return sb.toString().trim();
    }
}
