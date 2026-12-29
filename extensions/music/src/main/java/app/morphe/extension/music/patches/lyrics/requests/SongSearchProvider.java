/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.requests;

import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.util.List;

import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;

/**
 * A provider that searches for the song, and has its lyrics in another request.
 */
abstract class SongSearchProvider implements LyricsProvider {

    /**
     * A song found by the search, with the metadata it came under.
     *
     * @param durationSec 0 if unknown.
     */
    protected record Song(JSONObject json, String title, String artist, long durationSec, @Nullable String album) {
        private int score(TrackInfo track) {
            return LyricsRequests.scoreTrackCandidate(title, artist, durationSec, album, track);
        }
    }

    /**
     * Lowest match score of a song that answers the plain lookup.
     */
    private final int minScore;

    SongSearchProvider(int minScore) {
        this.minScore = minScore;
    }

    /**
     * @return The songs found, in any order. Empty if none is found.
     */
    protected abstract List<Song> searchSongs(String keyword) throws Exception;

    @Nullable
    protected abstract Lyrics fetchLyrics(JSONObject song) throws Exception;

    private List<Song> searchSongs(TrackInfo track) throws Exception {
        return LyricsRequests.rankCandidates(searchSongs(track.title() + " " + track.artist()),
                song -> song.score(track));
    }

    @Override
    public boolean hasCandidates() {
        return true;
    }

    @Nullable
    @Override
    public FetchResult fetch(TrackInfo track) throws Exception {
        List<Song> songs = searchSongs(track);
        if (songs.isEmpty()) {
            return null;
        }
        Song best = songs.get(0);
        if (best.score(track) < minScore || !best.json.has("id")) {
            return null;
        }
        Lyrics lyrics = fetchLyrics(best.json);
        return lyrics == null ? null
                : FetchResult.of(lyrics, best.title, best.artist, best.durationSec, track);
    }

    @Override
    public List<Lyrics.ScoredLyrics> fetchCandidates(TrackInfo track) throws Exception {
        return Lyrics.sortScoredByScore(LyricsRequests.fetchCandidates(name(), searchSongs(track), song -> {
            Lyrics lyrics = song.json.has("id") ? fetchLyrics(song.json) : null;
            if (lyrics == null) {
                return null;
            }
            final int score = LyricsRequests.scoreLyricsCandidate(
                    song.title, song.artist, song.durationSec, lyrics, track);
            return new Lyrics.ScoredLyrics(score, lyrics);
        }));
    }
}
