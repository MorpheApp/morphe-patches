/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6868
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared.metadata;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class MetadataRulesTest {

    @Test public void clutterIsRemoved() {
        assertEquals("Song", MetadataRules.removeTitleClutter("Song (Official Video)"));
        assertEquals("Song", MetadataRules.removeTitleClutter("Song [Remastered 2011]"));
        assertEquals("Song", MetadataRules.removeTitleClutter("Song (Live at Wembley)"));
        assertEquals("Song", MetadataRules.removeTitleClutter("Song (Mono)"));
        assertEquals("Song (Remix)", MetadataRules.removeTitleClutter("Song (Remix)"));
        assertEquals("Artist", MetadataRules.removeArtistClutter("Artist - Topic"));
        assertEquals("Artist", MetadataRules.removeArtistClutter("Artist -TOPIC "));
        assertEquals("Topic - Artist", MetadataRules.removeArtistClutter("Topic - Artist"));
        assertEquals("Album", MetadataRules.removeAlbumClutter("Album (2011 Remastered)"));
    }

    @Test public void whitespaceIsCollapsed() {
        assertEquals("A B", MetadataRules.collapseWhitespace("  A \t\n  B  "));
        assertEquals("", MetadataRules.collapseWhitespace("   "));
    }

    @Test public void bracketedTextAndChannelSuffixesAreRemoved() {
        assertEquals("Song ", MetadataRules.removeBracketedText("Song [Official MV]"));
        assertEquals("", MetadataRules.removeBracketedText(null));
        assertEquals("Artist", MetadataRules.removeChannelSuffixes("Artist - Topic"));
        assertEquals("Artist", MetadataRules.removeChannelSuffixes("ArtistVEVO"));
        assertEquals("Artist - Topic", MetadataRules.removeChannelSuffixes("Artist - Topic VEVO"));
        assertEquals("Artist VEVO 2", MetadataRules.removeChannelSuffixes("Artist VEVO 2"));
    }

    @Test public void searchKeepsAccentsAndEveryScript() {
        assertEquals("blue moon", MetadataRules.normalizeForSearch("Blue Moon [Official MV]"));
        assertEquals("blue moon", MetadataRules.normalizeForSearch(" Ｂｌｕｅ　Ｍｏｏｎ （ＯＦＦＩＣＩＡＬ ＭＶ） "));
        assertEquals("café remix", MetadataRules.normalizeForSearch("Café — REMIX"));
        assertEquals("日本語タイトル", MetadataRules.normalizeForSearch("日本語タイトル [MV]"));
    }

    @Test public void catalogRemovesAccentsAndOptionallyOtherScripts() {
        assertEquals("vesti", MetadataRules.normalizeForCatalog("Vêstí!", true));
        assertEquals("vesti", MetadataRules.normalizeForCatalog("Vêstí!", false));
        assertEquals("", MetadataRules.normalizeForCatalog("Привет!", true));
        assertEquals("привет", MetadataRules.normalizeForCatalog("Привет!", false));
    }
}
