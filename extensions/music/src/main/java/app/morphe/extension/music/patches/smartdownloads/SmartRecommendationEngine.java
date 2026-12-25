/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7079
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.smartdownloads;

import static app.morphe.extension.shared.StringRef.str;

import android.graphics.Bitmap;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;

/**
 * Generates and ranks song recommendations using {@link SmartTasteAnalyzer} and YouTube Music's
 * WEB_REMIX next/related metadata, falling back to local uncached listening candidates when offline.
 */
public final class SmartRecommendationEngine {

    private static final String YTM_NEXT_URL = "https://music.youtube.com/youtubei/v1/next?prettyPrint=false";
    private static final String CLIENT_NAME = "WEB_REMIX";
    private static final String CLIENT_VERSION = "1.20250101.01.00";
    private static final int MAX_SEED_QUERIES = 3;
    private static final int MAX_RECOMMENDATIONS = 20;
    private static final long CACHE_TTL_MS = TimeUnit.MINUTES.toMillis(20);

    @Nullable private static volatile SmartRecommendationEngine instance;

    private final SmartRecommendationFeedback feedback = new SmartRecommendationFeedback();
    private volatile List<SmartRecommendation> cachedRecommendations = Collections.emptyList();
    private volatile long lastFetchMs;
    @Nullable private volatile SmartTasteProfile lastProfile;

    private SmartRecommendationEngine() {}

    public static SmartRecommendationEngine getInstance() {
        SmartRecommendationEngine current = instance;
        if (current == null) {
            synchronized (SmartRecommendationEngine.class) {
                current = instance;
                if (current == null) {
                    current = new SmartRecommendationEngine();
                    instance = current;
                }
            }
        }
        return current;
    }

    public SmartRecommendationFeedback getFeedback() { return feedback; }
    @Nullable public SmartTasteProfile getLastProfile() { return lastProfile; }
    public List<SmartRecommendation> getCachedRecommendations() { return cachedRecommendations; }

    public List<SmartRecommendation> loadRecommendations(SmartDownloadsManager manager, boolean forceRefresh) {
        if (!Settings.SMART_DOWNLOADS_TASTE_AI.get()) {
            cachedRecommendations = Collections.emptyList();
            return cachedRecommendations;
        }
        long now = System.currentTimeMillis();
        if (!forceRefresh && !cachedRecommendations.isEmpty() && (now - lastFetchMs) < CACHE_TTL_MS) {
            return filterActiveCandidates(cachedRecommendations, manager);
        }

        List<SmartDownloadTrack> allTracks = manager.getAllTracksSorted();
        SmartTasteProfile profile = SmartTasteAnalyzer.analyze(allTracks, feedback);
        lastProfile = profile;
        if (profile.isEmpty()) {
            cachedRecommendations = Collections.emptyList();
            return cachedRecommendations;
        }

        Map<String, SmartRecommendation> merged = new LinkedHashMap<>();
        Set<String> seenTitles = new HashSet<>();

        int seedsChecked = 0;
        for (SmartDownloadTrack seed : profile.seedTracks) {
            if (seedsChecked >= MAX_SEED_QUERIES) break;
            if (!VideoInformation.isVideoId(seed.videoId)) continue;
            seedsChecked++;

            String seedDisplay = !seed.artist.isBlank()
                    ? SmartTasteAnalyzer.extractPrimaryArtist(seed.artist) : seed.title;
            for (RawCandidate raw : fetchRelatedFromYtm(seed.videoId)) {
                addCandidate(merged, seenTitles, manager, profile,
                        raw.videoId, raw.title, raw.artist, raw.thumbnailUrl,
                        seed.artist, seedDisplay, false);
            }
        }

        for (SmartDownloadTrack t : allTracks) {
            if (t.title.isBlank()) continue;
            String primaryArtist = SmartTasteAnalyzer.extractPrimaryArtist(t.artist);
            addCandidate(merged, seenTitles, manager, profile,
                    t.videoId, t.title, t.artist, null, t.artist, primaryArtist, true);
        }

        List<SmartRecommendation> ranked = new ArrayList<>(merged.values());
        ranked.sort((a, b) -> Integer.compare(b.matchPercent, a.matchPercent));
        if (ranked.size() > MAX_RECOMMENDATIONS) ranked = new ArrayList<>(ranked.subList(0, MAX_RECOMMENDATIONS));

        cachedRecommendations = Collections.unmodifiableList(ranked);
        lastFetchMs = now;
        return cachedRecommendations;
    }

    private void addCandidate(Map<String, SmartRecommendation> merged, Set<String> seenTitles,
                              SmartDownloadsManager manager, SmartTasteProfile profile,
                              String videoId, String title, String artist, @Nullable String thumbUrl,
                              String seedArtist, String seedDisplay, boolean isLocal) {
        if (merged.containsKey(videoId) || !isEligible(videoId, manager)) return;
        String titleKey = normalizeTitleKey(title);
        if (!titleKey.isEmpty() && !seenTitles.add(titleKey)) return;

        int score = computeMatchScore(title, artist, seedArtist, profile);
        String reason = seedDisplay.isEmpty()
                ? str(isLocal ? "morphe_music_smart_downloads_rec_reason_local" : "morphe_music_smart_downloads_rec_reason_taste")
                : str("morphe_music_smart_downloads_rec_reason_artist", seedDisplay);
        merged.put(videoId, new SmartRecommendation(videoId, title, artist, thumbUrl, score, reason, seedDisplay, isLocal));
    }

    public void acceptRecommendation(SmartDownloadsManager manager, SmartRecommendation rec, @Nullable Bitmap thumb) {
        feedback.recordAccepted(rec);
        manager.requestDownload(rec.videoId, rec.title, rec.artist, SmartDownloadTrack.SOURCE_TASTE_AI);
        if (thumb != null) manager.saveRecommendationThumbnail(rec.videoId, thumb);
        removeFromCache(rec.videoId);
    }

    public void rejectRecommendation(SmartRecommendation rec, boolean notThisType) {
        feedback.recordRejected(rec, notThisType);
        removeFromCache(rec.videoId);
        if (notThisType) lastFetchMs = 0L;
    }

    public void resetTasteProfile() {
        feedback.reset();
        cachedRecommendations = Collections.emptyList();
        lastFetchMs = 0L;
    }

    private void removeFromCache(String videoId) {
        List<SmartRecommendation> filtered = new ArrayList<>();
        for (SmartRecommendation rec : cachedRecommendations) if (!rec.videoId.equals(videoId)) filtered.add(rec);
        cachedRecommendations = Collections.unmodifiableList(filtered);
    }

    private List<SmartRecommendation> filterActiveCandidates(List<SmartRecommendation> list, SmartDownloadsManager manager) {
        List<SmartRecommendation> out = new ArrayList<>(list.size());
        for (SmartRecommendation rec : list) if (isEligible(rec.videoId, manager)) out.add(rec);
        return out;
    }

    private boolean isEligible(String videoId, SmartDownloadsManager manager) {
        if (!VideoInformation.isVideoId(videoId) || feedback.isRejected(videoId)) return false;
        SmartDownloadTrack existing = manager.getTrack(videoId);
        return existing == null || (!existing.isCached && !existing.isDownloading && !existing.isExcluded);
    }

    private int computeMatchScore(String title, String artist, String seedArtist, SmartTasteProfile profile) {
        double score = 68.0;
        String primary = SmartTasteAnalyzer.extractPrimaryArtist(artist);
        String normArtist = SmartRecommendationFeedback.normalize(primary);
        Double weight = profile.artistAffinityMap.get(normArtist);
        if (weight != null) score += 22.0 * weight;
        else if (!seedArtist.isEmpty() && normArtist.equals(SmartRecommendationFeedback.normalize(
                SmartTasteAnalyzer.extractPrimaryArtist(seedArtist)))) score += 18.0;
        else score += 8.0;

        score += feedback.getArtistBias(primary) * 12.0;
        if (!title.isBlank() && !profile.recurringStyleTokens.isEmpty()) {
            String lower = title.toLowerCase(Locale.ROOT);
            for (String token : profile.recurringStyleTokens) {
                if (lower.contains(token)) { score += 4.0; break; }
            }
        }
        return Math.max(55, Math.min(99, (int) Math.round(score)));
    }

    private static String normalizeTitleKey(String title) {
        return title.replaceAll("(?i)\\s*[(\\[](?:from|official|video|audio|lyrics|hd|4k|full).*?[)\\]]", "")
                .replaceAll("[^\\p{L}\\p{Nd}]+", "")
                .toLowerCase(Locale.ROOT);
    }

    private static List<RawCandidate> fetchRelatedFromYtm(String seedVideoId) {
        List<RawCandidate> results = new ArrayList<>();
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(YTM_NEXT_URL).openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(8000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("Origin", "https://music.youtube.com");
            conn.setRequestProperty("X-YouTube-Client-Name", "67");
            conn.setRequestProperty("X-YouTube-Client-Version", CLIENT_VERSION);

            JSONObject body = new JSONObject()
                    .put("context", new JSONObject().put("client",
                            new JSONObject().put("clientName", CLIENT_NAME).put("clientVersion", CLIENT_VERSION)))
                    .put("videoId", seedVideoId)
                    .put("playlistId", "RD" + seedVideoId)
                    .put("isAudioOnly", true);

            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK) return results;

            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
            extractPanelVideos(new JSONObject(sb.toString()), results);
        } catch (Exception ex) {
            Logger.printDebug(() -> "SmartRecommendationEngine: YTM fetch skipped: " + ex.getMessage());
        } finally {
            if (conn != null) conn.disconnect();
        }
        return results;
    }

    private static void extractPanelVideos(JSONObject root, List<RawCandidate> out) {
        JSONObject watchNext = nav(root, "contents", "singleColumnMusicWatchNextResultsRenderer",
                "tabbedRenderer", "watchNextTabbedResultsRenderer");
        JSONArray tabs = watchNext != null ? watchNext.optJSONArray("tabs") : null;
        if (tabs == null || tabs.length() == 0) return;

        JSONObject panel = nav(tabs.optJSONObject(0), "tabRenderer", "content",
                "musicQueueRenderer", "content", "playlistPanelRenderer");
        JSONArray items = panel != null ? panel.optJSONArray("contents") : null;
        if (items == null) return;

        for (int i = 0; i < items.length(); i++) {
            JSONObject r = nav(items.optJSONObject(i), "playlistPanelVideoRenderer");
            if (r == null) continue;
            String videoId = r.optString("videoId", "");
            String title = readRuns(r.optJSONObject("title"), false);
            if (!VideoInformation.isVideoId(videoId) || title.isEmpty()) continue;

            String artist = readRuns(r.optJSONObject("longBylineText"), true);
            if (artist.isEmpty()) artist = readRuns(r.optJSONObject("shortBylineText"), false);
            out.add(new RawCandidate(videoId, title, artist, extractThumb(r.optJSONObject("thumbnail"))));
        }
    }

    @Nullable
    private static JSONObject nav(@Nullable JSONObject obj, String... keys) {
        for (String k : keys) {
            if (obj == null) return null;
            obj = obj.optJSONObject(k);
        }
        return obj;
    }

    private static String readRuns(@Nullable JSONObject obj, boolean stopAtBullet) {
        if (obj == null) return "";
        JSONArray runs = obj.optJSONArray("runs");
        if (runs == null || runs.length() == 0) return obj.optString("simpleText", "").trim();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < runs.length(); i++) {
            JSONObject run = runs.optJSONObject(i);
            if (run == null) continue;
            String text = run.optString("text", "");
            if (stopAtBullet && text.contains("•")) break;
            sb.append(text);
        }
        return sb.toString().trim();
    }

    @Nullable
    private static String extractThumb(@Nullable JSONObject thumbObj) {
        JSONArray thumbs = thumbObj != null ? thumbObj.optJSONArray("thumbnails") : null;
        if (thumbs == null || thumbs.length() == 0) return null;
        JSONObject chosen = thumbs.optJSONObject(Math.min(thumbs.length() - 1, 2));
        if (chosen == null) chosen = thumbs.optJSONObject(0);
        String url = chosen != null ? chosen.optString("url", "") : "";
        if (url.startsWith("//")) url = "https:" + url;
        return url.isEmpty() ? null : url;
    }

    private static final class RawCandidate {
        final String videoId, title, artist;
        @Nullable final String thumbnailUrl;

        RawCandidate(String videoId, String title, String artist, @Nullable String thumbnailUrl) {
            this.videoId = videoId;
            this.title = title;
            this.artist = artist;
            this.thumbnailUrl = thumbnailUrl;
        }
    }
}
