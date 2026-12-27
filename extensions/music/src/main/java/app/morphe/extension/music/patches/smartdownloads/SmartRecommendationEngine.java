/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7079
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.smartdownloads;

import android.graphics.Bitmap;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.music.shared.WebRequests;
import app.morphe.extension.music.shared.metadata.MetadataRules;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.utils.InnertubeText;
import app.morphe.extension.shared.ui.ThumbnailLoader;

/**
 * Finds songs that are similar to the songs the user plays, in the radios YouTube Music makes of them.
 */
public final class SmartRecommendationEngine {

    /** Songs with a radio request. */
    private static final int MAX_SEEDS = 3;
    /** The seeds are picked from this many songs, so a refresh finds other songs. */
    private static final int MAX_SEED_CANDIDATES = 10;
    private static final int MAX_RECOMMENDATIONS = 20;
    /** Songs of the most played artist match best, and would leave no room for others. */
    private static final int MAX_SONGS_OF_ARTIST = 4;
    private static final long MAX_AGE_MS = TimeUnit.MINUTES.toMillis(20);
    /** Playlist of the radio of a song, with the video ID after it. */
    private static final String RADIO_PLAYLIST_PREFIX = "RDAMVM";
    /** Between the artist, the album and the year of a song. */
    private static final String BYLINE_SEPARATOR = " • ";

    private static final int BASE_MATCH = 68;
    private static final int ARTIST_MATCH = 22;
    private static final double OTHER_ARTIST_WEIGHT = 0.35;
    private static final int FEEDBACK_MATCH = 12;
    private static final int STYLE_MATCH = 4;
    private static final int MIN_MATCH = 55;
    private static final int MAX_MATCH = 99;

    private static final SmartRecommendationEngine INSTANCE = new SmartRecommendationEngine();

    private final SmartRecommendationFeedback feedback = new SmartRecommendationFeedback();
    private volatile List<SmartRecommendation> recommendations = List.of();
    private volatile long loadedAtMs;

    private SmartRecommendationEngine() {
    }

    public static SmartRecommendationEngine getInstance() {
        return INSTANCE;
    }

    /**
     * @return The songs found last, without the ones that were hidden or downloaded since then.
     */
    List<SmartRecommendation> getRecommendations() {
        List<SmartRecommendation> available = new ArrayList<>();
        if (!Settings.SMART_DOWNLOADS_RECOMMENDATIONS.get()) return available;

        SmartDownloadsManager manager = SmartDownloadsManager.getInstance();
        Set<String> queuedIds = manager.getQueuedIds();
        for (SmartRecommendation recommendation : recommendations) {
            String videoId = recommendation.videoId();
            SmartDownloadTrack track = manager.getTrack(videoId);
            if (!feedback.isHidden(videoId) && !queuedIds.contains(videoId)
                    && (track == null || isAvailable(track))) {
                available.add(recommendation);
            }
        }
        return available;
    }

    private static boolean isAvailable(SmartDownloadTrack track) {
        return !track.isCached && !track.isDownloading && !track.isExcluded;
    }

    public SmartTasteProfile createProfile(List<SmartDownloadTrack> tracks) {
        return SmartTasteProfile.create(tracks, feedback, System.currentTimeMillis());
    }

    /**
     * Finds new songs, unless the last ones are still recent. Called on a background thread.
     */
    synchronized void load(boolean refresh) {
        if (!Settings.SMART_DOWNLOADS_RECOMMENDATIONS.get()) return;
        final long now = System.currentTimeMillis();
        if (!refresh && now - loadedAtMs < MAX_AGE_MS && !recommendations.isEmpty()) return;

        List<SmartDownloadTrack> tracks = SmartDownloadsManager.getInstance().getAllTracksSorted();
        SmartTasteProfile profile = createProfile(tracks);
        List<SmartDownloadTrack> seeds = new ArrayList<>(profile.seeds().subList(
                0, Math.min(MAX_SEED_CANDIDATES, profile.seeds().size())));
        Collections.shuffle(seeds);

        // By title and artist, as the same song can have more than one video ID.
        Map<String, SmartRecommendation> found = new LinkedHashMap<>();
        Set<String> knownSongs = new HashSet<>();
        for (SmartDownloadTrack track : tracks) {
            if (!track.isOnlyOpened()) knownSongs.add(songKey(track.title, track.artist));
        }

        boolean requestSucceeded = false;
        for (SmartDownloadTrack seed : seeds.subList(0, Math.min(MAX_SEEDS, seeds.size()))) {
            try {
                for (JSONObject song : requestRadio(seed.videoId)) {
                    add(found, profile, song.optString("videoId"), InnertubeText.of(song.optJSONObject("title")),
                            InnertubeText.of(song.optJSONObject("longBylineText")).split(BYLINE_SEPARATOR)[0],
                            SmartTasteProfile.firstArtist(seed.artist));
                }
                requestSucceeded = true;
            } catch (Exception ex) {
                Logger.printInfo(() -> "Could not load the radio of: " + seed.videoId, ex);
            }
        }
        found.keySet().removeAll(knownSongs);
        if (found.isEmpty()) {
            // Offline, or nothing was played yet.
            for (SmartDownloadTrack track : tracks) {
                if (isAvailable(track)) add(found, profile, track.videoId, track.title, track.artist, "");
            }
        }

        List<SmartRecommendation> sorted = new ArrayList<>(found.values());
        sorted.sort(Comparator.comparingInt(SmartRecommendation::matchPercent).reversed());
        List<SmartRecommendation> best = new ArrayList<>();
        Map<String, Integer> songsOfArtists = new HashMap<>();
        for (SmartRecommendation song : sorted) {
            if (best.size() == MAX_RECOMMENDATIONS) break;
            String artistKey = SmartTasteProfile.artistKey(song.artist());
            if (songsOfArtists.merge(artistKey, 1, Integer::sum) <= MAX_SONGS_OF_ARTIST) best.add(song);
        }
        recommendations = List.copyOf(best);
        loadedAtMs = requestSucceeded ? now : 0;
    }

    private static List<JSONObject> requestRadio(String videoId) throws Exception {
        JSONObject response = WebRequests.requestWebRemix(EnableAudioVideoSwitchPatch.NEXT_URL, new JSONObject()
                .put("videoId", videoId)
                .put("playlistId", RADIO_PLAYLIST_PREFIX + videoId));
        List<JSONObject> songs = new ArrayList<>();
        WebRequests.collectRenderers(response, "playlistPanelVideoRenderer", songs);
        return songs;
    }

    private void add(Map<String, SmartRecommendation> found, SmartTasteProfile profile,
                     String videoId, String title, String artist, String seedArtist) {
        if (!VideoInformation.isVideoId(videoId) || title.isEmpty() || feedback.isHidden(videoId)) return;
        found.putIfAbsent(songKey(title, artist), new SmartRecommendation(
                videoId, title, artist, seedArtist, matchPercent(profile, title, artist)));
    }

    private static String songKey(String title, String artist) {
        return MetadataRules.normalizeForCatalog(MetadataRules.removeTitleClutter(title), false)
                + '|' + SmartTasteProfile.artistKey(artist);
    }

    private int matchPercent(SmartTasteProfile profile, String title, String artist) {
        String artistKey = SmartTasteProfile.artistKey(artist);
        final double artistWeight = Math.max(OTHER_ARTIST_WEIGHT,
                profile.artistWeights().getOrDefault(artistKey, 0.0));
        double match = BASE_MATCH + ARTIST_MATCH * artistWeight + FEEDBACK_MATCH * feedback.getArtistBias(artistKey);
        if (!Collections.disjoint(profile.styles(), SmartTasteProfile.findStyles(title))) match += STYLE_MATCH;
        return (int) Math.max(MIN_MATCH, Math.min(MAX_MATCH, Math.round(match)));
    }

    void download(SmartRecommendation recommendation) {
        String videoId = recommendation.videoId();
        SmartDownloadsManager manager = SmartDownloadsManager.getInstance();
        feedback.onDownloaded(recommendation);
        manager.requestDownload(videoId, recommendation.title(), recommendation.artist(), true);
        Utils.runOnBackgroundThread(() -> {
            Bitmap cover = ThumbnailLoader.download(videoId, 1);
            if (cover != null) manager.saveCover(videoId, cover);
        });
    }

    /**
     * @param lessLikeThis If fewer songs of the same artists are recommended too, with the next load.
     */
    void hide(SmartRecommendation recommendation, boolean lessLikeThis) {
        feedback.onHidden(recommendation, lessLikeThis);
        if (lessLikeThis) loadedAtMs = 0;
    }

    void reset() {
        feedback.reset();
        recommendations = List.of();
    }
}
