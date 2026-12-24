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
     * Prefer the first direct match. For a song or an untyped request, keep the first playable
     * result as a fallback while checking other recordings and saved playlists.
     */
    void resolveMediaId(List<SearchResult> results, CompletableFuture<String> mediaIdFuture) {
        // Gemini transcribes "supermix" as one or two words.
        if (matchesPlaylistAlias("supermix", "super mix", "my supermix", "my super mix")) {
            mediaIdFuture.complete(findSupermixMediaId(results));
            return;
        }

        boolean searchLibrary = requestedCategory == ResultCategory.PLAYLISTS;
        String bestMediaId = null;
        for (SearchResult result : results) {
            // A public playlist can have the same name as the artist's radio station.
            if (hasOnlyQuery() && result.category() == ResultCategory.ARTISTS
                    && matchesText(result.title() + " radio")) {
                String radioId = result.artistRadioMediaId();
                if (radioId != null) {
                    mediaIdFuture.complete(radioId);
                    return;
                }
            }

            if (!matchesRequest(result)) continue;
            bestMediaId = result.mediaId();
            if (bestMediaId == null) continue;
            searchLibrary = result.category() == ResultCategory.PLAYLISTS;
            break;
        }

        // A video may be the only playable copy of a song.
        if (bestMediaId == null && (requestedCategory == null || requestedCategory == ResultCategory.SONGS)) {
            // A query without a media type or artist can also be the name of a saved playlist.
            searchLibrary = hasOnlyQuery();
            for (SearchResult result : results) {
                bestMediaId = result.mediaId();
                if (bestMediaId == null) continue;
                if (hasOnlyQuery() && result.topResult() && matchesText(result.title())) {
                    searchLibrary = false;
                } else if (result.category() == ResultCategory.SONGS
                        || result.category() == ResultCategory.VIDEOS || result.category() == ResultCategory.EPISODES
                        || isRelease(result, "album_label")) {
                    // Song subtitles can omit the album even when Gemini supplied it.
                    bestMediaId = findRecordingMediaId(results, result, bestMediaId);
                }
                break;
            }
        }

        if (!searchLibrary) {
            mediaIdFuture.complete(bestMediaId);
            return;
        }

        // Private playlists can be missing from search. Keep the catalog result if the library has no match.
        findLibraryPlaylist(this::matchesPlaylistTitle, mediaIdFuture, bestMediaId);
    }

    /**
     * Albums, singles and EPs share a result category. The subtitle uses the phone's language.
     */
    private static boolean isRelease(SearchResult result, String label) {
        return result.category() == ResultCategory.ALBUMS
                && result.subtitle().startsWith(ResourceUtils.getString(label) + " • ");
    }

    private static String normalize(String value) {
        // Unicode decomposition can turn styled letters into uppercase Latin characters.
        return MetadataRules.normalizeForCatalog(value, false).toLowerCase(Locale.ROOT);
    }

    private static String artistCredit(SearchResult result) {
        // Some rows omit the media type, leaving the artist followed by the duration.
        String[] details = result.subtitle().split(" • ", 3);
        return details.length == 1 || DURATION.matcher(details[1]).matches() ? details[0] : details[1];
    }

    private static List<String> artistNames(String credit) {
        List<String> names = ArtistCredits.split(credit);
        if (names.size() > 1) names.add(0, credit);
        names.replaceAll(GeminiSearch::normalize);
        return names;
    }

    /**
     * Gemini can send the title and artist in either order. Use the artist entries on this page
     * to identify the title when the request has no separate artist field.
     */
    private static String requestedTitle(String query, List<SearchResult> results) {
        String padded = " " + query + " ";
        for (SearchResult result : results) {
            if (result.category() != ResultCategory.ARTISTS) continue;
            String name = normalize(result.title());
            String credit = " " + name + " ";
            int start = padded.indexOf(credit);
            if (start >= 0 && !name.isEmpty() && !name.equals(query)) {
                return (padded.substring(0, start) + " " + padded.substring(start + credit.length())).trim();
            }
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
     * Only compare artist spellings when the entire title matches. Spaces and punctuation can
     * differ between a transcript and the name on the recording.
     */
    private String artistFromQuery(String query, String title) {
        String name = normalize(FEATURED_ARTISTS.matcher(title).replaceFirst("")).replace(" ", "");
        if (name.isEmpty()) return "";
        if (!artist.isEmpty()) {
            return name.equals(query.replace(" ", "")) ? normalize(artist).replace(" ", "") : "";
        }

        // The title and artist must still meet at a word boundary.
        for (int i = query.indexOf(' '); i >= 0; i = query.indexOf(' ', i + 1)) {
            String before = query.substring(0, i).replace(" ", "");
            String after = query.substring(i + 1);
            if (name.equals(before)) {
                if (after.startsWith("by ")) after = after.substring("by ".length());
                return after.replace(" ", "");
            }
            if (name.equals(after.replace(" ", ""))) return before;
        }
        return "";
    }

    private String findRecordingMediaId(List<SearchResult> results, SearchResult first, String fallback) {
        String query = normalize(hasNameFromExtras ? text : SPOKEN_MORPHE_SUFFIX.matcher(text).replaceFirst(""));
        String title = artist.isEmpty() ? requestedTitle(query, results) : query;
        // If the artist is already known, a similar spelling can belong to a different artist.
        boolean allowSpellingChange = artist.isEmpty() && title.equals(query);
        String closeMatch = null;
        for (SearchResult result : results) {
            if (result.category() != ResultCategory.SONGS && result.category() != ResultCategory.VIDEOS) continue;
            String expected = artistFromQuery(query, result.title());
            if (expected.isEmpty()) continue;
            for (String name : artistNames(artistCredit(result))) {
                String credit = name.replace(" ", "");
                if (expected.equals(credit)) {
                    String mediaId = result == first ? fallback : result.mediaId();
                    if (mediaId != null) return mediaId;
                } else if (allowSpellingChange && closeMatch == null && oneEditApart(expected, credit)) {
                    closeMatch = result == first ? fallback : result.mediaId();
                }
            }
        }
        if (closeMatch != null) return closeMatch;
        String request = (query + " " + normalize(artist)).trim();
        return findRecordingByWords(results, first, fallback, request, title);
    }

    private record WordMatch(Set<String> matched, Set<String> extra) {
    }

    /**
     * Speech recognition can split or join adjacent words. Require a word boundary at both ends
     * so that a short word cannot match part of a longer one.
     */
    private static WordMatch matchWords(List<String> request, String text) {
        List<String> words = Arrays.asList(text.split(" "));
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

    private static int matchedLength(Set<String> words) {
        int length = 0;
        for (String word : words) length += word.length();
        return length;
    }

    /**
     * A different recording can have the same title and artist. Compare the remaining words in
     * the request with the title, including any description of the version the user asked for.
     */
    private static String findRecordingByWords(List<SearchResult> results, SearchResult first, String fallback,
                                               String request, String title) {
        List<String> requested = Arrays.asList(request.split(" "));
        if (requested.size() < 2) return fallback;
        List<String> titleWords = Arrays.asList(title.split(" "));
        Set<String> firstMatch = Collections.emptySet();
        int firstCoverage = 0;
        String bestMediaId = fallback;
        boolean bestIsRelease = false;
        int bestScore = 0;
        int fewestExtra = 0;
        for (SearchResult result : results) {
            boolean video = result.category() == ResultCategory.VIDEOS;
            // An album starts at track one, which can be unrelated to the requested song.
            boolean release = isRelease(result, "single_label") || isRelease(result, "ep_label");
            if (!video && !release && result.category() != ResultCategory.SONGS) continue;
            WordMatch match = matchWords(requested, normalize(result.title()));
            Set<String> inTitle = new HashSet<>(match.matched());
            inTitle.retainAll(titleWords);
            if (inTitle.isEmpty()) continue;

            // A featured artist can be absent from the request even for the original recording.
            var guests = FEATURED_ARTISTS.matcher(result.title());
            if (guests.find()) {
                String mainTitle = normalize(result.title().substring(0, guests.start()));
                match.extra().retainAll(Arrays.asList(mainTitle.split(" ")));
            }
            int extra = match.extra().size();

            // Video titles often include the artist because the uploader gets the credit.
            // In a song title, the artist's name alongside extra words can describe a cover.
            boolean artistInTitle = !titleWords.containsAll(match.matched());
            if (!video && artistInTitle && extra > 0) continue;
            if (release && (artistInTitle || extra > 0)) continue;

            String credit = artistCredit(result);
            // A title alone gives no reason to switch artists.
            if (result != first && inTitle.containsAll(requested) && (!video || extra == 0)
                    && !credit.equalsIgnoreCase(artistCredit(first))) continue;

            // Only count whole artist names. A tribute act can include the original artist's name.
            Set<String> matched = match.matched();
            for (String name : artistNames(credit)) {
                WordMatch artist = matchWords(requested, name);
                if (artist.extra().isEmpty()) matched.addAll(artist.matched());
            }
            if (matched.size() < 2) continue;

            // A longer title can match more words while losing the requested artist.
            // If the first title has no extra words, keep at least as much of the request.
            int coverage = matchedLength(matched);
            if (result == first) {
                firstMatch = matched;
                if (extra == 0) firstCoverage = coverage;
            } else if (coverage < firstCoverage || (extra > 0 && firstMatch.containsAll(matched))) {
                continue;
            }

            // Count matching characters across both fields, with extra weight for the requested title.
            // Unrequested words in the title can indicate a different recording.
            int score = coverage + matchedLength(inTitle) - extra;
            if (score < bestScore || (score == bestScore && extra > fewestExtra)) continue;
            // A track plays directly. A single or EP can contain several versions of the song.
            if (score == bestScore && extra == fewestExtra && (!bestIsRelease || release)) continue;
            String mediaId = result == first ? fallback : result.mediaId();
            if (mediaId == null) continue;
            bestScore = score;
            fewestExtra = extra;
            bestIsRelease = release;
            bestMediaId = mediaId;
        }
        return bestMediaId;
    }

    @Nullable
    private static String findSupermixMediaId(List<SearchResult> results) {
        for (SearchResult result : results) {
            if (!result.title().equalsIgnoreCase("My Supermix") || !result.isMix()) continue;
            String mediaId = result.mediaId();
            if (mediaId != null) return mediaId;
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
