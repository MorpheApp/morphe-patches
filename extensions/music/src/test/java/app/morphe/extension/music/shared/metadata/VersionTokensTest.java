/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6868
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.shared.metadata;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Set;

public class VersionTokensTest {

    @Test public void otherWordsAreIgnored() {
        assertTrue(VersionTokens.sameVersion("Song", "Song (Official Video)", Set.of()));
        assertTrue(VersionTokens.sameVersion("Song", "Song (Delivered)", Set.of()));
    }

    @Test public void versionWordsMustMatchInAnyOrder() {
        assertFalse(VersionTokens.sameVersion("Song", "Song (Live)", Set.of()));
        assertFalse(VersionTokens.sameVersion("Song (Remix)", "Song (Live)", Set.of()));
        assertTrue(VersionTokens.sameVersion("Song (Live) [Acoustic]", "Song - ACOUSTIC live", Set.of()));
        assertTrue(VersionTokens.sameVersion("Song - Sped Up", "Song (sped-up)", Set.of()));
    }

    @Test public void additionalWordsAreOnlyUsedByTheCaller() {
        assertTrue(VersionTokens.sameVersion("Song", "Song (Remastered 2011)", Set.of("edit")));
        assertFalse(VersionTokens.sameVersion("Song", "Song (Remastered 2011)", Set.of("remastered")));
    }
}
