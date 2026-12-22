/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6790
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import java.util.List;

import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.Word;

public class LyricsDisplayStateTest {

    @BeforeClass
    public static void setUp() {
        LyricsTestEnv.bootstrap();
    }

    private static Lyrics rubyLyrics() {
        final List<Word> words = List.of(new Word(1000, 2000, "東京", "tokyo", false, "とうきょう"));
        final List<LyricsLine> lines = List.of(new LyricsLine(1000, 2000, "東京", words,
                "v2", true, false, "Verse 1"));
        return new Lyrics(lines, "TestProvider", true, null, null, null, null,
                null, null, "lrc", null, null, null);
    }

    @Test
    public void tracksEveryVisibleAndExportedField() {
        final LyricsDisplayState state = new LyricsDisplayState();
        final Lyrics source = rubyLyrics();
        state.loaded(source, source);
        state.setTranslation(List.of("Tokyo"), true, false, null, source, "en");
        state.setRomanization(List.of(new LyricsLine(0, 0, "Tōkyō", List.of())), false, false,
                null, true, "test", false, "ja");
        state.renderMode("BOTH", true, true, true);

        final LyricsDisplayState.Snapshot snapshot = state.snapshot();
        assertSame(source, snapshot.sourceLyrics());
        assertSame(source, snapshot.displayLyrics());
        assertSame(source, snapshot.exportLyrics());
        assertEquals(List.of("Tokyo"), snapshot.translatedLines());
        assertEquals("Tōkyō", snapshot.romanizedLines().get(0).text());
        assertTrue(snapshot.perWordRomaji());
        assertEquals("Google", snapshot.creditInfo().translator());
        assertEquals("Local:test", snapshot.creditInfo().romanizer());
        assertEquals("BOTH", snapshot.onlyMode());
        assertTrue(snapshot.translationShown());
        assertTrue(snapshot.romanizationShown());
        assertTrue(snapshot.swapTransRoma());
    }

    @Test
    public void hidingRubyKeepsTheCanonicalExportCopy() {
        final LyricsDisplayState state = new LyricsDisplayState();
        final Lyrics source = rubyLyrics();
        state.loaded(source, source);
        state.applyRuby(source, "ja");

        state.hideRuby();
        final LyricsDisplayState.Snapshot snapshot = state.snapshot();
        assertTrue(snapshot.rubyHidden());
        assertNull(snapshot.appliedRubyLanguage());
        assertEquals("東京", snapshot.displayLyrics().lines().get(0).words().get(0).text());
        assertTrue(snapshot.displayLyrics().lines().get(0).words().get(0).ruby() == null
                || snapshot.displayLyrics().lines().get(0).words().get(0).ruby().isEmpty());
        assertEquals("とうきょう", snapshot.exportLyrics().lines().get(0).words().get(0).ruby());
        assertEquals("Verse 1", snapshot.exportLyrics().lines().get(0).songPart());
        assertTrue(snapshot.exportLyrics().lines().get(0).isDuet());
    }

    @Test
    public void clearsEveryDerivedResultOnTrackChange() {
        final LyricsDisplayState state = new LyricsDisplayState();
        final Lyrics source = rubyLyrics();
        state.loaded(source, source);
        state.setTranslation(List.of("Tokyo"), false, false, null, source, "en");
        state.setRomanization(null, false, false, null, false, null, false, "ja");
        state.stashTranslation("sig");

        state.loaded(source, source);
        final LyricsDisplayState.Snapshot snapshot = state.snapshot();
        assertNull(snapshot.translatedLines());
        assertNull(snapshot.romanizedLines());
        assertNull(snapshot.creditInfo());
        assertFalse(state.restoreTranslation(source, "sig"));
    }

    @Test
    public void stashesAndRestoresWithSourceAndSignatureChecks() {
        final LyricsDisplayState state = new LyricsDisplayState();
        final Lyrics source = rubyLyrics();
        state.loaded(source, source);
        state.setTranslation(List.of("Tokyo"), false, false, null, source, "en");
        state.stashTranslation("sig");

        state.clearTranslation();
        assertFalse(state.restoreTranslation(source, "other"));
        assertTrue(state.restoreTranslation(source, "sig"));
        assertEquals(List.of("Tokyo"), state.snapshot().translatedLines());
    }

    @Test
    public void unchangedRenderModeIsNotPublished() {
        final LyricsDisplayState state = new LyricsDisplayState();
        final int[] published = {0};
        final LyricsDisplayState.Listener listener = () -> published[0]++;
        state.addListener(listener);
        state.addListener(listener);

        state.renderMode("BOTH", true, true, false);
        state.renderMode("BOTH", true, true, false);
        assertEquals(1, published[0]);
    }
}
