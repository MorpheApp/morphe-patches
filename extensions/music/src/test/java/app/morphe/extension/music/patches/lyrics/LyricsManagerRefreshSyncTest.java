/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7173
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.util.List;

import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;

/** Refresh must not drop word highlighting, nor remember a downgraded lyric over a word-synced one. */
public class LyricsManagerRefreshSyncTest {

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
    }

    private static Lyrics wordSynced(String provider) {
        return new Lyrics(List.of(LyricsFixtures.wordTimedLine(0, 2000, "Look up")),
                provider, true, null, null, null, null, null, "ttml", null);
    }

    private static Lyrics lineSynced(String provider) {
        return new Lyrics(List.of(new LyricsLine(1000, 2000, "Look up", List.of())),
                provider, true, null, null, null, null, null, "lrc", null);
    }

    private static Lyrics plain(String provider) {
        return new Lyrics(List.of(new LyricsLine(0, "Look up")),
                provider, false, null, null, null, null, null, "lrc", null);
    }

    @Test
    public void refreshDoesNotDowngradeWordSyncedLyrics() {
        Lyrics shown = wordSynced("Apple");
        assertFalse(LyricsManager.shouldPublishRefreshedCandidate(lineSynced("LRCLIB"), shown, true));
        assertFalse(LyricsManager.shouldPublishRefreshedCandidate(plain("LRCLIB"), shown, true));
    }

    @Test
    public void refreshStillPublishesWordSyncedCandidates() {
        assertTrue(LyricsManager.shouldPublishRefreshedCandidate(
                wordSynced("bLyrics"), wordSynced("Apple"), true));
    }

    @Test
    public void refreshPublishesAnythingWhenWordSyncIsOffOrNotShown() {
        assertTrue(LyricsManager.shouldPublishRefreshedCandidate(
                lineSynced("LRCLIB"), wordSynced("Apple"), false));
        assertTrue(LyricsManager.shouldPublishRefreshedCandidate(
                lineSynced("LRCLIB"), lineSynced("Apple"), true));
        assertTrue(LyricsManager.shouldPublishRefreshedCandidate(
                lineSynced("LRCLIB"), null, true));
        assertTrue(LyricsManager.shouldPublishRefreshedCandidate(
                null, wordSynced("Apple"), true));
    }

    @Test
    public void rememberedLineSyncedLyricIsStaleWhileWordSyncIsOn() {
        assertTrue(LyricsManager.isStaleLineSyncedPreference(lineSynced("LRCLIB"), null, true));
        assertTrue(LyricsManager.isStaleLineSyncedPreference(plain("LRCLIB"), null, true));
    }

    @Test
    public void customSearchLyricIsNeverStale() {
        assertFalse(LyricsManager.isStaleLineSyncedPreference(lineSynced("LRCLIB"), "custom", true));
    }

    @Test
    public void wordSyncedOrWordSyncOffLyricIsNeverStale() {
        assertFalse(LyricsManager.isStaleLineSyncedPreference(wordSynced("Apple"), null, true));
        assertFalse(LyricsManager.isStaleLineSyncedPreference(lineSynced("LRCLIB"), null, false));
        assertFalse(LyricsManager.isStaleLineSyncedPreference(null, null, true));
    }

    @Test
    public void lineSyncedLyricDoesNotOverwriteAWordSyncedPreference() {
        assertFalse(LyricsManager.shouldRememberPreference(
                lineSynced("LRCLIB"), wordSynced("Apple"), true));
    }

    @Test
    public void otherPreferenceWritesAreKept() {
        assertTrue(LyricsManager.shouldRememberPreference(
                wordSynced("bLyrics"), wordSynced("Apple"), true));
        assertTrue(LyricsManager.shouldRememberPreference(
                lineSynced("LRCLIB"), lineSynced("Apple"), true));
        assertTrue(LyricsManager.shouldRememberPreference(
                lineSynced("LRCLIB"), null, true));
        assertTrue(LyricsManager.shouldRememberPreference(
                lineSynced("LRCLIB"), wordSynced("Apple"), false));
        assertTrue(LyricsManager.shouldRememberPreference(
                null, wordSynced("Apple"), true));
    }
}
