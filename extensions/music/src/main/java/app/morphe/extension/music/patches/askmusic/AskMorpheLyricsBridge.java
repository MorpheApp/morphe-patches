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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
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

    private static final String CONSENSUS_PROVIDERS_ORDER =
            "LRCLIB,Genius,Musixmatch,LyricsPlus,Apple,NetEase,QQ,SimpMusic,";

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

    private static final class Candidate {
        final String title;
        final String artist;
        final String provider;
        final String plainText;
        final int baseScore;
        final boolean blind;

        Candidate(String title, String artist, String provider, String plainText, int baseScore, boolean blind) {
            this.title = title;
            this.artist = artist;
            this.provider = provider;
            this.plainText = plainText;
            this.baseScore = baseScore;
            this.blind = blind;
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

        String primaryArtist = artist;
        if (artist.contains("&")) {
            String[] split = artist.split("&");
            primaryArtist = split[split.length - 1].trim();
        } else if (artist.contains(",")) {
            primaryArtist = artist.split(",", 2)[0].trim();
        }

        // Collect unique searchable providers from user order + consensus fallback order
        Map<String, LyricsProvider> uniqueProviders = new LinkedHashMap<>();
        for (LyricsProvider p : LyricsProviders.searchableProviders(
                LyricsProviders.providersInOrder(Settings.LYRICS_SOURCE.get()))) {
            uniqueProviders.put(p.name(), p);
        }
        for (LyricsProvider p : LyricsProviders.searchableProviders(
                LyricsProviders.providersInOrder(CONSENSUS_PROVIDERS_ORDER))) {
            uniqueProviders.putIfAbsent(p.name(), p);
        }

        List<LyricsProvider> providerList = new ArrayList<>(uniqueProviders.values());
        if (providerList.size() > 8) {
            providerList = providerList.subList(0, 8);
        }

        TrackInfo track = new TrackInfo(title, primaryArtist, "", 0);
        List<Candidate> candidates = collectCandidatesParallel(providerList, track, title, primaryArtist);

        if (candidates.isEmpty()) {
            return null;
        }

        Candidate best = pickBestByConsensus(candidates, title);
        return new LyricsCardData(
                best.title,
                best.artist,
                best.provider,
                best.plainText,
                "",
                videoId,
                false
        );
    }

    private static List<Candidate> collectCandidatesParallel(
            List<LyricsProvider> providers,
            TrackInfo track,
            String expectedTitle,
            String expectedArtist) {

        List<Candidate> collected = new ArrayList<>();
        int totalTasks = providers.size() + 1; // +1 for direct LRCLIB search
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(8, totalTasks));
        try {
            List<Future<Candidate>> futures = new ArrayList<>();
            for (LyricsProvider provider : providers) {
                futures.add(pool.submit(() -> {
                    try {
                        LyricsProvider.FetchResult res = provider.fetchBySearch(track);
                        if (res == null || !LyricsMatch.isValidLyrics(res.lyrics(), track)) {
                            return null;
                        }
                        if (!isTitleCompatible(res, track)) {
                            return null;
                        }
                        Lyrics lyrics = res.lyrics();
                        String plain = toPlainText(lyrics);
                        if (plain.isEmpty()) return null;

                        int score = res.matchScore(track);
                        if (res.isHighMatch(track)) score += 40;
                        if (res.isBlind()) score -= 35;

                        String fTitle = (res.sourceTitle() != null && !res.sourceTitle().isEmpty())
                                ? res.sourceTitle() : expectedTitle;
                        String fArtist = (res.sourceArtist() != null && !res.sourceArtist().isEmpty())
                                ? res.sourceArtist() : expectedArtist;
                        String src = (lyrics.providerName() != null && !lyrics.providerName().isEmpty())
                                ? lyrics.providerName() : provider.name();

                        return new Candidate(fTitle, fArtist, src, plain, score, res.isBlind());
                    } catch (Exception ex) {
                        Logger.printDebug(() -> "Provider " + provider.name() + " skipped: " + ex.getMessage());
                        return null;
                    }
                }));
            }

            // Direct LRCLIB REST search candidate
            futures.add(pool.submit(() -> fetchLrclibCandidate(expectedTitle, expectedArtist)));

            long deadlineMs = System.currentTimeMillis() + 7_500L;
            for (Future<Candidate> f : futures) {
                long remaining = Math.max(100L, deadlineMs - System.currentTimeMillis());
                try {
                    Candidate c = f.get(remaining, TimeUnit.MILLISECONDS);
                    if (c != null) collected.add(c);
                } catch (Exception ignored) {
                }
            }
        } finally {
            pool.shutdownNow();
        }
        return collected;
    }

    /**
     * Cross-compares lyrics across providers: candidates whose lyrics match another provider get a +60 bonus.
     */
    private static Candidate pickBestByConsensus(List<Candidate> candidates, String expectedTitle) {
        if (candidates.size() == 1) return candidates.get(0);

        Candidate best = candidates.get(0);
        int bestTotal = Integer.MIN_VALUE;

        for (int i = 0; i < candidates.size(); i++) {
            Candidate a = candidates.get(i);
            int total = a.baseScore;
            if (titlesMatchRoughly(a.title, expectedTitle)) {
                total += 25;
            }
            for (int j = 0; j < candidates.size(); j++) {
                if (i == j) continue;
                Candidate b = candidates.get(j);
                if (!a.provider.equals(b.provider) && lyricsAgree(a.plainText, b.plainText)) {
                    total += 60;
                }
            }
            if (total > bestTotal) {
                bestTotal = total;
                best = a;
            }
        }
        return best;
    }

    private static boolean lyricsAgree(String textA, String textB) {
        Set<String> wordsA = extractHeadWords(textA);
        Set<String> wordsB = extractHeadWords(textB);
        if (wordsA.size() < 4 || wordsB.size() < 4) return false;
        int overlap = 0;
        for (String w : wordsA) {
            if (wordsB.contains(w)) overlap++;
        }
        int minSize = Math.min(wordsA.size(), wordsB.size());
        return (overlap / (float) minSize) >= 0.45f;
    }

    private static Set<String> extractHeadWords(String text) {
        String sample = text.length() > 350 ? text.substring(0, 350) : text;
        String norm = sample.toLowerCase(Locale.US).replaceAll("[^a-z0-9\\s]", " ");
        Set<String> set = new HashSet<>();
        for (String w : norm.split("\\s+")) {
            if (w.length() >= 3) set.add(w);
        }
        return set;
    }

    public static List<String> searchByLyricSnippet(String snippet, int maxResults) {
        List<String> matches = new ArrayList<>();
        HttpURLConnection conn = null;
        try {
            String url = "https://lrclib.net/api/search?q=" + URLEncoder.encode(snippet, "UTF-8");
            conn = Requester.openConnection(url);
            conn.setConnectTimeout(6_000);
            conn.setReadTimeout(7_000);
            conn.setRequestProperty("User-Agent", "MorpheAskMusic/1.0");
            if (conn.getResponseCode() < 200 || conn.getResponseCode() >= 300) return matches;

            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }

            JSONArray arr = new JSONArray(sb.toString());
            for (int i = 0; i < arr.length() && matches.size() < maxResults; i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item == null) continue;
                String track = item.optString("trackName", "").trim();
                String artist = item.optString("artistName", "").trim();
                if (!track.isEmpty()) {
                    matches.add(track + " — " + artist);
                }
            }
        } catch (Exception ex) {
            Logger.printDebug(() -> "Lyric snippet search failed: " + ex.getMessage());
        } finally {
            if (conn != null) conn.disconnect();
        }
        return matches;
    }

    @Nullable
    private static Candidate fetchLrclibCandidate(String title, String artist) {
        HttpURLConnection conn = null;
        try {
            String query = artist.isEmpty() ? title : (title + " " + artist);
            String url = "https://lrclib.net/api/search?q=" + URLEncoder.encode(query, "UTF-8");
            conn = Requester.openConnection(url);
            conn.setConnectTimeout(5_000);
            conn.setReadTimeout(6_000);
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
                String foundTitle = item.optString("trackName", "");
                if (!titlesMatchRoughly(foundTitle, title)) continue;

                String plain = item.optString("plainLyrics", "").trim();
                if (plain.isEmpty()) {
                    String synced = item.optString("syncedLyrics", "").trim();
                    if (!synced.isEmpty()) {
                        plain = synced.replaceAll("\\[\\d+:\\d+(?:\\.\\d+)?\\]\\s*", "").trim();
                    }
                }
                if (!plain.isEmpty()) {
                    return new Candidate(
                            foundTitle.isEmpty() ? title : foundTitle,
                            item.optString("artistName", artist),
                            "LRCLIB",
                            plain,
                            30,
                            false
                    );
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return null;
    }

    private static boolean isTitleCompatible(LyricsProvider.FetchResult res, TrackInfo expected) {
        if (!res.isBlind()) {
            return res.isHighMatch(expected);
        }
        if (res.sourceTitle() != null && !res.sourceTitle().isEmpty()) {
            return titlesMatchRoughly(res.sourceTitle(), expected.title());
        }
        return false; // Do not blindly trust unverified blind hits without title
    }

    private static boolean titlesMatchRoughly(String a, String b) {
        String ca = cleanMeta(a).toLowerCase(Locale.US);
        String cb = cleanMeta(b).toLowerCase(Locale.US);
        if (ca.isEmpty() || cb.isEmpty()) return false;
        return ca.contains(cb) || cb.contains(ca);
    }

    private static String cleanMeta(@Nullable String input) {
        if (input == null) return "";
        String s = input.replace("**", "").replace("*", "").replace("\"", "").trim();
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
                if (!trimmed.isEmpty()) sb.append(trimmed).append("\n");
            }
        }
        return sb.toString().trim();
    }
}
