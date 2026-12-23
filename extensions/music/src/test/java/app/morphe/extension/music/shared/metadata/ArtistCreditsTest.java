/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.shared.metadata;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.List;

public class ArtistCreditsTest {

    @Test public void singleArtistIsKeptAsIs() {
        assertEquals(List.of("Daft Punk"), ArtistCredits.split("Daft Punk"));
    }

    @Test public void splitsOnCommasAndAmpersands() {
        assertEquals(List.of("A", "B", "C"), ArtistCredits.split("A, B & C"));
        assertEquals(List.of("A", "B"), ArtistCredits.split("A&B"));
    }

    @Test public void splitsOnFeaturingKeywordsIgnoringCase() {
        assertEquals(List.of("A", "B"), ArtistCredits.split("A feat. B"));
        assertEquals(List.of("A", "B"), ArtistCredits.split("A FT B"));
        assertEquals(List.of("A", "B"), ArtistCredits.split("A featuring B"));
        assertEquals(List.of("A", "B"), ArtistCredits.split("A x B"));
        assertEquals(List.of("A", "B"), ArtistCredits.split("A × B"));
        assertEquals(List.of("A", "B"), ArtistCredits.split("A vs. B"));
    }

    @Test public void keywordsInsideAWordAreNotSeparators() {
        assertEquals(List.of("Xenia"), ArtistCredits.split("Xenia"));
        assertEquals(List.of("Maxx Feather"), ArtistCredits.split("Maxx Feather"));
    }

    @Test public void bandNamesWithPlusOrAndAreNotSplit() {
        assertEquals(List.of("Florence + the Machine"), ArtistCredits.split("Florence + the Machine"));
        assertEquals(List.of("Simon and Garfunkel"), ArtistCredits.split("Simon and Garfunkel"));
    }

    @Test public void blankPartsAreDropped() {
        assertEquals(List.of("A", "B"), ArtistCredits.split(" , A,, B , "));
        assertEquals(List.of("A", "B"), ArtistCredits.splitForLyrics("A & & B"));
        assertEquals(List.of("a", "b"), ArtistCredits.splitForCatalog(" & A, !, B", ArtistCreditsTest::normalize));
    }

    @Test public void catalogSplitsOnWithAndNormalizesNames() {
        assertEquals(List.of("luis fonsi", "daddy yankee", "justin bieber"),
                ArtistCredits.splitForCatalog("Luis Fonsi & Daddy Yankee with Justin Bieber", ArtistCreditsTest::normalize));
    }

    @Test public void lyricsSplitOnSeparatorsWithoutSpaces() {
        assertEquals(List.of("A", "B", "C", "D"), ArtistCredits.splitForLyrics("A 和 B/C×D"));
    }

    @Test public void firstForLyricsIsTheTextBeforeTheEarliestSeparator() {
        assertEquals("A", ArtistCredits.firstForLyrics("A, B & C"));
        assertEquals("A", ArtistCredits.firstForLyrics("A feat. B, C"));
        assertEquals("AC", ArtistCredits.firstForLyrics("AC/DC"));
        assertEquals("Daft Punk", ArtistCredits.firstForLyrics("Daft Punk"));
        assertEquals("/A", ArtistCredits.firstForLyrics("/A"));
    }

    private static String normalize(String name) {
        return MetadataRules.normalizeForCatalog(name, true);
    }
}
