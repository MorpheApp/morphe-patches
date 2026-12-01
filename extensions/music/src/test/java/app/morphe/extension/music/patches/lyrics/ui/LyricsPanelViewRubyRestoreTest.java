/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp_morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.Word;

/**
 /** Regression: ruby lost on only/dual exit must survive the stash merge back onto live lyrics. */
public class LyricsPanelViewRubyRestoreTest {

    private static LyricsLine line(String text, String ruby, String part) {
        Word word = new Word(0, 1000, text, null, false, ruby);
        return new LyricsLine(0, 1000, text, List.of(word), null, false, false, part);
    }

    private static Lyrics lyrics(LyricsLine... lines) {
        return new Lyrics(List.of(lines), "Test", true,
                null, null, null, null, null, "ttml", null);
    }

    @Test
    public void copySectionLabelsKeepsStashedRubyAndAdoptsCurrentParts() {
        // Stash carries the readings; live lyrics dropped ruby but gained a newer section label.
        Lyrics stashed = lyrics(
                line("長", "zhǎng", "Verse 1"),
                line("没", "mò", "Chorus"));
        Lyrics current = lyrics(
                line("長", null, "Verse 1"),
                line("没", null, "Hook"));

        Lyrics merged = LyricsPanelView.copySectionLabels(stashed, current);

        assertEquals("zhǎng", merged.lines().get(0).words().get(0).ruby());
        assertEquals("mò", merged.lines().get(1).words().get(0).ruby());
        assertEquals("Hook", merged.lines().get(1).songPart());
        assertEquals("Verse 1", merged.lines().get(0).songPart());
    }

    @Test
    public void copySectionLabelsReturnsTargetWhenPartsAlreadyMatch() {
        Lyrics stashed = lyrics(line("長", "zhǎng", "Verse 1"));
        Lyrics current = lyrics(line("長", null, "Verse 1"));

        Lyrics merged = LyricsPanelView.copySectionLabels(stashed, current);

        assertSame(stashed, merged);
        assertEquals("zhǎng", merged.lines().get(0).words().get(0).ruby());
    }

    @Test
    public void copySectionLabelsHandlesNullSectionSource() {
        Lyrics stashed = lyrics(line("長", "zhǎng", null));

        Lyrics merged = LyricsPanelView.copySectionLabels(stashed, null);

        assertSame(stashed, merged);
        assertEquals("zhǎng", merged.lines().get(0).words().get(0).ruby());
    }

    @Test
    public void copySectionLabelsHandlesMismatchedLineCounts() {
        Lyrics stashed = lyrics(line("a", "a-rom", null), line("b", "b-rom", null));
        Lyrics current = lyrics(line("a", null, null));

        Lyrics merged = LyricsPanelView.copySectionLabels(stashed, current);

        assertSame(stashed, merged);
        assertEquals("a-rom", merged.lines().get(0).words().get(0).ruby());
    }

    @Test
    public void rubyRestoredWhenStashedAndStrippedAfterwards() {
        // Stash ruby, strip the live lyrics as only-mode exit does, then merge back.
        Lyrics stashed = lyrics(line("長", "zhǎng", null));
        Lyrics stripped = lyrics(line("長", null, null));
        assertTrue(stripped.lines().get(0).words().get(0).ruby() == null
                || stripped.lines().get(0).words().get(0).ruby().isEmpty());

        Lyrics merged = LyricsPanelView.copySectionLabels(stashed, stripped);
        assertEquals("zhǎng", merged.lines().get(0).words().get(0).ruby());
    }
}
