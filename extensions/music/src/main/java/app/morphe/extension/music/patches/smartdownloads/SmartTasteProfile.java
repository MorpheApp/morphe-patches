/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7079
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.smartdownloads;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.music.shared.metadata.ArtistCredits;
import app.morphe.extension.music.shared.metadata.MetadataRules;

/**
 * What the user likes, from the songs Smart downloads knows and the answers to the recommendations.
 *
 * @param topArtists    Names of the artists, the most liked first.
 * @param artistWeights How much each artist is liked, from 0 to 1, by {@link #artistKey}.
 * @param seeds         Played, liked and pinned songs, the best first.
 * @param styles        Styles that more than one of the played songs has in its title.
 */
public record SmartTasteProfile(List<String> topArtists, Map<String, Double> artistWeights,
                                List<SmartDownloadTrack> seeds, Set<String> styles) {

    private static final double PLAY_WEIGHT = 1.4;
    private static final double ACTIVE_DAY_WEIGHT = 0.8;
    private static final double LIKED_WEIGHT = 4.0;
    private static final double PINNED_WEIGHT = 3.5;
    /** A downloaded recommendation that is played again, or never. */
    private static final double RECOMMENDATION_PLAYED_WEIGHT = 3.0;
    private static final double RECOMMENDATION_IGNORED_WEIGHT = -1.5;
    private static final int RECOMMENDATION_PLAYED_COUNT = 2;
    private static final long RECOMMENDATION_IGNORED_MS = TimeUnit.DAYS.toMillis(7);
    private static final double MIN_ARTIST_WEIGHT = 0.25;
    private static final int MIN_SONGS_OF_STYLE = 2;

    private static final Pattern STYLE = Pattern.compile("(?i)\\b(?:acoustic|unplugged|lo-?fi|remix|live"
            + "|instrumental|soundtrack|ost|slowed|reverb|cover|piano)\\b");

    private static final Comparator<SmartDownloadTrack> BEST_SEED_FIRST = Comparator
            .comparing((SmartDownloadTrack track) -> track.isLiked)
            .thenComparingDouble(track -> track.recommendationScore)
            .thenComparingInt(track -> track.playCount)
            .reversed();

    static SmartTasteProfile create(List<SmartDownloadTrack> tracks, SmartRecommendationFeedback feedback, long nowMs) {
        Map<String, Double> weights = new HashMap<>();
        Map<String, String> names = new HashMap<>();
        Map<String, Integer> styleCounts = new HashMap<>();
        List<SmartDownloadTrack> seeds = new ArrayList<>();

        for (SmartDownloadTrack track : tracks) {
            if (track.isExcluded) continue;

            if (track.playCount > 0 || track.isLiked || track.isPinned) {
                seeds.add(track);
                for (String style : findStyles(track.title)) {
                    styleCounts.merge(style, 1, Integer::sum);
                }
            }

            String artist = firstArtist(track.artist);
            if (!artist.isEmpty()) {
                String key = artistKey(artist);
                names.putIfAbsent(key, artist);
                weights.merge(key, weightOf(track, nowMs), Double::sum);
            }
        }

        weights.replaceAll((key, weight) -> weight * (1 + feedback.getArtistBias(key)));
        weights.values().removeIf(weight -> weight <= MIN_ARTIST_WEIGHT);
        if (!weights.isEmpty()) {
            final double maxWeight = Collections.max(weights.values());
            weights.replaceAll((key, weight) -> weight / maxWeight);
        }

        List<String> topArtists = new ArrayList<>();
        weights.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed())
                .forEach(entry -> topArtists.add(names.get(entry.getKey())));

        seeds.sort(BEST_SEED_FIRST);
        styleCounts.values().removeIf(count -> count < MIN_SONGS_OF_STYLE);
        return new SmartTasteProfile(topArtists, weights, seeds, styleCounts.keySet());
    }

    private static double weightOf(SmartDownloadTrack track, long nowMs) {
        double weight = track.playCount * PLAY_WEIGHT + track.activeDayCount * ACTIVE_DAY_WEIGHT;
        if (track.isLiked) weight += LIKED_WEIGHT;
        if (track.isPinned) weight += PINNED_WEIGHT;
        if (track.isRecommended && track.isCached) {
            if (track.playCount >= RECOMMENDATION_PLAYED_COUNT) {
                weight += RECOMMENDATION_PLAYED_WEIGHT;
            } else if (track.playCount == 0 && nowMs - track.cachedAtMs > RECOMMENDATION_IGNORED_MS) {
                weight += RECOMMENDATION_IGNORED_WEIGHT;
            }
        }
        return weight;
    }

    /**
     * @return The first artist of a credit such as "A, B & C", or an empty string if there is none.
     */
    static String firstArtist(String credit) {
        List<String> names = ArtistCredits.split(MetadataRules.removeArtistClutter(credit));
        return names.isEmpty() ? "" : names.get(0);
    }

    /**
     * @return The first artist of a credit in the form that is used to compare artists.
     */
    static String artistKey(String credit) {
        return MetadataRules.normalizeForCatalog(firstArtist(credit), false);
    }

    /**
     * @return The styles named in a title, as whole words, so "Lost" is not a soundtrack.
     */
    static Set<String> findStyles(String title) {
        Set<String> styles = new HashSet<>();
        Matcher matcher = STYLE.matcher(title);
        while (matcher.find()) {
            styles.add(matcher.group().toLowerCase(Locale.ROOT).replace("-", ""));
        }
        return styles;
    }
}
