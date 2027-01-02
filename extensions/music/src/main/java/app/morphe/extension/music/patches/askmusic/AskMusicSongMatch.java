/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7079
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.askmusic;

import androidx.annotation.Nullable;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import app.morphe.extension.music.patches.askmusic.AskMusicData.Track;
import app.morphe.extension.music.shared.metadata.ArtistCredits;
import app.morphe.extension.music.shared.metadata.MetadataRules;

/**
 * Finds the song the AI named in the results of a search, as the top result can be another song.
 */
final class AskMusicSongMatch {

    /**
     * Words of mixes, karaoke versions and tributes, which are only a match if the AI named one.
     */
    private static final String[] OTHER_VERSION_TERMS = {
            "mashup", "nonstop", "non-stop", "jukebox", "1 hour", "compilation", "best of", "all songs", "medley",
            "karaoke", "tribute", "made famous", "originally performed", "in the style of"
    };

    /** Shorter names without spaces are in too many others, such as "Sia" in "Asian". */
    private static final int MIN_LENGTH_WITHOUT_SPACES = 4;

    private static final Pattern APOSTROPHE = Pattern.compile("['’`]");
    /** Letters of stylized names, such as "P!nk" and "A$AP Rocky". */
    private static final Pattern EXCLAMATION_MARK_AS_I = Pattern.compile("(?<=\\p{L})!(?=\\p{L})");
    /** What is added to a title, such as "(feat. Artist)" and "- Remastered". */
    private static final Pattern TITLE_SUFFIX = Pattern.compile("\\s+-\\s.*");

    private AskMusicSongMatch() {
    }

    /**
     * @param results Search results, the best first.
     * @return The result with the title and artist of the song, or null if there is none.
     */
    @Nullable
    static Track find(Track song, List<Track> results) {
        String title = normalize(song.title());
        for (Track result : results) {
            if (!title.isEmpty() && title.equals(normalize(result.title()))
                    && isSameVersionAndArtist(song, result)) {
                return result;
            }
        }
        for (Track result : results) {
            if (isInTitle(song.title(), result.title()) && isSameVersionAndArtist(song, result)) return result;
        }

        // The AI can write a title in Latin letters that YouTube Music has in the letters of its language,
        // or the other way around. Only the search can tell these are the same, so its top result is used.
        if (results.isEmpty()) return null;
        Track top = results.get(0);
        return isOtherScript(song.title(), top.title()) && isSameVersionAndArtist(song, top) ? top : null;
    }

    /**
     * @return Text that is the same for each spelling of a song, to find songs that are listed twice.
     */
    static String key(Track song) {
        List<String> artists = ArtistCredits.splitForCatalog(song.artist(), AskMusicSongMatch::normalize);
        return normalize(song.title()) + '|' + (artists.isEmpty() ? "" : artists.get(0));
    }

    /**
     * @return If the result has the words of the title, such as with an added "(From the movie)".
     */
    private static boolean isInTitle(String title, String resultTitle) {
        String words = normalize(TITLE_SUFFIX.matcher(MetadataRules.removeBracketedText(title)).replaceAll(""));
        if (words.isEmpty()) words = normalize(title);
        return !words.isEmpty() && (' ' + normalize(resultTitle) + ' ').contains(' ' + words + ' ');
    }

    private static boolean isSameVersionAndArtist(Track song, Track result) {
        String title = song.title().toLowerCase(Locale.ROOT);
        String names = (result.artist() + ' ' + result.title()).toLowerCase(Locale.ROOT);
        for (String term : OTHER_VERSION_TERMS) {
            if (names.contains(term) && !title.contains(term)) return false;
        }

        List<String> artists = ArtistCredits.splitForCatalog(song.artist(), AskMusicSongMatch::normalize);
        if (artists.isEmpty()) return true;

        // The title can also have the artist, such as "(feat. Artist)" or in the title of a music video.
        String resultNames = normalize(names);
        Set<String> words = new HashSet<>(Arrays.asList(resultNames.split(" ")));
        words.add("the");
        String withoutSpaces = resultNames.replace(" ", "");
        for (String artist : artists) {
            if (words.containsAll(Arrays.asList(artist.split(" ")))) return true;
            String name = artist.replace(" ", "");
            if (name.length() >= MIN_LENGTH_WITHOUT_SPACES && withoutSpaces.contains(name)) return true;
        }
        return isOtherScript(song.artist(), result.artist());
    }

    private static boolean isOtherScript(String text1, String text2) {
        return hasNotLatinLetter(text1) != hasNotLatinLetter(text2);
    }

    private static boolean hasNotLatinLetter(String text) {
        return text.codePoints().filter(Character::isLetter).mapToObj(Character.UnicodeScript::of)
                .anyMatch(script -> script != Character.UnicodeScript.LATIN && script != Character.UnicodeScript.COMMON);
    }

    /**
     * @return The text in lowercase letters and digits without accents, or an empty string if it has none.
     */
    private static String normalize(String text) {
        String letters = APOSTROPHE.matcher(text).replaceAll("").replace('$', 's');
        return MetadataRules.normalizeForCatalog(EXCLAMATION_MARK_AS_I.matcher(letters).replaceAll("i"), false);
    }
}
