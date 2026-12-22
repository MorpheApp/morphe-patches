/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6868
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared.metadata;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch;
import app.morphe.extension.music.shared.TrackMetadataCleanup;

public class SharedMetadataEquivalenceTest {

    @Test
    public void titleClutterMatchesOriginalRules() {
        assertEquals("Song", TrackMetadataCleanup.removeTitleClutter("Song (Official Video)"));
        assertEquals("Song", TrackMetadataCleanup.removeTitleClutter("Song [Remastered 2011]"));
        assertEquals("Song", TrackMetadataCleanup.removeTitleClutter("Song (Live at Wembley)"));
        assertEquals("Song", TrackMetadataCleanup.removeTitleClutter("Song (Mono)"));
        assertEquals("Song (Remix)", TrackMetadataCleanup.removeTitleClutter("Song (Remix)"));
        assertEquals("Artist", TrackMetadataCleanup.removeArtistClutter("Artist - Topic"));
        assertEquals("Artist", TrackMetadataCleanup.removeArtistClutter("Artist - TOPIC"));
        assertEquals("Album", TrackMetadataCleanup.removeAlbumClutter("Album (2011 Remastered)"));
        assertEquals("A B", TrackMetadataCleanup.normalizeWhitespace("  A   B  "));
    }

    @Test
    public void whitespaceCollapseMatchesOriginal() {
        assertEquals("A B", MetadataRules.collapseWhitespace("  A \t\n  B  "));
        assertEquals("", MetadataRules.collapseWhitespace("   "));
    }

    @Test
    public void bracketedDecorationsAndChannelSuffixesMatchOriginal() {
        assertEquals("Song ", MetadataRules.stripBracketedDecorations("Song [Official MV]"));
        assertEquals("", MetadataRules.stripBracketedDecorations(null));
        assertEquals("Artist", MetadataRules.stripChannelSuffixes("Artist - Topic"));
        assertEquals("Artist - Topic", MetadataRules.stripChannelSuffixes("Artist - Topic VEVO"));
        assertEquals("Artist VEVO 2", MetadataRules.stripChannelSuffixes("Artist VEVO 2"));
    }

    @Test
    public void searchNormalizationMatchesOriginal() {
        String[] inputs = {
                "Blue Moon [Official MV]",
                " Ｂｌｕｅ　Ｍｏｏｎ （ＯＦＦＩＣＩＡＬ ＭＶ） ",
                "Café — REMIX",
                " artist - Topic ",
                "日本語タイトル [MV]"
        };
        for (String input : inputs) {
            assertEquals(EnableAudioVideoSwitchPatch.normalize(input),
                    MetadataRules.normalizeForSearch(input));
        }
        assertEquals("blue moon", MetadataRules.normalizeForSearch("Blue Moon [Official MV]"));
    }

    @Test
    public void catalogNormalizationPreservesAsciiAndUnicodeBehavior() {
        assertEquals("blue moon", MetadataRules.normalizeForCatalog("Blue Moon!", true));
        assertEquals("vesti", MetadataRules.normalizeForCatalog("Vêstí!", true));
        assertEquals("vesti", MetadataRules.normalizeForCatalog("Vêstí!", false));
        assertEquals("", MetadataRules.normalizeForCatalog("Привет!", true));
        assertEquals("привет", MetadataRules.normalizeForCatalog("Привет!", false));
    }

    @Test
    public void lyricsArtistSplittingMatchesOriginal() {
        assertEquals("Artist1", ArtistCredits.firstForLyrics("Artist1, Artist2 & Artist3"));
        assertEquals("Artist1", ArtistCredits.firstForLyrics("Artist1 feat. Artist2"));
        assertEquals("Artist1", ArtistCredits.firstForLyrics("Artist1, Artist2"));
        assertArrayEquals(new String[]{"Artist1", "Artist2", "Artist3"},
                ArtistCredits.splitForLyrics("Artist1 和 Artist2 & Artist3"));
        assertArrayEquals(new String[]{"Artist1", "Artist2"},
                ArtistCredits.splitForLyrics("Artist1 & & Artist2"));
    }

    @Test
    public void commaAndCatalogArtistSplittingMatchesOriginal() {
        assertEquals("Artist1", ArtistCredits.firstCommaSeparated("Artist1, Artist2"));
        List<String> expected = Arrays.asList("luis fonsi", "daddy yankee");
        assertEquals(expected, ArtistCredits.splitForCatalog("Luis Fonsi & Daddy Yankee",
                text -> MetadataRules.normalizeForCatalog(text, true)));
        Set<String> set = ArtistCredits.splitToSet("Luis Fonsi & Daddy Yankee", "[,&]",
                text -> MetadataRules.normalizeForCatalog(text, true));
        assertEquals(new HashSet<>(Arrays.asList("luis fonsi", "daddy yankee")), set);
    }

    @Test
    public void versionWordsMatchOriginalSetAndOrder() {
        assertEquals(new LinkedHashSet<>(Arrays.asList("remastered", "live")),
                VersionTokens.words("Song (Live) [Remastered 2011]"));
        assertEquals(Set.of(), VersionTokens.words("Song (Official Video)"));
        assertEquals(new LinkedHashSet<>(Arrays.asList("sped", "remix")),
                VersionTokens.words("Song - Sped Up Remix"));
    }
}
