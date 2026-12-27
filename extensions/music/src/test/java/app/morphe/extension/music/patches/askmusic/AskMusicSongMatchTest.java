/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7079
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.askmusic;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.music.patches.askmusic.AskMusicData.Track;
import app.morphe.extension.music.patches.askmusic.AskMusicPlaylists.SearchHit;

public class AskMusicSongMatchTest {

    private static final int NONE = -1;

    /**
     * @param results Title and subtitle of each search result, as YouTube Music shows them.
     */
    private static void assertMatch(int expected, String title, String artist, String... results) {
        List<Track> tracks = new ArrayList<>();
        for (int i = 0; i < results.length; i += 2) {
            tracks.add(new SearchHit(String.valueOf(i / 2), results[i], results[i + 1]).toTrack());
        }
        Track match = AskMusicSongMatch.find(new Track(title, artist), tracks);
        assertEquals(title, expected, match == null ? NONE : Integer.parseInt(match.videoId()));
    }

    @Test
    public void artistIsReadFromSubtitle() {
        assertEquals("Queen", new SearchHit("", "", "Queen • Hot Space • 4:09").toTrack().artist());
        assertEquals("Queen", new SearchHit("", "", "Video • Queen • 276M views • 4:14").toTrack().artist());
        assertEquals("", new SearchHit("", "", "").toTrack().artist());
    }

    @Test
    public void exactTitleIsPreferred() {
        assertMatch(1, "The Sound of Silence", "Simon & Garfunkel",
                "The Sound of Silence (Electric Version)", "Simon & Garfunkel • Sounds Of Silence • 3:06",
                "The Sound of Silence", "Simon & Garfunkel • The Singer • 3:05");
        assertMatch(0, "Stay", "Rihanna", "Stay (feat. Mikky Ekko)", "Rihanna • Unapologetic • 4:01");
        assertMatch(0, "Kesariya (From Brahmastra)", "Pritam, Arijit Singh",
                "Kesariya (From \"Brahmastra\")", "Arijit Singh • Kesariya (From \"Brahmastra\") • 4:29");
        assertMatch(0, "Don't Stop Believin' - Remastered", "Journey",
                "Don’t Stop Believin’ (2022 Remaster)", "Journey • Escape (2022 Remaster) • 4:10");
    }

    @Test
    public void otherSongsAndArtistsAreNotUsed() {
        assertMatch(1, "Hello", "Lionel Richie",
                "Hello", "Adele • 25 • 4:56",
                "Hello", "Lionel Richie • Can't Slow Down • 4:07");
        assertMatch(NONE, "Plastic Love", "Mariya Takeuchi",
                "Plastic Love", "Boungoo • Plastic Love • 2:26",
                "Morning Glory", "Mariya Takeuchi • Expressions (RCA Version) • 3:25");
        assertMatch(NONE, "Stay", "", "Stayin' Alive", "Bee Gees • Saturday Night Fever • 4:45");
        assertMatch(NONE, "Chandelier", "Sia", "Chandelier", "Asian Dub • Covers • 3:30");
        assertMatch(NONE, "Love Story 2", "Taylor Swift", "Love Story", "Taylor Swift • Fearless • 3:55");
        assertMatch(NONE, "", "", "Hello", "Adele • 25 • 4:56");
        assertMatch(NONE, "Hello", "Adele");
    }

    @Test
    public void karaokeAndMixesAreOnlyUsedIfNamed() {
        assertMatch(NONE, "Best of You", "Foo Fighters",
                "Best Of You (Made Famous by Foo Fighters)", "The Rock Heroes • Foo Fighters Karaoke • 4:21",
                "Best of You", "The Rock Heroes • A Salute to Foo Fighters • 4:21");
        assertMatch(0, "Pink Medley", "Kurt Hugo Schneider",
                "Pink Medley", "Kurt Hugo Schneider, Macy Kate • The Mashups • 4:04");
        // Only the album is a compilation.
        assertMatch(0, "Ace of Spades", "Motorhead", "Ace of Spades", "Motörhead • The Best of Motörhead • 2:47");
    }

    @Test
    public void spellingOfNamesCanDiffer() {
        assertMatch(0, "Hoppipolla", "Sigur Ros", "Hoppípolla", "Sigur Rós • Takk... • 4:29");
        assertMatch(0, "Thunderstruck", "ACDC", "Thunderstruck", "AC/DC • The Razors Edge • 4:53");
        assertMatch(0, "So What", "Pink", "So What", "P!NK • Funhouse (Expanded Edition) • 3:36");
        assertMatch(0, "Praise the Lord", "ASAP Rocky",
                "Praise The Lord (Da Shine) (feat. Skepta)", "A$AP Rocky • TESTING • 3:26");
        assertMatch(0, "1979", "The Smashing Pumpkins", "1979", "Smashing Pumpkins • Mellon Collie • 4:27");
        assertMatch(0, "Tequila", "Sakamoto Kyu", "Tequila", "Kyu Sakamoto • Tiki Bar Hits • 3:12");
        assertMatch(0, "Under Pressure", "David Bowie", "Under Pressure (feat. David Bowie)", "Queen • Hot Space • 4:09");
    }

    @Test
    public void topResultOfOtherScriptIsUsed() {
        assertMatch(0, "Yoru ni Kakeru", "YOASOBI",
                "夜に駆ける", "YOASOBI • 夜に駆ける • 4:22",
                "群青", "YOASOBI • THE BOOK • 4:09");
        assertMatch(0, "Qing Tian", "Jay Chou", "晴天", "周杰倫 • 葉惠美 • 4:30");
        assertMatch(0, "Группа крови", "Кино", "Gruppa krovi", "Kino • Gruppa krovi • 4:45");
        // The title in the same letters is preferred.
        assertMatch(1, "Idol", "YOASOBI",
                "アイドル", "YOASOBI • アイドル • 3:34",
                "Idol", "YOASOBI • Idol • 3:34");
        assertMatch(NONE, "Yoru ni Kakeru", "YOASOBI", "群青", "Eve • 群青 • 4:09");
        assertMatch(NONE, "Yoru ni Kakeru", "YOASOBI",
                "Racing into the Night", "Sungha Jung • Sungha Jung Cover Compilation 9 • 4:22",
                "夜に駆ける", "YOASOBI • 夜に駆ける • 4:22");
    }

    @Test
    public void sameSongHasSameKey() {
        assertEquals(AskMusicSongMatch.key(new Track("Halo", "Beyoncé")),
                AskMusicSongMatch.key(new Track("HALO", "Beyonce feat. Jay-Z")));
        assertNotEquals(AskMusicSongMatch.key(new Track("Hello", "Adele")),
                AskMusicSongMatch.key(new Track("Hello", "Lionel Richie")));
    }
}
