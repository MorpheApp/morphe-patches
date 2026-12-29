/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2269
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.requests;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.List;

import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;

/**
 * A third party lyrics' backend.
 */
public interface LyricsProvider {

    /**
     * Provider name shown to the user as the lyrics source.
     */
    String name();

    /**
     * The playing video the lookup was started for, captured before any background work runs.
     * Providers keyed by video id must read this instead of the global
     * {@code VideoInformation}, which may have moved on to another video by the time the
     * request executes. A missing id means the lookup had no authoritative video binding yet.
     *
     * @param videoId       Captured video id, or {@code null}/empty when none is known.
     * @param videoLengthMs Captured video length in milliseconds, or 0 when unknown.
     */
    record RequestContext(@Nullable String videoId, long videoLengthMs) {

        public RequestContext {
            if (videoId != null && videoId.isEmpty()) {
                videoId = null;
            }
        }

        public static RequestContext none() {
            return new RequestContext(null, 0);
        }
    }

    /**
     * Fetches lyrics. Always called off the main thread.
     *
     * @return result, or {@code null} if this provider has none for the track. This is saved, so the
     *         provider is not asked for the track again for a long time.
     * @throws Exception If the lookup failed, so it is not known whether the provider has lyrics.
     */
    @Nullable
    FetchResult fetch(TrackInfo track) throws Exception;

    /**
     * Fetches lyrics for the track with the request's own captured video binding. Providers
     * that do not key by video id keep the default, which ignores the context.
     */
    @Nullable
    default FetchResult fetch(TrackInfo track, RequestContext context) throws Exception {
        return fetch(track);
    }

    /**
     * Fetches lyrics for the user's own terms, which may name a different recording.
     */
    @Nullable
    default FetchResult fetchBySearch(TrackInfo track) throws Exception {
        return fetch(track);
    }

    /**
     * Returns scored candidate lyrics for the track, the best first.
     * Scores use the shared match+sync scale from {@link LyricsRequests}.
     */
    default List<Lyrics.ScoredLyrics> fetchCandidates(TrackInfo track) throws Exception {
        FetchResult result = fetch(track);
        if (result == null || result.lyrics() == null || result.lyrics() == Lyrics.NOT_FOUND) {
            return Collections.emptyList();
        }
        int score = result.matchScore(track) + LyricsRequests.syncRank(result.lyrics());
        return Collections.singletonList(new Lyrics.ScoredLyrics(score, result.lyrics()));
    }

    /**
     * Candidate form of {@link #fetch(TrackInfo, RequestContext)} for providers keyed by video id.
     */
    default List<Lyrics.ScoredLyrics> fetchCandidates(TrackInfo track, RequestContext context)
            throws Exception {
        return fetchCandidates(track);
    }

    /**
     * Candidate form of {@link #fetchBySearch(TrackInfo)}.
     */
    default List<Lyrics.ScoredLyrics> fetchCandidatesBySearch(TrackInfo track) throws Exception {
        return fetchCandidates(track);
    }

    /**
     * Whether this provider supports multiple candidates per track.
     */
    default boolean hasCandidates() {
        return false;
    }

    record FetchResult(Lyrics lyrics,
                       @Nullable String sourceTitle,
                       @Nullable String sourceArtist,
                       long sourceDurationSec,
                       @Nullable TrackInfo queriedVariant,
                       boolean videoIdKeyed) {

        @Nullable
        public static FetchResult of(@Nullable Lyrics lyrics) {
            return lyrics == null ? null
                    : new FetchResult(lyrics, null, null, 0, null, true);
        }

        @Nullable
        public static FetchResult blind(@Nullable Lyrics lyrics) {
            return lyrics == null ? null
                    : new FetchResult(lyrics, null, null, 0, null, false);
        }

        @Nullable
        public static FetchResult of(@Nullable Lyrics lyrics, TrackInfo queriedVariant) {
            if (lyrics == null) {
                return null;
            }
            return new FetchResult(lyrics,
                    queriedVariant != null ? queriedVariant.title() : null,
                    queriedVariant != null ? queriedVariant.artist() : null,
                    queriedVariant != null ? queriedVariant.durationSeconds() : 0L,
                    queriedVariant,
                    false);
        }

        @Nullable
        public static FetchResult of(@Nullable Lyrics lyrics, String title, String artist,
                                     long durationSec, TrackInfo queriedVariant) {
            if (lyrics == null) {
                return null;
            }
            return new FetchResult(lyrics, title, artist, durationSec, queriedVariant, false);
        }

        @Nullable
        public static FetchResult searched(@Nullable Lyrics lyrics,
                                           @Nullable List<String> titles,
                                           @Nullable List<String> artists,
                                           long durationSec, TrackInfo track) {
            if (lyrics == null) {
                return null;
            }
            if (titles == null || titles.isEmpty()) {
                return blind(lyrics);
            }
            List<String> artistNames =
                    artists == null || artists.isEmpty() ? List.of("") : artists;
            for (String title : titles) {
                if (title == null || title.isEmpty()) {
                    continue;
                }
                for (String artist : artistNames) {
                    FetchResult result = new FetchResult(lyrics, title,
                            artist == null ? "" : artist, durationSec, null, false);
                    if (result.isHighMatch(track)) {
                        return result;
                    }
                }
            }
            return blind(lyrics);
        }

        public int matchScore(TrackInfo track) {
            if (sourceTitle != null && !sourceTitle.isEmpty()) {
                LyricsRequests.MatchVerdict v = LyricsRequests.evaluate(sourceTitle, sourceArtist,
                        sourceDurationSec, track);
                return LyricsRequests.isCustomMatchMode()
                        ? LyricsRequests.rankScore(v) : v.score();
            }
            if (queriedVariant != null) {
                LyricsRequests.MatchVerdict v = LyricsRequests.evaluate(queriedVariant.title(),
                        queriedVariant.artist(), queriedVariant.durationSeconds(), track);
                return LyricsRequests.isCustomMatchMode()
                        ? LyricsRequests.rankScore(v) : v.score();
            }
            return videoIdKeyed ? LyricsRequests.VIDEO_ID_TRUST : LyricsRequests.NEUTRAL;
        }

        /**
         * Whether a video-id-keyed result may be trusted. Requires the request id to match the
         * current binding and the result's metadata to agree with the track.
         *
         * @param requestVideoId       the id captured for this request, or null when none was known.
         * @param authoritativeVideoId the id playback is currently bound to, or null.
         */
        public boolean grantsVideoIdTrust(@Nullable String requestVideoId,
                                          @Nullable String authoritativeVideoId,
                                          TrackInfo track) {
            if (!videoIdKeyed || requestVideoId == null || authoritativeVideoId == null
                    || !requestVideoId.equals(authoritativeVideoId)) {
                return false;
            }
            // Metadata beats blind trust whenever it is present and contradicts the track.
            LyricsRequests.MatchVerdict v = metadataVerdict(track);
            return v == null || LyricsRequests.isMetadataConsistent(v);
        }

        @Nullable
        private LyricsRequests.MatchVerdict metadataVerdict(TrackInfo track) {
            if (sourceTitle != null && !sourceTitle.isEmpty()) {
                return LyricsRequests.evaluate(sourceTitle, sourceArtist, sourceDurationSec, track);
            }
            if (queriedVariant != null) {
                return LyricsRequests.evaluate(queriedVariant.title(), queriedVariant.artist(),
                        queriedVariant.durationSeconds(), track);
            }
            return null;
        }

        /** Whether this result clears the high-match gate for first display. */
        public boolean isHighMatch(TrackInfo track) {
            if (sourceTitle != null && !sourceTitle.isEmpty()) {
                return LyricsRequests.isHighMatch(LyricsRequests.evaluate(
                        sourceTitle, sourceArtist, sourceDurationSec, track));
            }
            if (queriedVariant != null) {
                return LyricsRequests.isHighMatch(LyricsRequests.evaluate(
                        queriedVariant.title(), queriedVariant.artist(),
                        queriedVariant.durationSeconds(), track));
            }
            if (videoIdKeyed) {
                return LyricsRequests.isHighMatch(LyricsRequests.MatchVerdict.videoIdTrust());
            }
            return false;
        }

        public boolean isBlind() {
            return (sourceTitle == null || sourceTitle.isEmpty())
                    && queriedVariant == null
                    && !videoIdKeyed;
        }

        public boolean isVideoIdKeyed() {
            return videoIdKeyed;
        }
    }
}
