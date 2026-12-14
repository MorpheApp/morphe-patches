/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.music.patches.MusicBrowserPatch.findLibraryPlaylist;

import android.os.Bundle;
import android.provider.MediaStore;

import androidx.annotation.Nullable;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import app.morphe.extension.music.patches.MusicSearchResponseParser.ResultCategory;
import app.morphe.extension.music.patches.MusicSearchResponseParser.SearchResult;

/**
 * The Google app calls YouTube Music's {@code onPlayFromSearch} with a query and an optional
 * {@link Bundle} of extras. For a Gemini request like "play [song] by [artist]", the title and
 * artist can arrive in separate extras or together as the query "[song] [artist]".
 */
record GeminiSearch(String text, @Nullable ResultCategory category, boolean hasExplicitName,
                    String artist, String album) {
    private static final String ANY_MEDIA_TYPE = "vnd.android.cursor.item/*";

    private static final Pattern SPOKEN_MORPHE_SUFFIX = Pattern.compile(
            " on (?:morphe?|morf)(?: music)?$", Pattern.CASE_INSENSITIVE);

    // Stripping all parenthesized text would also drop version labels such as "(Live)".
    private static final Pattern FEATURED_ARTISTS = Pattern.compile(
            " \\(feat\\. ([^()]+)\\)$", Pattern.CASE_INSENSITIVE);

    /**
     * {@link #resolveMediaId} compares ranks in declaration order, weakest first.
     * Matching both the title and artist beats a top result that matches only the title.
     */
    private enum MatchRank {
        NONE, TITLE, TOP_TITLE, TITLE_AND_DETAIL, TOP_TITLE_AND_DETAIL, EXPLICIT_TYPE
    }

    private GeminiSearch(String query, @Nullable ResultCategory category, String name, String artist, String album) {
        this(name.isEmpty() ? query : name, category, !name.isEmpty(), artist, album);
    }

    /**
     * A request can name both a song and its album. {@link MediaStore#EXTRA_MEDIA_FOCUS}
     * tells us which one to play. If the Google app omits it, infer the type from the other extras.
     *
     * @return null to let YouTube Music handle an unsupported media type.
     */
    @SuppressWarnings("deprecation")
    @Nullable
    static GeminiSearch from(@Nullable String query, @Nullable Bundle extras) {
        if (extras == null) extras = Bundle.EMPTY;
        String rawQuery = query == null ? "" : query.trim();
        String title = extras.getString(MediaStore.EXTRA_MEDIA_TITLE, "").trim();
        String artist = extras.getString(MediaStore.EXTRA_MEDIA_ARTIST, "").trim();
        String album = extras.getString(MediaStore.EXTRA_MEDIA_ALBUM, "").trim();
        // YouTube Music still reads the playlist name from this deprecated extra.
        String playlist = extras.getString(MediaStore.EXTRA_MEDIA_PLAYLIST, "").trim();
        String focus = extras.getString(MediaStore.EXTRA_MEDIA_FOCUS, "");

        // The query can be "[song]" with only the artist supplied in the extras.
        // Treating that as an artist search would discard the song title.
        if (focus.isEmpty() || ANY_MEDIA_TYPE.equals(focus)) {
            if (!title.isEmpty()) focus = MediaStore.Audio.Media.ENTRY_CONTENT_TYPE;
            else if (!playlist.isEmpty()) focus = MediaStore.Audio.Playlists.ENTRY_CONTENT_TYPE;
            else if (!album.isEmpty()) focus = MediaStore.Audio.Albums.ENTRY_CONTENT_TYPE;
            else if (!artist.isEmpty() && rawQuery.isEmpty()) focus = MediaStore.Audio.Artists.ENTRY_CONTENT_TYPE;
            else return new GeminiSearch(rawQuery, null, "", artist, "");
        }

        return switch (focus) {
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

    /**
     * If Google supplies the song title, artist and album separately, search for all three.
     * If the query is already "[song] [artist]", appending the artist extra would repeat the name.
     */
    String catalogQuery() {
        if (!hasExplicitName) return text;
        String query = text;
        if (!artist.isEmpty()) query += " " + artist;
        if (!album.isEmpty()) query += " " + album;
        return query;
    }

    private boolean isTextOnly() {
        return category == null && artist.isEmpty();
    }

    boolean matchesPlaylistAlias(String... names) {
        // A song and a mix can share a name. If Google asked for a song or named
        // a specific artist, a matching playlist name alone isn't enough.
        if (category != ResultCategory.PLAYLISTS && !isTextOnly()) return false;
        for (String alias : names) {
            if (matchesText(alias)) return true;
        }
        return false;
    }

    /**
     * Completes {@code request} with the selected media ID, or null if no playable result
     * matches or the choice is ambiguous. A Library lookup can finish after this method returns.
     */
    void resolveMediaId(List<SearchResult> results, CompletableFuture<String> request) {
        if (matchesPlaylistAlias("supermix", "super mix", "my supermix", "my super mix")) {
            request.complete(findMix(results, item -> item.title().equalsIgnoreCase("My Supermix")));
            return;
        }

        MatchRank bestRank = MatchRank.NONE;
        ResultCategory bestCategory = null;
        String catalogMediaId = null;
        for (SearchResult result : results) {
            // Prefer Start mix in the artist's menu over a public playlist named "[artist] radio".
            if (isTextOnly() && result.category() == ResultCategory.ARTISTS
                    && matchesText(result.title() + " radio")) {
                String radioId = result.artistRadioMediaId();
                if (radioId != null) {
                    request.complete(radioId);
                    return;
                }
            }

            MatchRank rank = rankResult(result);
            if (rank == MatchRank.NONE || rank.compareTo(bestRank) < 0) continue;

            // When two results of the same type tie, keep the first one YouTube Music returned.
            // A tie across types, such as a song and an album, is ambiguous. Keep the rank
            // when clearing the ID so a weaker match can't win.
            if (rank == bestRank) {
                if (result.category() != bestCategory && result.mediaId() != null) catalogMediaId = null;
                continue;
            }

            String candidateId = result.mediaId();
            if (candidateId == null) continue;
            bestRank = rank;
            bestCategory = result.category();
            catalogMediaId = candidateId;
        }

        // Google can put "playlist" in the query instead of specifying the type in the extras.
        // A top public result in either case can share its name with the user's private playlist.
        final boolean playlistInQuery = bestCategory == ResultCategory.PLAYLISTS
                && bestRank == MatchRank.EXPLICIT_TYPE;
        final boolean checkLibrary = category == ResultCategory.PLAYLISTS
                || (isTextOnly() && (playlistInQuery || bestRank.compareTo(MatchRank.TOP_TITLE) < 0));
        if (!checkLibrary) {
            request.complete(catalogMediaId);
            return;
        }

        // For a mood or genre, YouTube Music can suggest a mix with a different title.
        if (isTextOnly() && catalogMediaId == null) catalogMediaId = findMix(results, SearchResult::topResult);
        findLibraryPlaylist(this::matchesPlaylistTitle, request, catalogMediaId);
    }

    @Nullable
    private static String findMix(List<SearchResult> results, Predicate<SearchResult> matches) {
        for (SearchResult result : results) {
            if (!matches.test(result) || !result.isMix()) continue;
            String mediaId = result.mediaId();
            if (mediaId != null) return mediaId;
        }
        return null;
    }

    private boolean matchesPlaylistTitle(String title) {
        // In the query "[name] playlist", "playlist" can describe the type of result.
        // In EXTRA_MEDIA_PLAYLIST, every word belongs to the name.
        if (hasExplicitName) return matchesText(title);
        return rankQuery(title, "playlist", MatchRank.TITLE) != MatchRank.NONE;
    }

    private MatchRank rankResult(SearchResult result) {
        // When Google requests an album, even a song with the exact same title is a mismatch.
        if (category != null && category != result.category()) return MatchRank.NONE;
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

        // Speech recognition can split a show name into two words. Only ignore spaces
        // when YouTube Music already picked the podcast as the top result.
        if (isTextOnly() && result.topResult() && result.category() == ResultCategory.PODCASTS
                && matchesPodcastTitle(title, subtitle)) {
            return MatchRank.TOP_TITLE;
        }
        MatchRank rank = rankTitle(result, mediaType, title, subtitle);
        if (rank != MatchRank.NONE || result.category() != ResultCategory.SONGS) return rank;

        // Google can omit a featured artist who appears in both the song title and the artist list.
        // Only remove a full credit so a shorter name can't match part of a longer one.
        var credit = FEATURED_ARTISTS.matcher(title);
        if (!credit.find()) return MatchRank.NONE;
        String featuredArtists = credit.group(1).replace(" and ", " & ");
        String guestCredit = "(?:, | & )" + Pattern.quote(featuredArtists) + "(?= • |$)";
        return rankTitle(result, mediaType, title.substring(0, credit.start()),
                subtitle.replaceAll(guestCredit, ""));
    }

    private boolean matchesPodcastTitle(String title, String subtitle) {
        String show = title.split(" \\| ", 2)[0];
        if (show.equalsIgnoreCase(subtitle + " Podcast")) show = subtitle;
        if (matchesText(show)) return true;

        String spoken = SPOKEN_MORPHE_SUFFIX.matcher(text).replaceFirst("");
        return spoken.replace(" ", "").equalsIgnoreCase(show.replace(" ", ""));
    }

    private MatchRank rankTitle(SearchResult result, String mediaType, String title, String subtitle) {
        final int remainingLength = text.length() - title.length();
        if (remainingLength < 0 || (hasExplicitName && !matchesText(title))) return MatchRank.NONE;

        // YouTube Music separates the artist and album in a song's subtitle with a bullet.
        // A cover can have the same title, so check the requested artist even for the top result.
        String[] details = subtitle.split(" • ");
        final boolean artistIsTitle = result.category() == ResultCategory.ARTISTS && artist.equalsIgnoreCase(title);
        if (!artistIsTitle && !matchesDetail(artist, details)) return MatchRank.NONE;
        if (!matchesDetail(album, details)) return MatchRank.NONE;

        MatchRank titleRank = result.topResult() ? MatchRank.TOP_TITLE : MatchRank.TITLE;
        if (hasExplicitName) return titleRank;

        MatchRank match = rankQuery(title, mediaType, titleRank);
        if (remainingLength == 0) return match;
        MatchRank detailRank = result.topResult() ? MatchRank.TOP_TITLE_AND_DETAIL : MatchRank.TITLE_AND_DETAIL;
        for (String entry : details) {
            if (match == MatchRank.EXPLICIT_TYPE) break;
            String detail = entry.trim();
            if (detail.isEmpty() || detail.length() >= remainingLength) continue;

            // Google can send "[song] [artist]" or "[song] by [artist]".
            // Build both from the result. Splitting the query on "by" could split the title itself.
            MatchRank joined = rankQuery(title + " " + detail, mediaType, detailRank);
            MatchRank by = rankQuery(title + " by " + detail, mediaType, detailRank);
            if (joined.compareTo(match) > 0) match = joined;
            if (by.compareTo(match) > 0) match = by;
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
        // For "the album [name]", prefer the album called "[name]" over a result
        // whose title happens to be the entire phrase.
        if (matchesText(mediaType + " " + candidate)
                || matchesText("the " + mediaType + " " + candidate)
                || matchesText(candidate + " " + mediaType)) {
            return MatchRank.EXPLICIT_TYPE;
        }
        return matchesText(candidate) ? titleRank : MatchRank.NONE;
    }

    /**
     * Google can leave "on Morphe Music" in the spoken query. A name supplied in the extras
     * must match in full, even if it ends with the same words.
     */
    private boolean matchesText(String candidate) {
        if (hasExplicitName || text.length() == candidate.length()) return text.equalsIgnoreCase(candidate);
        return text.regionMatches(true, 0, candidate, 0, candidate.length())
                && SPOKEN_MORPHE_SUFFIX.matcher(text).region(candidate.length(), text.length()).matches();
    }
}
