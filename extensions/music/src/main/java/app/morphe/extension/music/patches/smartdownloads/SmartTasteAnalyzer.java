/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7079
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.smartdownloads;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Analyses Smart Downloads playback history and feedback to build a {@link SmartTasteProfile}.
 * Only uses verified local metadata; never invents genres or moods when metadata is absent.
 */
public final class SmartTasteAnalyzer {

    private static final String[] KNOWN_STYLE_TOKENS = {
            "acoustic", "unplugged", "lofi", "lo-fi", "remix", "live",
            "instrumental", "soundtrack", "ost", "slowed", "reverb", "cover", "piano"
    };
    private static final long UNPLAYED_TASTE_PENALTY_AGE_MS = TimeUnit.DAYS.toMillis(7);

    private SmartTasteAnalyzer() {
    }

    public static SmartTasteProfile analyze(List<SmartDownloadTrack> tracks,
                                            SmartRecommendationFeedback feedback) {
        final long now = System.currentTimeMillis();
        Map<String, Double> rawArtistWeights = new HashMap<>();
        Map<String, String> displayArtistNames = new HashMap<>();
        Map<String, Integer> tokenCounts = new HashMap<>();
        Set<String> knownIds = new HashSet<>();
        List<SmartDownloadTrack> seeds = new ArrayList<>();
        int qualifiedCount = 0;

        for (SmartDownloadTrack t : tracks) {
            knownIds.add(t.videoId);
            if (t.isExcluded) continue;

            if (t.playCount > 0 || t.isLiked || t.isPinned) {
                qualifiedCount++;
                seeds.add(t);
            }

            if (!t.artist.isBlank()) {
                String primaryArtist = extractPrimaryArtist(t.artist);
                String norm = SmartRecommendationFeedback.normalize(primaryArtist);
                displayArtistNames.putIfAbsent(norm, primaryArtist);

                double weight = (t.playCount * 1.4)
                        + (t.isLiked ? 4.0 : 0.0)
                        + (t.isPinned ? 3.5 : 0.0)
                        + (t.activeDayCount * 0.8);

                if (SmartDownloadTrack.SOURCE_TASTE_AI.equals(t.source) && t.isCached) {
                    if (t.playCount >= 2) {
                        weight += 3.0;
                    } else if (t.playCount == 0 && t.cachedAtMs > 0
                            && (now - t.cachedAtMs) > UNPLAYED_TASTE_PENALTY_AGE_MS) {
                        weight -= 1.5;
                    }
                }

                if (weight != 0.0) {
                    rawArtistWeights.put(norm, rawArtistWeights.getOrDefault(norm, 0.0) + weight);
                }
            }

            if (!t.title.isBlank() && (t.playCount > 0 || t.isLiked)) {
                String lowerTitle = t.title.toLowerCase(Locale.ROOT);
                for (String token : KNOWN_STYLE_TOKENS) {
                    if (lowerTitle.contains(token)) {
                        tokenCounts.put(token, tokenCounts.getOrDefault(token, 0) + 1);
                    }
                }
            }
        }

        List<SmartTasteProfile.ArtistAffinity> affinities = new ArrayList<>();
        Map<String, Double> normalizedMap = new HashMap<>();
        double maxWeight = 1.0;

        for (Map.Entry<String, Double> e : rawArtistWeights.entrySet()) {
            String norm = e.getKey();
            double adjusted = e.getValue() * (1.0 + feedback.getArtistBias(norm));
            if (adjusted > 0.25) {
                normalizedMap.put(norm, adjusted);
                if (adjusted > maxWeight) maxWeight = adjusted;
            }
        }

        for (Map.Entry<String, Double> e : normalizedMap.entrySet()) {
            double normScore = e.getValue() / maxWeight;
            normalizedMap.put(e.getKey(), normScore);
            String display = displayArtistNames.getOrDefault(e.getKey(), e.getKey());
            affinities.add(new SmartTasteProfile.ArtistAffinity(display, normScore));
        }
        affinities.sort((a, b) -> Double.compare(b.weight, a.weight));

        seeds.sort((a, b) -> {
            if (a.isLiked != b.isLiked) return a.isLiked ? -1 : 1;
            int scoreCmp = Double.compare(b.recommendationScore, a.recommendationScore);
            if (scoreCmp != 0) return scoreCmp;
            return Integer.compare(b.playCount, a.playCount);
        });

        Set<String> recurringTokens = new HashSet<>();
        for (Map.Entry<String, Integer> e : tokenCounts.entrySet()) {
            if (e.getValue() >= 2) {
                recurringTokens.add(e.getKey());
            }
        }

        return new SmartTasteProfile(
                affinities,
                normalizedMap,
                seeds,
                recurringTokens,
                knownIds,
                qualifiedCount,
                now
        );
    }

    static String extractPrimaryArtist(String artist) {
        String trimmed = artist.trim();
        int comma = trimmed.indexOf(',');
        if (comma > 0) trimmed = trimmed.substring(0, comma).trim();
        int amp = trimmed.indexOf('&');
        if (amp > 0) trimmed = trimmed.substring(0, amp).trim();
        return trimmed.replace(" - Topic", "").trim();
    }
}
