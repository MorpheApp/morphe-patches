/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches.soundproof.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ArtistWhitelistTest {

    private static final ArtistRecord DAFT_PUNK = new ArtistRecord("daft-punk", "Daft Punk", 1, 0, true);
    private static final VoteTarget TEN_MM = new VoteTarget("10mm", "10mm");

    @Test public void matchesNamesLikeTheDatabaseIds() {
        ArtistWhitelist whitelist = ArtistWhitelist.parse("  daft   PUNK - Topic \n");
        assertTrue(whitelist.contains(DAFT_PUNK));
        assertTrue(whitelist.contains(new VoteTarget("daft-punk", "Daft Punk")));
        assertFalse(whitelist.contains(TEN_MM));
    }

    @Test public void ignoresBlankLines() {
        assertFalse(ArtistWhitelist.parse("").contains(DAFT_PUNK));
        assertFalse(ArtistWhitelist.parse("\n  \n\n").contains(DAFT_PUNK));
        assertTrue(ArtistWhitelist.parse("\n10mm\n\nDaft Punk\n").contains(DAFT_PUNK));
    }

    @Test public void matchesArtistWhoseIdIsNotTheNormalizedName() {
        ArtistRecord artist = new ArtistRecord("tony------diffraction-beatz", "tony      diffraction beatz", 0, 2, false);
        assertTrue(ArtistWhitelist.parse("Tony Diffraction Beatz").contains(artist));
        assertTrue(ArtistWhitelist.parse("tony------diffraction-beatz").contains(artist));
    }

    @Test public void addsTheArtistAsTheLastLine() {
        assertEquals("10mm", ArtistWhitelist.add("", TEN_MM));
        assertEquals("Daft Punk\n10mm", ArtistWhitelist.add("Daft Punk", TEN_MM));
        assertEquals("Daft Punk\n10mm", ArtistWhitelist.add("Daft Punk\n\n", TEN_MM));
    }

    @Test public void addingAnArtistTwiceKeepsOneLine() {
        assertEquals("Daft Punk\n10mm", ArtistWhitelist.add("10MM - Topic\nDaft Punk", TEN_MM));
    }

    @Test public void addedArtistIsContained() {
        assertTrue(ArtistWhitelist.parse(ArtistWhitelist.add("Daft Punk", TEN_MM)).contains(TEN_MM));
    }

    @Test public void removesEveryLineNamingTheArtistAndKeepsTheOthersAsWritten() {
        String whitelist = "  Daft Punk \n10mm\n\n10MM - Topic\nHoney";
        String removed = ArtistWhitelist.remove(whitelist, TEN_MM);
        assertEquals("  Daft Punk \nHoney", removed);
        assertFalse(ArtistWhitelist.parse(removed).contains(TEN_MM));
    }

    @Test public void removesArtistWhoseIdIsNotTheNormalizedName() {
        VoteTarget target = new VoteTarget("tony------diffraction-beatz", "tony      diffraction beatz");
        assertEquals("10mm", ArtistWhitelist.remove("Tony Diffraction Beatz\n10mm", target));
    }

    @Test public void removingAnArtistThatIsNotWhitelistedKeepsTheOthers() {
        assertEquals("Daft Punk", ArtistWhitelist.remove("Daft Punk", TEN_MM));
        assertEquals("", ArtistWhitelist.remove("", TEN_MM));
    }
}
