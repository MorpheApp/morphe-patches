/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7079
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.smartdownloads;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.utils.AtomicFiles;
import app.morphe.extension.shared.utils.JsonUtils;
import app.morphe.extension.shared.utils.StreamUtils;

/**
 * The answers of the user to the recommendations, saved next to the tracks of {@link SmartDownloadStore}.
 */
final class SmartRecommendationFeedback {

    private static final String FEEDBACK_FILE = "taste_feedback.json";

    private static final double DOWNLOADED_BIAS = 0.25;
    private static final double LESS_LIKE_THIS_BIAS = -0.6;
    private static final double LESS_LIKE_THIS_SEED_BIAS = -0.3;
    private static final double MIN_BIAS = -0.85;
    private static final double MAX_BIAS = 1.5;

    private final Set<String> hiddenVideoIds = new HashSet<>();
    /**
     * How much more or less the songs of an artist are recommended, by {@link SmartTasteProfile#artistKey}.
     */
    private final Map<String, Double> artistBias = new HashMap<>();
    private boolean loaded;

    synchronized boolean isHidden(String videoId) {
        ensureLoaded();
        return hiddenVideoIds.contains(videoId);
    }

    synchronized double getArtistBias(String artistKey) {
        ensureLoaded();
        return artistBias.getOrDefault(artistKey, 0.0);
    }

    synchronized void onDownloaded(SmartRecommendation recommendation) {
        ensureLoaded();
        changeBias(recommendation.artist(), DOWNLOADED_BIAS);
        save();
    }

    /**
     * @param lessLikeThis If fewer songs of the same artists are recommended too.
     */
    synchronized void onHidden(SmartRecommendation recommendation, boolean lessLikeThis) {
        ensureLoaded();
        hiddenVideoIds.add(recommendation.videoId());
        if (lessLikeThis) {
            String artist = recommendation.artist();
            String seedArtist = recommendation.seedArtist();
            changeBias(artist, LESS_LIKE_THIS_BIAS);
            if (!SmartTasteProfile.artistKey(seedArtist).equals(SmartTasteProfile.artistKey(artist))) {
                changeBias(seedArtist, LESS_LIKE_THIS_SEED_BIAS);
            }
        }
        save();
    }

    synchronized void reset() {
        ensureLoaded();
        hiddenVideoIds.clear();
        artistBias.clear();
        save();
    }

    private void changeBias(String artist, double change) {
        String key = SmartTasteProfile.artistKey(artist);
        if (key.isEmpty()) return;
        final double bias = artistBias.getOrDefault(key, 0.0) + change;
        artistBias.put(key, Math.max(MIN_BIAS, Math.min(MAX_BIAS, bias)));
    }

    private void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        File file = feedbackFile();
        if (file == null || !file.exists()) return;
        try {
            JSONObject json = new JSONObject(StreamUtils.readText(file));
            hiddenVideoIds.addAll(JsonUtils.strings(json.optJSONArray("hidden")));
            JSONObject bias = json.getJSONObject("artistBias");
            for (Iterator<String> keys = bias.keys(); keys.hasNext(); ) {
                String key = keys.next();
                artistBias.put(key, bias.getDouble(key));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "Could not read: " + FEEDBACK_FILE, ex);
        }
    }

    private void save() {
        File file = feedbackFile();
        if (file == null) return;
        try {
            AtomicFiles.writeText(file, new JSONObject()
                    .put("hidden", new JSONArray(hiddenVideoIds))
                    .put("artistBias", new JSONObject(artistBias))
                    .toString());
        } catch (Exception ex) {
            Logger.printException(() -> "Could not write: " + FEEDBACK_FILE, ex);
        }
    }

    @Nullable
    private static File feedbackFile() {
        File dir = SmartDownloadStore.storeDirectory();
        return dir == null ? null : new File(dir, FEEDBACK_FILE);
    }
}
