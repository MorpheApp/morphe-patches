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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;

import app.morphe.extension.music.patches.AndroidAutoSearchResponseParser.ResultCategory;
import app.morphe.extension.music.patches.AndroidAutoSearchResponseParser.SearchResult;
import app.morphe.extension.music.shared.metadata.ArtistCredits;
import app.morphe.extension.music.shared.metadata.MetadataRules;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;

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

    private static final Pattern DURATION = Pattern.compile("\\p{N}+(?::\\p{N}+)+");

    private static final int ALBUM_LABEL = ResourceUtils.getStringIdentifier("album_label");
    private static final int SINGLE_LABEL = ResourceUtils.getStringIdentifier("single_label");
    private static final int EP_LABEL = ResourceUtils.getStringIdentifier("ep_label");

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
            mediaIdFuture.complete(mediaId(findSupermix(results)));
            return;
        }

        String radioId = findArtistRadioMediaId(results);
        if (radioId != null) {
            mediaIdFuture.complete(radioId);
            return;
        }

        Selection selection = select(results);
        String mediaId = mediaId(selection.result());
        if (selection.searchLibrary()) {
            // Private playlists can be missing from search. Keep the catalog result if the library has no match.
            findLibraryPlaylist(this::matchesPlaylistTitle, mediaIdFuture, mediaId);
        } else {
            mediaIdFuture.complete(mediaId);
        }
    }

    @Nullable
    private static String mediaId(@Nullable SearchResult result) {
        return result == null ? null : result.mediaId();
    }

    /**
     * @param result        What to play, or null if nothing in the search results can be used.
     * @param searchLibrary If a saved playlist with the requested name is preferred over the result.
     */
    record Selection(@Nullable SearchResult result, boolean searchLibrary) {
    }

    /**
     * Prefer the first direct match. For a song or an untyped request without one, use the first
     * playable result unless another recording is closer to the request.
     */
    Selection select(List<SearchResult> results) {
        SearchResult first = null;
        for (SearchResult result : results) {
            if (!result.isPlayable()) continue;
            if (matchesRequest(result)) {
                return new Selection(result, result.category() == ResultCategory.PLAYLISTS);
            }
            if (first == null) first = result;
        }

        if (requestedCategory != null && requestedCategory != ResultCategory.SONGS) {
            return new Selection(null, requestedCategory == ResultCategory.PLAYLISTS);
        }
        if (first != null && hasOnlyQuery() && first.topResult() && matchesText(first.title())) {
            return new Selection(first, false);
        }
        if (first != null && canReplace(first)) first = findRecording(results, first);
        // A query without a media type or artist can also be the name of a saved playlist.
        return new Selection(first, hasOnlyQuery());
    }

    /**
     * An album starts at track one, which can be unrelated to the requested song.
     * Keep an artist, playlist, single or EP that YouTube Music lists first.
     */
    private static boolean canReplace(SearchResult first) {
        return switch (first.category()) {
            case SONGS, VIDEOS, EPISODES -> true;
            default -> isRelease(first, ALBUM_LABEL);
        };
    }

    /**
     * Albums, singles and EPs share a result category. The subtitle uses the language of the app,
     * which can differ from the language of the Morphe settings that {@link ResourceUtils} uses.
     */
    private static boolean isRelease(SearchResult result, int label) {
        return result.category() == ResultCategory.ALBUMS && result.subtitle().startsWith(
                Utils.getContext().getApplicationContext().getString(label) + " • ");
    }

    private static String normalize(String value) {
        // Unicode decomposition can turn styled letters into uppercase Latin characters.
        return MetadataRules.normalizeForCatalog(value, false).toLowerCase(Locale.ROOT);
    }

    private static String withoutSpaces(String value) {
        return value.replace(" ", "");
    }

    private static List<String> words(String value) {
        return Arrays.asList(value.split(" "));
    }

    private static String artistCredit(SearchResult result) {
        // Some rows omit the media type, leaving the artist followed by the duration.
        String[] details = result.subtitle().split(" • ", 3);
        return details.length == 1 || DURATION.matcher(details[1]).matches() ? details[0] : details[1];
    }

    /**
     * @return The normalized name of each credited artist. A band name can contain a separator,
     *         so the entire credit comes first if it was split.
     */
    private static List<String> artistNames(String credit) {
        List<String> names = new ArrayList<>();
        List<String> artists = ArtistCredits.split(credit);
        if (artists.size() > 1) names.add(normalize(credit));
        for (String artist : artists) names.add(normalize(artist));
        return names;
    }

    private static boolean isPlayableTrack(SearchResult result) {
        return (result.category() == ResultCategory.SONGS || result.category() == ResultCategory.VIDEOS)
                && result.isPlayable();
    }

    /**
     * @return The normalized title without spaces or featured artists.
     */
    private static String titleWithoutGuests(SearchResult result) {
        return withoutSpaces(normalize(FEATURED_ARTISTS.matcher(result.title()).replaceFirst("")));
    }

    /**
     * @return The query without the artist, or the unchanged query if that would leave nothing
     *         or if it does not contain the artist.
     */
    private static String withoutArtist(String query, String artist) {
        if (artist.isEmpty() || artist.equals(query)) return query;
        String padded = " " + query + " ";
        String name = " " + artist + " ";
        int start = padded.indexOf(name);
        if (start < 0) return query;
        return (padded.substring(0, start) + " " + padded.substring(start + name.length())).trim();
    }

    /**
     * Gemini can send the title and artist in either order. Use the artist entries on this page
     * to identify the title when the request has no separate artist field.
     */
    private static String requestedTitle(String query, List<SearchResult> results) {
        for (SearchResult result : results) {
            if (result.category() != ResultCategory.ARTISTS) continue;
            String title = withoutArtist(query, normalize(result.title()));
            if (!title.equals(query)) return title;
        }
        return query;
    }

    private static boolean oneEditApart(String a, String b) {
        // A single edit can change half of a short name.
        int length = Math.min(a.length(), b.length());
        if (length < 3 || Math.abs(a.length() - b.length()) > 1) return false;
        int start = 0;
        while (start < length && a.charAt(start) == b.charAt(start)) start++;
        int remaining = length - start;
        if (a.length() == b.length()) remaining--;
        return remaining >= 0 && a.regionMatches(a.length() - remaining, b, b.length() - remaining, remaining);
    }

    /**
     * Spaces and punctuation can differ between a transcript and the name on the recording.
     *
     * @param title The normalized title of a result without spaces.
     * @return The artist the query names next to the entire title, without spaces.
     *         Empty if the rest of the query is not only the title.
     */
    private static String artistFromQuery(String query, String title) {
        // The title and artist must still meet at a word boundary.
        for (int i = query.indexOf(' '); i >= 0; i = query.indexOf(' ', i + 1)) {
            String before = withoutSpaces(query.substring(0, i));
            String after = query.substring(i + 1);
            if (title.equals(before)) {
                if (after.startsWith("by ")) after = after.substring("by ".length());
                return withoutSpaces(after);
            }
            if (title.equals(withoutSpaces(after))) return before;
        }
        return "";
    }

    /**
     * Prefer a song or video with exactly the requested title and artist, then one with a different
     * spelling of the artist, then the one that shares the most words with the request.
     */
    private SearchResult findRecording(List<SearchResult> results, SearchResult first) {
        String query = normalize(hasNameFromExtras ? text : SPOKEN_MORPHE_SUFFIX.matcher(text).replaceFirst(""));
        String title = query;
        // Empty if the artist is unknown or is part of the query.
        String separateArtist = normalize(artist);
        if (separateArtist.isEmpty()) {
            title = requestedTitle(query, results);
        } else if (!hasNameFromExtras) {
            title = withoutArtist(query, separateArtist);
            if (!title.equals(query)) separateArtist = "";
        }

        // If the artist is already known, a similar spelling can belong to a different artist.
        boolean allowSpellingChange = separateArtist.isEmpty() && title.equals(query);
        SearchResult closeMatch = null;
        for (SearchResult result : results) {
            if (!isPlayableTrack(result)) continue;
            String name = titleWithoutGuests(result);
            if (name.isEmpty()) continue;

            String expected;
            if (separateArtist.isEmpty()) {
                expected = artistFromQuery(query, name);
            } else {
                expected = name.equals(withoutSpaces(query)) ? withoutSpaces(separateArtist) : "";
            }
            if (expected.isEmpty()) continue;

            for (String artistName : artistNames(artistCredit(result))) {
                String candidate = withoutSpaces(artistName);
                if (expected.equals(candidate)) return result;
                if (allowSpellingChange && closeMatch == null && oneEditApart(expected, candidate)) {
                    closeMatch = result;
                }
            }
        }
        if (closeMatch != null) return closeMatch;

        List<String> requested = words((query + " " + separateArtist).trim());
        return requested.size() > 1
                ? findRecordingByWords(results, first, requested, words(title))
                : findRecordingByTitle(results, first, query);
    }

    /**
     * One word is too little to compare similar titles or to switch artists.
     * Only prefer the exact title by the artist of the first result.
     */
    private static SearchResult findRecordingByTitle(List<SearchResult> results, SearchResult first, String title) {
        String credit = artistCredit(first);
        for (SearchResult result : results) {
            if (isPlayableTrack(result) && titleWithoutGuests(result).equals(title)
                    && artistCredit(result).equalsIgnoreCase(credit)) return result;
        }
        return first;
    }

    /**
     * @param matched Words of the request found in the text.
     * @param extra   Words of the text that are not in the request.
     */
    private record WordMatch(Set<String> matched, Set<String> extra) {
    }

    /**
     * Speech recognition can split or join adjacent words. Require a word boundary at both ends
     * so that a short word cannot match part of a longer one.
     */
    private static WordMatch matchWords(List<String> request, String text) {
        List<String> words = words(text);
        Set<String> matched = new HashSet<>();
        Set<String> extra = new HashSet<>(words);
        for (int i = 0; i < request.size(); i++) {
            for (int j = 0; j < words.size(); j++) {
                String left = request.get(i);
                String right = words.get(j);
                int end = i + 1;
                int wordEnd = j + 1;
                while (!left.equals(right)) {
                    if (left.startsWith(right) && wordEnd < words.size()) {
                        right += words.get(wordEnd++);
                    } else if (right.startsWith(left) && end < request.size()) {
                        left += request.get(end++);
                    } else {
                        break;
                    }
                }
                if (left.equals(right)) {
                    matched.addAll(request.subList(i, end));
                    extra.removeAll(words.subList(j, wordEnd));
                }
            }
        }
        return new WordMatch(matched, extra);
    }

    /**
     * Compares the title, ignoring the words of a featured artist that are missing from the request.
     * They can be missing even for the original recording.
     */
    private static WordMatch matchTitle(List<String> request, String title) {
        WordMatch match = matchWords(request, normalize(title));
        var guests = FEATURED_ARTISTS.matcher(title);
        if (guests.find()) match.extra().retainAll(words(normalize(title.substring(0, guests.start()))));
        return match;
    }

    private static int totalLength(Set<String> words) {
        int length = 0;
        for (String word : words) length += word.length();
        return length;
    }

    /**
     * @param score      Matching characters in the title and artist, less the extra words.
     * @param extraWords Words in the title that were not requested.
     * @param release    If this is a single or EP instead of a track.
     */
    private record Candidate(SearchResult result, int score, int extraWords, boolean release) {
        boolean isBetterThan(Candidate other) {
            if (score != other.score) return score > other.score;
            if (extraWords != other.extraWords) return extraWords < other.extraWords;
            // A track plays directly. A single or EP can contain several versions of the song.
            return !release && other.release;
        }
    }

    /**
     * A different recording can have the same title and artist. Compare the remaining words in
     * the request with the title, including any description of the version the user asked for.
     */
    private static SearchResult findRecordingByWords(List<SearchResult> results, SearchResult first,
                                                     List<String> requested, List<String> requestedTitle) {
        // Nothing before the first playable result is compared, so these are set in time for the others.
        Set<String> firstMatched = Collections.emptySet();
        int firstCoverage = 0;
        Candidate best = new Candidate(first, 0, 0, false);
        for (SearchResult result : results) {
            if (!result.isPlayable()) continue;
            boolean video = result.category() == ResultCategory.VIDEOS;
            boolean release = isRelease(result, SINGLE_LABEL) || isRelease(result, EP_LABEL);
            if (!video && !release && result.category() != ResultCategory.SONGS) continue;

            WordMatch match = matchTitle(requested, result.title());
            Set<String> matched = match.matched();
            int extra = match.extra().size();
            Set<String> inTitle = new HashSet<>(matched);
            inTitle.retainAll(requestedTitle);
            if (inTitle.isEmpty()) continue;

            // Video titles often include the artist because the uploader gets the credit.
            // In a song title, the artist's name alongside extra words can describe a cover.
            boolean artistInTitle = !requestedTitle.containsAll(matched);
            if (!video && artistInTitle && extra > 0) continue;
            if (release && (artistInTitle || extra > 0)) continue;

            String credit = artistCredit(result);
            // A title alone gives no reason to switch artists.
            if (result != first && inTitle.containsAll(requested) && (!video || extra == 0)
                    && !credit.equalsIgnoreCase(artistCredit(first))) continue;

            // Only count whole artist names. A tribute act can include the original artist's name.
            for (String name : artistNames(credit)) {
                WordMatch artist = matchWords(requested, name);
                if (artist.extra().isEmpty()) matched.addAll(artist.matched());
            }
            if (matched.size() < 2) continue;

            // A longer title can match more words while losing the requested artist.
            // If the first title has no extra words, keep at least as much of the request.
            int coverage = totalLength(matched);
            if (result == first) {
                firstMatched = matched;
                if (extra == 0) firstCoverage = coverage;
            } else if (coverage < firstCoverage || (extra > 0 && firstMatched.containsAll(matched))) {
                continue;
            }

            // Count matching characters across both fields, with extra weight for the requested title.
            // Unrequested words in the title can indicate a different recording.
            Candidate candidate = new Candidate(result, coverage + totalLength(inTitle) - extra, extra, release);
            if (candidate.isBetterThan(best)) best = candidate;
        }
        return best.result();
    }

    /**
     * A public playlist can have the same name as the artist's radio station.
     */
    @Nullable
    private String findArtistRadioMediaId(List<SearchResult> results) {
        if (!hasOnlyQuery()) return null;
        for (SearchResult result : results) {
            if (result.category() != ResultCategory.ARTISTS || !matchesText(result.title() + " radio")) continue;
            String radioId = result.artistRadioMediaId();
            if (radioId != null) return radioId;
        }
        return null;
    }

    @Nullable
    private static SearchResult findSupermix(List<SearchResult> results) {
        for (SearchResult result : results) {
            if (result.title().equalsIgnoreCase("My Supermix") && result.isMix() && result.isPlayable()) return result;
        }
        return null;
    }

    private boolean matchesPlaylistTitle(String title) {
        // "Playlist" can be part of the saved name.
        return matchesText(title) || (!hasNameFromExtras && matchesMediaType(title, "playlist"));
    }

    private boolean matchesRequest(SearchResult result) {
        if (requestedCategory != null && requestedCategory != result.category()) return false;
        String mediaType = switch (result.category()) {
            case SONGS -> "song";
            case ALBUMS -> "album";
            case ARTISTS -> "artist";
            case PLAYLISTS -> "playlist";
            case PODCASTS -> "podcast";
            case EPISODES -> "episode";
            default -> "";
        };
        if (mediaType.isEmpty()) return false;

        String title = result.title();
        String subtitle = result.subtitle();
        if (matchesTitle(result, mediaType, title, subtitle)) return true;
        if (result.category() != ResultCategory.SONGS) return false;

        // Guests omitted from the request can appear as "(feat. A and B)" and "Artist, A & B".
        var featuredCredit = FEATURED_ARTISTS.matcher(title);
        if (!featuredCredit.find()) return false;
        String featuredArtists = featuredCredit.group(1).replace(" and ", " & ");
        String guestCreditPattern = "(?:, | & )" + Pattern.quote(featuredArtists) + "(?= • |$)";
        return matchesTitle(result, mediaType, title.substring(0, featuredCredit.start()),
                subtitle.replaceAll(guestCreditPattern, ""));
    }

    private boolean matchesTitle(SearchResult result, String mediaType, String title, String subtitle) {
        int remainingLength = text.length() - title.length();
        if (remainingLength < 0) return false;
        if (hasNameFromExtras && !matchesText(title)) return false;

        // The subtitle lists the type, artist and duration. Check the artist to avoid covers.
        String[] details = subtitle.split(" • ");
        boolean artistIsTitle = result.category() == ResultCategory.ARTISTS && artist.equalsIgnoreCase(title);
        if (!artistIsTitle && !matchesDetail(artist, details)) return false;
        if (!matchesDetail(album, details)) return false;
        if (hasNameFromExtras) return true;
        if (matchesMediaType(title, mediaType)) return true;

        // Without a type or artist, a title alone cannot distinguish a song from a playlist.
        boolean song = result.category() == ResultCategory.SONGS;
        if ((requestedCategory != null || (song && !artist.isEmpty())) && matchesText(title)) return true;
        for (String entry : details) {
            String detail = entry.trim();
            if (detail.isEmpty() || detail.length() >= remainingLength) continue;

            // Gemini sometimes drops "by" from "[song] by [artist]".
            String withoutBy = title + " " + detail;
            String withBy = title + " by " + detail;
            if ((song || requestedCategory != null) && (matchesText(withoutBy) || matchesText(withBy))) return true;
            if (matchesMediaType(withoutBy, mediaType) || matchesMediaType(withBy, mediaType)) return true;
        }
        return false;
    }

    private static boolean matchesDetail(String requested, String[] details) {
        if (requested.isEmpty()) return true;
        for (String detail : details) {
            if (requested.equalsIgnoreCase(detail.trim())) return true;
        }
        return false;
    }

    private boolean matchesMediaType(String candidate, String mediaType) {
        return matchesText(mediaType + " " + candidate)
                || matchesText("the " + mediaType + " " + candidate)
                || matchesText(candidate + " " + mediaType);
    }

    private boolean matchesText(String candidate) {
        // The Google app can leave "on Morphe Music" at the end of the query.
        if (hasNameFromExtras || text.length() == candidate.length()) return text.equalsIgnoreCase(candidate);
        return text.regionMatches(true, 0, candidate, 0, candidate.length())
                && SPOKEN_MORPHE_SUFFIX.matcher(text).region(candidate.length(), text.length()).matches();
    }
}
