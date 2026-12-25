/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7079
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.smartdownloads;

import android.util.AtomicFile;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Persists Smart Taste AI feedback separately from {@link SmartDownloadStore}.
 */
public final class SmartRecommendationFeedback {

    private static final String DIR_NAME = "SmartDownloads";
    private static final String FEEDBACK_FILE = "taste_feedback.json";
    private static final double ACCEPT_BOOST = 0.25;
    private static final double NOT_THIS_TYPE_PENALTY = -0.60;

    private final Set<String> rejectedVideoIds = new HashSet<>();
    private final Set<String> acceptedVideoIds = new HashSet<>();
    private final Map<String, Double> artistBias = new HashMap<>();
    private boolean loaded;

    private synchronized void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        AtomicFile file = feedbackFile();
        if (file == null || !file.getBaseFile().exists()) return;
        try {
            String raw = new String(file.readFully(), StandardCharsets.UTF_8);
            if (raw.isBlank()) return;
            JSONObject root = new JSONObject(raw);
            readSet(root.optJSONArray("rejected"), rejectedVideoIds);
            readSet(root.optJSONArray("accepted"), acceptedVideoIds);
            JSONObject biasObj = root.optJSONObject("artistBias");
            if (biasObj != null) {
                Iterator<String> keys = biasObj.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    artistBias.put(key, biasObj.optDouble(key, 0.0));
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "SmartRecommendationFeedback: load failed", ex);
        }
    }

    public synchronized boolean isRejected(String videoId) { ensureLoaded(); return rejectedVideoIds.contains(videoId); }
    public synchronized boolean isAccepted(String videoId) { ensureLoaded(); return acceptedVideoIds.contains(videoId); }

    public synchronized double getArtistBias(@Nullable String artist) {
        ensureLoaded();
        if (artist == null || artist.isBlank()) return 0.0;
        Double val = artistBias.get(normalize(artist));
        return val != null ? val : 0.0;
    }

    public synchronized void recordAccepted(SmartRecommendation rec) {
        ensureLoaded();
        rejectedVideoIds.remove(rec.videoId);
        acceptedVideoIds.add(rec.videoId);
        adjustArtistBiasLocked(rec.artist, ACCEPT_BOOST);
        saveLocked();
    }

    public synchronized void recordRejected(SmartRecommendation rec, boolean notThisType) {
        ensureLoaded();
        rejectedVideoIds.add(rec.videoId);
        if (notThisType) {
            adjustArtistBiasLocked(rec.artist, NOT_THIS_TYPE_PENALTY);
            if (!rec.seedArtist.isEmpty() && !rec.seedArtist.equalsIgnoreCase(rec.artist)) {
                adjustArtistBiasLocked(rec.seedArtist, NOT_THIS_TYPE_PENALTY * 0.5);
            }
        }
        saveLocked();
    }

    public synchronized void reset() {
        ensureLoaded();
        rejectedVideoIds.clear();
        acceptedVideoIds.clear();
        artistBias.clear();
        saveLocked();
    }

    private void adjustArtistBiasLocked(@Nullable String artist, double delta) {
        if (artist == null || artist.isBlank()) return;
        String key = normalize(artist);
        double updated = Math.max(-0.85, Math.min(1.50, artistBias.getOrDefault(key, 0.0) + delta));
        artistBias.put(key, updated);
    }

    static String normalize(String text) { return text.trim().toLowerCase(Locale.ROOT); }

    private static void readSet(@Nullable JSONArray arr, Set<String> out) {
        if (arr == null) return;
        for (int i = 0; i < arr.length(); i++) {
            String id = arr.optString(i, "");
            if (!id.isEmpty()) out.add(id);
        }
    }

    private void saveLocked() {
        AtomicFile file = feedbackFile();
        if (file == null) return;
        FileOutputStream out = null;
        try {
            JSONObject root = new JSONObject()
                    .put("rejected", new JSONArray(rejectedVideoIds))
                    .put("accepted", new JSONArray(acceptedVideoIds))
                    .put("artistBias", new JSONObject(artistBias));
            out = file.startWrite();
            out.write(root.toString().getBytes(StandardCharsets.UTF_8));
            file.finishWrite(out);
        } catch (Exception ex) {
            if (out != null) file.failWrite(out);
            Logger.printException(() -> "SmartRecommendationFeedback: save failed", ex);
        }
    }

    @Nullable
    private static AtomicFile feedbackFile() {
        if (Utils.getContext() == null) return null;
        File dir = new File(Utils.getContext().getFilesDir(), DIR_NAME);
        return (!dir.exists() && !dir.mkdirs()) ? null : new AtomicFile(new File(dir, FEEDBACK_FILE));
    }
}
