/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6601
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.music.patches.AndroidAutoPatch.findLibraryPlaylist;

import android.os.Bundle;
import android.provider.MediaStore;

import androidx.annotation.Nullable;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import app.morphe.extension.music.patches.AndroidAutoSearchResponseParser.ResultCategory;
import app.morphe.extension.music.patches.AndroidAutoSearchResponseParser.SearchResult;

/**
 * Gemini can send "[song] [artist]" as one query with a wildcard media type
 * and no title or artist extras.
 */
record GeminiSearch(String text, @Nullable ResultCategory requestedCategory, boolean hasNameFromExtras,
                    String artist, String album) {
    private static final String ANY_MEDIA_TYPE = "vnd.android.cursor.item/*";

    /**
     * Gemini sometimes spells "Morphe" as "Morph" or "Morf".
     */
    private static final Pattern SPOKEN_MORPHE_SUFFIX = Pattern.compile(
            " on (?:morphe?|morf)(?: music)?$", Pattern.CASE_INSENSITIVE);

    /**
     * Stripping all text in parentheses would let "[song]" match "[song] (Live)".
     */
    private static final Pattern FEATURED_ARTISTS = Pattern.compile(
            " \\(feat\\. ([^()]+)\\)$", Pattern.CASE_INSENSITIVE);

    /**
     * Weakest first. "Top result" can break a tie between a song and album with the same title and artist.
     */
    private enum MatchRank {
        NONE, TITLE, TOP_TITLE, TITLE_AND_DETAIL, TOP_TITLE_AND_DETAIL, TYPE_IN_QUERY
    }

    private GeminiSearch(String query, @Nullable ResultCategory requestedCategory,
                         String nameFromExtras, String artist, String album) {
        this(nameFromExtras.isEmpty() ? query : nameFromExtras, requestedCategory,
                !nameFromExtras.isEmpty(), artist, album);
    }

    /**
     * When song and album names arrive together, {@link MediaStore#EXTRA_MEDIA_FOCUS} says which to play.
     *
     * @return null to leave unsupported requests to YouTube Music.
     */
    @SuppressWarnings("deprecation")
    @Nullable
    static GeminiSearch from(@Nullable String query, @Nullable Bundle extras) {
        if (extras == null) extras = Bundle.EMPTY;
        String rawQuery = query == null ? "" : query.trim();
        String title = extras.getString(MediaStore.EXTRA_MEDIA_TITLE, "").trim();
        String artist = extras.getString(MediaStore.EXTRA_MEDIA_ARTIST, "").trim();
        String album = extras.getString(MediaStore.EXTRA_MEDIA_ALBUM, "").trim();
        // YouTube Music reads playlist names from this deprecated extra.
        String playlist = extras.getString(MediaStore.EXTRA_MEDIA_PLAYLIST, "").trim();
        String mediaFocus = extras.getString(MediaStore.EXTRA_MEDIA_FOCUS, "");

        if (mediaFocus.isEmpty() || ANY_MEDIA_TYPE.equals(mediaFocus)) {
            if (!title.isEmpty()) {
                mediaFocus = MediaStore.Audio.Media.ENTRY_CONTENT_TYPE;
            } else if (!playlist.isEmpty()) {
                mediaFocus = MediaStore.Audio.Playlists.ENTRY_CONTENT_TYPE;
            } else if (!album.isEmpty()) {
                mediaFocus = MediaStore.Audio.Albums.ENTRY_CONTENT_TYPE;
            } else if (!artist.isEmpty() && rawQuery.isEmpty()) {
                mediaFocus = MediaStore.Audio.Artists.ENTRY_CONTENT_TYPE;
            } else {
                // The query can still be a song title when only the artist extra is set.
                return new GeminiSearch(rawQuery, null, "", artist, "");
            }
        }

        return switch (mediaFocus) {
            case MediaStore.Audio.Media.ENTRY_CONTENT_TYPE ->
                    new GeminiSearch(rawQuery, ResultCategory.SONGS, title, artist, album);
            case MediaStore.Audio.Albums.ENTRY_CONTENT_TYPE ->
                    new GeminiSearch(rawQuery, ResultCategory.ALBUMS, album, artist, "");
            case MediaStore.Audio.Artists.ENTRY_CONTENT_TYPE ->
                    new GeminiSearch(rawQuery, ResultCategory.ARTISTS, artist, "", "");
            case MediaStore.Audio.Playlists.ENTRY_CONTENT_TYPE ->
                    new GeminiSearch(rawQuery, ResultCategory.PLAYLISTS, playlist, "", "");
            default -> null;
        };
    }

    String searchQuery() {
        // The query may already include the artist and album.
        if (!hasNameFromExtras) return text;
        String query = text;
        if (!artist.isEmpty()) query += " " + artist;
        if (!album.isEmpty()) query += " " + album;
        return query;
    }

    private boolean hasOnlyQuery() {
        return requestedCategory == null && artist.isEmpty();
    }

    boolean matchesLikedMusic() {
        if (matchesPlaylistAlias("liked songs", "liked music")) return true;

        // "My" can be part of the saved playlist name.
        return !hasNameFromExtras && matchesPlaylistAlias("my liked songs", "my liked music");
    }

    private boolean matchesPlaylistAlias(String... names) {
        if (requestedCategory != ResultCategory.PLAYLISTS && !hasOnlyQuery()) return false;
        for (String alias : names) {
            if (matchesText(alias)) return true;
        }
        return false;
    }

    /**
     * Completes {@code mediaIdFuture} with one playable ID or null.
     */
    void resolveMediaId(List<SearchResult> results, CompletableFuture<String> mediaIdFuture) {
        // Gemini transcribes "supermix" as one or two words.
        if (matchesPlaylistAlias("supermix", "super mix", "my supermix", "my super mix")) {
            mediaIdFuture.complete(findMixMediaId(results, item -> item.title().equalsIgnoreCase("My Supermix")));
            return;
        }

        MatchRank bestRank = MatchRank.NONE;
        ResultCategory bestCategory = null;
        String bestMediaId = null;
        for (SearchResult result : results) {
            // "[artist] radio" matched a public playlist instead of the artist's station.
            if (hasOnlyQuery() && result.category() == ResultCategory.ARTISTS
                    && matchesText(result.title() + " radio")) {
                String radioId = result.artistRadioMediaId();
                if (radioId != null) {
                    mediaIdFuture.complete(radioId);
                    return;
                }
            }

            MatchRank rank = rankResult(result);
            if (rank == MatchRank.NONE || rank.compareTo(bestRank) < 0) continue;

            // Keep the first match within a type. Don't guess between tied types.
            if (rank == bestRank) {
                if (result.category() != bestCategory && result.mediaId() != null) {
                    bestMediaId = null;
                }
                continue;
            }

            String candidateId = result.mediaId();
            if (candidateId == null) continue;
            bestRank = rank;
            bestCategory = result.category();
            bestMediaId = candidateId;
        }

        if (!shouldSearchLibrary(bestCategory, bestRank)) {
            mediaIdFuture.complete(bestMediaId);
            return;
        }

        // A mood request returned a mix with none of the query words in its title.
        if (hasOnlyQuery() && bestMediaId == null) {
            bestMediaId = findMixMediaId(results, SearchResult::topResult);
        }
        findLibraryPlaylist(this::matchesPlaylistTitle, mediaIdFuture, bestMediaId);
    }

    /**
     * Private playlists can be missing from search, even with an exact title.
     */
    private boolean shouldSearchLibrary(@Nullable ResultCategory bestCategory, MatchRank bestRank) {
        if (requestedCategory == ResultCategory.PLAYLISTS) return true;
        if (!hasOnlyQuery()) return false;

        return switch (bestRank) {
            case NONE, TITLE -> true;
            case TYPE_IN_QUERY -> bestCategory == ResultCategory.PLAYLISTS;
            default -> false;
        };
    }

    @Nullable
    private static String findMixMediaId(List<SearchResult> results, Predicate<SearchResult> matches) {
        for (SearchResult result : results) {
            if (!matches.test(result) || !result.isMix()) continue;
            String mediaId = result.mediaId();
            if (mediaId != null) return mediaId;
        }
        return null;
    }

    private boolean matchesPlaylistTitle(String title) {
        // "Playlist" can be part of the saved name.
        if (hasNameFromExtras) return matchesText(title);
        return rankQuery(title, "playlist", MatchRank.TITLE) != MatchRank.NONE;
    }

    private MatchRank rankResult(SearchResult result) {
        if (requestedCategory != null && requestedCategory != result.category()) return MatchRank.NONE;
        String mediaType = switch (result.category()) {
            case SONGS -> "song";
            case ALBUMS -> "album";
            case ARTISTS -> "artist";
            case PLAYLISTS -> "playlist";
            case PODCASTS -> "podcast";
            case EPISODES -> "episode";
            default -> "";
        };
        if (mediaType.isEmpty()) return MatchRank.NONE;

        String title = result.title();
        String subtitle = result.subtitle();

        if (hasOnlyQuery() && result.topResult() && result.category() == ResultCategory.PODCASTS
                && matchesPodcastTitle(title, subtitle)) {
            return MatchRank.TOP_TITLE;
        }
        MatchRank rank = rankTitle(result, mediaType, title, subtitle);
        if (rank != MatchRank.NONE || result.category() != ResultCategory.SONGS) return rank;

        // Guests omitted from the request can appear as "(feat. A and B)" and "Artist, A & B".
        var featuredCredit = FEATURED_ARTISTS.matcher(title);
        if (!featuredCredit.find()) return MatchRank.NONE;
        String featuredArtists = featuredCredit.group(1).replace(" and ", " & ");
        String guestCreditPattern = "(?:, | & )" + Pattern.quote(featuredArtists) + "(?= • |$)";
        return rankTitle(result, mediaType, title.substring(0, featuredCredit.start()),
                subtitle.replaceAll(guestCreditPattern, ""));
    }

    private boolean matchesPodcastTitle(String title, String subtitle) {
        // YouTube Music can list a show as "[show] Podcast | Full Episodes".
        String show = title.split(" \\| ", 2)[0];
        if (show.equalsIgnoreCase(subtitle + " Podcast")) show = subtitle;
        if (matchesText(show)) return true;

        // Gemini split a show name into two words that exactly matched a song title.
        String spoken = SPOKEN_MORPHE_SUFFIX.matcher(text).replaceFirst("");
        return spoken.replace(" ", "").equalsIgnoreCase(show.replace(" ", ""));
    }

    private MatchRank rankTitle(SearchResult result, String mediaType, String title, String subtitle) {
        int remainingLength = text.length() - title.length();
        if (remainingLength < 0) return MatchRank.NONE;
        if (hasNameFromExtras && !matchesText(title)) return MatchRank.NONE;

        // The subtitle lists the type, artist and duration. Check the artist to avoid covers.
        String[] details = subtitle.split(" • ");
        boolean artistIsTitle = result.category() == ResultCategory.ARTISTS && artist.equalsIgnoreCase(title);
        if (!artistIsTitle && !matchesDetail(artist, details)) return MatchRank.NONE;
        if (!matchesDetail(album, details)) return MatchRank.NONE;

        MatchRank titleRank = result.topResult() ? MatchRank.TOP_TITLE : MatchRank.TITLE;
        if (hasNameFromExtras) return titleRank;

        MatchRank match = rankQuery(title, mediaType, titleRank);
        if (remainingLength == 0) return match;
        MatchRank detailRank = result.topResult() ? MatchRank.TOP_TITLE_AND_DETAIL : MatchRank.TITLE_AND_DETAIL;
        for (String entry : details) {
            if (match == MatchRank.TYPE_IN_QUERY) break;
            String detail = entry.trim();
            if (detail.isEmpty() || detail.length() >= remainingLength) continue;

            // Gemini sometimes drops "by" from "[song] by [artist]".
            MatchRank withoutBy = rankQuery(title + " " + detail, mediaType, detailRank);
            MatchRank withBy = rankQuery(title + " by " + detail, mediaType, detailRank);
            if (withoutBy.compareTo(match) > 0) match = withoutBy;
            if (withBy.compareTo(match) > 0) match = withBy;
        }
        return match;
    }

    private static boolean matchesDetail(String requested, String[] details) {
        if (requested.isEmpty()) return true;
        for (String detail : details) {
            if (requested.equalsIgnoreCase(detail.trim())) return true;
        }
        return false;
    }

    private MatchRank rankQuery(String candidate, String mediaType, MatchRank titleRank) {
        // "Album" can be part of a title, so in the query it only affects ranking.
        if (matchesText(mediaType + " " + candidate)
                || matchesText("the " + mediaType + " " + candidate)
                || matchesText(candidate + " " + mediaType)) {
            return MatchRank.TYPE_IN_QUERY;
        }
        return matchesText(candidate) ? titleRank : MatchRank.NONE;
    }

    private boolean matchesText(String candidate) {
        // The Google app can leave "on Morphe Music" at the end of the query.
        if (hasNameFromExtras || text.length() == candidate.length()) return text.equalsIgnoreCase(candidate);
        return text.regionMatches(true, 0, candidate, 0, candidate.length())
                && SPOKEN_MORPHE_SUFFIX.matcher(text).region(candidate.length(), text.length()).matches();
    }
}
