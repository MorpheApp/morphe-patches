/*
 * Copyright 2026 Morphe.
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
 * A request to play music by name, as received by YouTube Music's media session.
 * For "play [song] by [artist]", the Google app can send one query containing both names
 * or put the title and artist in separate fields in the extras bundle.
 */
record GeminiSearch(String text, @Nullable ResultCategory requestedCategory, boolean hasNameFromExtras,
                    String artist, String album) {
    private static final String ANY_MEDIA_TYPE = "vnd.android.cursor.item/*";

    /**
     * The Google app sometimes leaves "on Morphe Music" in the query, with varying spellings.
     */
    private static final Pattern SPOKEN_MORPHE_SUFFIX = Pattern.compile(
            " on (?:morphe?|morf)(?: music)?$", Pattern.CASE_INSENSITIVE);

    /**
     * Only a trailing "(feat. ...)" credit is optional. A label such as "(Live)" identifies a recording.
     */
    private static final Pattern FEATURED_ARTISTS = Pattern.compile(
            " \\(feat\\. ([^()]+)\\)$", Pattern.CASE_INSENSITIVE);

    /**
     * Ordered from weakest to strongest. A title and artist match beats a top result
     * that matches the title alone.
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
     * A request can include both a song title and an album name. The Google app can use
     * {@link MediaStore#EXTRA_MEDIA_FOCUS} to specify which one to play.
     *
     * @return null to leave unsupported media types to YouTube Music.
     */
    @SuppressWarnings("deprecation")
    @Nullable
    static GeminiSearch from(@Nullable String query, @Nullable Bundle extras) {
        if (extras == null) extras = Bundle.EMPTY;
        String rawQuery = query == null ? "" : query.trim();
        String title = extras.getString(MediaStore.EXTRA_MEDIA_TITLE, "").trim();
        String artist = extras.getString(MediaStore.EXTRA_MEDIA_ARTIST, "").trim();
        String album = extras.getString(MediaStore.EXTRA_MEDIA_ALBUM, "").trim();
        // The Google app still sends playlist names in this deprecated field.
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
                // With a query, the artist can specify who sings the requested song.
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
        // A full query may already include the artist and album.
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

        // When the playlist name comes from the extras, "my" can be part of its saved name.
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
     * A voice request needs one playable result. Rank the matches, then check saved
     * playlists if the requested name could refer to one.
     */
    void resolveMediaId(List<SearchResult> results, CompletableFuture<String> mediaIdFuture) {
        if (matchesPlaylistAlias("supermix", "super mix", "my supermix", "my super mix")) {
            mediaIdFuture.complete(findMixMediaId(results, item -> item.title().equalsIgnoreCase("My Supermix")));
            return;
        }

        MatchRank bestRank = MatchRank.NONE;
        ResultCategory bestCategory = null;
        String bestMediaId = null;
        for (SearchResult result : results) {
            // "[artist] radio" should start the artist's mix even if a public playlist has that name.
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

            // Keep the first of two equally good songs. A tie between a song and an album
            // leaves the choice open until a stronger match appears.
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

        // For a mood or genre the suggested mix may have a different title.
        if (hasOnlyQuery() && bestMediaId == null) {
            bestMediaId = findMixMediaId(results, SearchResult::topResult);
        }
        findLibraryPlaylist(this::matchesPlaylistTitle, mediaIdFuture, bestMediaId);
    }

    /**
     * Private playlists may be missing from search. Check the Library for playlist requests
     * and for a query with no match or just a title match outside "Top result".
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
        // Only interpret "playlist" as a request type in the spoken query.
        if (hasNameFromExtras) return matchesText(title);
        return rankQuery(title, "playlist", MatchRank.TITLE) != MatchRank.NONE;
    }

    private MatchRank rankResult(SearchResult result) {
        // If the Google app specifies an album, a song with the same name cannot match.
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

        // A request may omit a guest credited in both the song title and the list of artists.
        var featuredCredit = FEATURED_ARTISTS.matcher(title);
        if (!featuredCredit.find()) return MatchRank.NONE;
        String featuredArtists = featuredCredit.group(1).replace(" and ", " & ");
        String guestCreditPattern = "(?:, | & )" + Pattern.quote(featuredArtists) + "(?= • |$)";
        return rankTitle(result, mediaType, title.substring(0, featuredCredit.start()),
                subtitle.replaceAll(guestCreditPattern, ""));
    }

    private boolean matchesPodcastTitle(String title, String subtitle) {
        String show = title.split(" \\| ", 2)[0];
        if (show.equalsIgnoreCase(subtitle + " Podcast")) show = subtitle;
        if (matchesText(show)) return true;

        // Speech recognition can insert a space in the show name.
        String spoken = SPOKEN_MORPHE_SUFFIX.matcher(text).replaceFirst("");
        return spoken.replace(" ", "").equalsIgnoreCase(show.replace(" ", ""));
    }

    private MatchRank rankTitle(SearchResult result, String mediaType, String title, String subtitle) {
        int remainingLength = text.length() - title.length();
        if (remainingLength < 0) return MatchRank.NONE;
        if (hasNameFromExtras && !matchesText(title)) return MatchRank.NONE;

        // YouTube Music lists the artist and album below the title, separated by bullets.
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

            // Try "[song] [artist]" and "[song] by [artist]" without splitting titles that contain "by".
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
        // "Album" in a spoken query can be part of a title. Give an album match priority
        // while still allowing an exact title match.
        if (matchesText(mediaType + " " + candidate)
                || matchesText("the " + mediaType + " " + candidate)
                || matchesText(candidate + " " + mediaType)) {
            return MatchRank.TYPE_IN_QUERY;
        }
        return matchesText(candidate) ? titleRank : MatchRank.NONE;
    }

    private boolean matchesText(String candidate) {
        // Ignore a trailing "on Morphe Music" only in the spoken query.
        if (hasNameFromExtras || text.length() == candidate.length()) return text.equalsIgnoreCase(candidate);
        return text.regionMatches(true, 0, candidate, 0, candidate.length())
                && SPOKEN_MORPHE_SUFFIX.matcher(text).region(candidate.length(), text.length()).matches();
    }
}
