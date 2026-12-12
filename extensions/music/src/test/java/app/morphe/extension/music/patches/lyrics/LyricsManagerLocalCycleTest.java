/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4709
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
import app.morphe.extension.music.patches.lyrics.requests.LocalLyricsFetcher;
import app.morphe.extension.music.patches.lyrics.storage.ImportedLyricsStore;

public class LyricsManagerLocalCycleTest {

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
    }

    private static Lyrics lyrics(String provider, String text) {
        return new Lyrics(List.of(new LyricsLine(1000, text)), provider, true,
                null, null, null, null, null, "lrc", null);
    }

    @Test
    public void wrapsWhenNothingIsShown() {
        assertTrue(LyricsManager.shouldWrapToLocal(
                null, lyrics(LocalLyricsFetcher.PROVIDER_NAME, "local line")));
    }

    @Test
    public void wrapsFromAProviderResult() {
        assertTrue(LyricsManager.shouldWrapToLocal(
                lyrics("LRCLIB", "provider line"),
                lyrics(LocalLyricsFetcher.PROVIDER_NAME, "local line")));
    }

    @Test
    public void doesNotWrapWhenLocalIsAlreadyShown() {
        Lyrics local = lyrics(LocalLyricsFetcher.PROVIDER_NAME, "local line");
        assertFalse(LyricsManager.shouldWrapToLocal(local, local));
    }

    @Test
    public void doesNotWrapWithoutLocalLyrics() {
        assertFalse(LyricsManager.shouldWrapToLocal(lyrics("LRCLIB", "provider line"), null));
    }

    @Test
    public void doesNotWrapToEmptyLocalLyrics() {
        assertFalse(LyricsManager.shouldWrapToLocal(
                lyrics("LRCLIB", "provider line"), Lyrics.NOT_FOUND));
    }

    @Test
    public void refreshesWhenTheLocalLyricChangedOnDisk() {
        assertTrue(LyricsManager.shouldRefreshLocal(
                lyrics(LocalLyricsFetcher.PROVIDER_NAME, "old local line"),
                lyrics(LocalLyricsFetcher.PROVIDER_NAME, "new local line")));
    }

    @Test
    public void doesNotRefreshWhenTheLocalLyricIsUnchanged() {
        Lyrics local = lyrics(LocalLyricsFetcher.PROVIDER_NAME, "local line");
        assertFalse(LyricsManager.shouldRefreshLocal(local, local));
    }

    @Test
    public void doesNotReplaceAProviderLyricOnRefresh() {
        assertFalse(LyricsManager.shouldRefreshLocal(
                lyrics("LRCLIB", "provider line"),
                lyrics(LocalLyricsFetcher.PROVIDER_NAME, "new local line")));
    }

    @Test
    public void doesNotRefreshWithoutAFreshLocalLyric() {
        Lyrics local = lyrics(LocalLyricsFetcher.PROVIDER_NAME, "local line");
        assertFalse(LyricsManager.shouldRefreshLocal(local, null));
        assertFalse(LyricsManager.shouldRefreshLocal(local, Lyrics.NOT_FOUND));
        assertFalse(LyricsManager.shouldRefreshLocal(null, local));
    }

    @Test
    public void importedLyricsAreRecognisedForQueueFiltering() {
        assertTrue(LyricsManager.isImportedLyrics(
                lyrics(ImportedLyricsStore.PROVIDER_NAME, "imported line")));
        assertFalse(LyricsManager.isImportedLyrics(
                lyrics(LocalLyricsFetcher.PROVIDER_NAME, "local line")));
        assertFalse(LyricsManager.isImportedLyrics(null));
    }
}
