/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7079
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.smartdownloads;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Local listening-taste profile built strictly from observed Smart Downloads history and metadata.
 */
public final class SmartTasteProfile {

    public static final class ArtistAffinity {
        public final String artist;
        public final double weight;

        public ArtistAffinity(String artist, double weight) {
            this.artist = artist;
            this.weight = weight;
        }
    }

    public final List<ArtistAffinity> topArtists;
    public final Map<String, Double> artistAffinityMap;
    public final List<SmartDownloadTrack> seedTracks;
    public final Set<String> recurringStyleTokens;
    public final Set<String> knownVideoIds;
    public final int qualifiedTrackCount;
    public final long builtAtMs;

    public SmartTasteProfile(List<ArtistAffinity> topArtists,
                             Map<String, Double> artistAffinityMap,
                             List<SmartDownloadTrack> seedTracks,
                             Set<String> recurringStyleTokens,
                             Set<String> knownVideoIds,
                             int qualifiedTrackCount,
                             long builtAtMs) {
        this.topArtists = Collections.unmodifiableList(topArtists);
        this.artistAffinityMap = Collections.unmodifiableMap(artistAffinityMap);
        this.seedTracks = Collections.unmodifiableList(seedTracks);
        this.recurringStyleTokens = Collections.unmodifiableSet(recurringStyleTokens);
        this.knownVideoIds = Collections.unmodifiableSet(knownVideoIds);
        this.qualifiedTrackCount = qualifiedTrackCount;
        this.builtAtMs = builtAtMs;
    }

    public boolean isEmpty() {
        return seedTracks.isEmpty() && topArtists.isEmpty();
    }
}
