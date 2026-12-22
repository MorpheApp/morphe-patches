/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4592
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.text.SpannableString;

import org.junit.Before;
import org.junit.Test;

import java.util.List;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.Word;
import app.morphe.extension.music.settings.Settings;

public class LyricsViewSupportTest {

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
    }

    @Test
    public void opticalTrailingPaddingCompensatesAdvanceAndBearing() {
        // Equal numeric padding leaves a larger right gap when the measured line advance is
        // wider than the visible ink (trailing letter spacing plus glyph bearings).
        assertEquals(34, LyricsViewSupport.opticalTrailingPadding(37, 40f, 1, 36));
        // Without trailing spacing or bearing the paddings stay equal.
        assertEquals(37, LyricsViewSupport.opticalTrailingPadding(37, 40f, 0, 40));
        // Never produce a negative padding for a label whose advance exceeds the leading inset.
        assertEquals(0, LyricsViewSupport.opticalTrailingPadding(10, 40f, 0, 5));
    }

    @Test
    public void currentTextSizeUsesFullscreenOnlyWhenSeparate() {
        Settings.LYRICS_TEXT_SIZE.save(24);
        Settings.LYRICS_FULLSCREEN_TEXT_SIZE.save(32);
        Settings.LYRICS_TEXT_COLOR_SEPARATE.save(false);
        assertEquals(24, LyricsViewSupport.currentTextSizeSp(true));
        Settings.LYRICS_TEXT_COLOR_SEPARATE.save(true);
        assertEquals(24, LyricsViewSupport.currentTextSizeSp(false));
        assertEquals(32, LyricsViewSupport.currentTextSizeSp(true));
    }

    @Test
    public void readingSpansInheritMainWordGroups() {
        List<WordTiming> main = List.of(
                new WordTiming(0, 3, 0L, 300L, "a", false, null, false, 0),
                new WordTiming(3, 6, 300L, 600L, "b", true, null, false, 1));
        List<WordTiming> reading = List.of(
                new WordTiming(0, 3, 0L, 300L, null, false, null),
                new WordTiming(3, 6, 300L, 600L, null, true, null));
        LyricsSpanBuilder.BuildResult result = new LyricsSpanBuilder.BuildResult(
                new SpannableString("abc\ndef"), null, -1, -1, 4, 7, reading);

        List<WordTiming> only = LyricsViewSupport.wordSpansFor(result, true, main);
        assertEquals(0, only.get(0).wordGroup());
        assertEquals(1, only.get(1).wordGroup());

        // Plain mode keeps the lyric's timings untouched so its highlighting matches normal mode.
        assertEquals(main, LyricsViewSupport.wordSpansFor(result, false, main));
        List<WordTiming> separate = LyricsViewSupport.readingSpansFor(result, false, main);
        assertEquals(2, separate.size());
        assertEquals(4, separate.get(0).start());
        assertEquals(7, separate.get(1).start());
        assertEquals(0, separate.get(0).wordGroup());
        assertEquals(1, separate.get(1).wordGroup());
    }

    @Test
    public void karaokeReadingSpansKeepThaiMainWordGroups() {
        // Thai reading lacks group ids; stepped karaoke inherits them from the lyric.
        List<WordTiming> main = List.of(
                new WordTiming(0, 2, 0L, 100L, null, false, null, false, 0),
                new WordTiming(2, 4, 100L, 200L, null, false, null, false, 1),
                new WordTiming(4, 6, 200L, 300L, null, false, null, false, 2));
        List<WordTiming> reading = List.of(
                new WordTiming(0, 3, 0L, 100L, null, false, null),
                new WordTiming(3, 6, 100L, 200L, null, false, null),
                new WordTiming(6, 9, 200L, 300L, null, true, null));
        LyricsSpanBuilder.BuildResult result = new LyricsSpanBuilder.BuildResult(
                new SpannableString("abc\ndef"), null, -1, -1, 4, 13, reading);

        List<WordTiming> only = LyricsViewSupport.wordSpansFor(result, true, main);
        assertEquals(3, only.size());
        assertEquals(0, only.get(0).wordGroup());
        assertEquals(1, only.get(1).wordGroup());
        assertEquals(2, only.get(2).wordGroup());

        List<WordTiming> separate = LyricsViewSupport.readingSpansFor(result, false, main);
        assertEquals(3, separate.size());
        assertEquals(4, separate.get(0).start());
        assertEquals(13, separate.get(2).end());
        assertEquals(0, separate.get(0).wordGroup());
        assertEquals(1, separate.get(1).wordGroup());
        assertEquals(2, separate.get(2).wordGroup());
    }

    @Test
    public void spotlightAlphaAtZero() {
        assertEquals(0.35f, LyricsViewSupport.spotlightAlpha(0), 0.001f);
    }

    @Test
    public void spotlightAlphaAtOne() {
        assertEquals(0.28f, LyricsViewSupport.spotlightAlpha(1), 0.001f);
    }

    @Test
    public void spotlightAlphaAtTwo() {
        assertEquals(0.20f, LyricsViewSupport.spotlightAlpha(2), 0.001f);
    }

    @Test
    public void spotlightAlphaAtThree() {
        assertEquals(0.14f, LyricsViewSupport.spotlightAlpha(3), 0.001f);
    }

    @Test
    public void spotlightAlphaAtFourOrBeyond() {
        assertEquals(0.10f, LyricsViewSupport.spotlightAlpha(4), 0.001f);
        assertEquals(0.10f, LyricsViewSupport.spotlightAlpha(10), 0.001f);
    }

    @Test
    public void spotlightScaleAtZero() {
        assertEquals(0.97f, LyricsViewSupport.spotlightScale(0), 0.001f);
    }

    @Test
    public void spotlightScaleAtOne() {
        assertEquals(0.97f, LyricsViewSupport.spotlightScale(1), 0.001f);
    }

    @Test
    public void spotlightScaleAtTwo() {
        assertEquals(0.93f, LyricsViewSupport.spotlightScale(2), 0.001f);
    }

    @Test
    public void spotlightScaleAtThree() {
        assertEquals(0.93f, LyricsViewSupport.spotlightScale(3), 0.001f);
    }

    @Test
    public void spotlightScaleAtFour() {
        assertEquals(0.90f, LyricsViewSupport.spotlightScale(4), 0.001f);
    }

    @Test
    public void spotlightScaleAtFiveOrBeyond() {
        assertEquals(0.85f, LyricsViewSupport.spotlightScale(5), 0.001f);
        assertEquals(0.85f, LyricsViewSupport.spotlightScale(10), 0.001f);
    }

    @Test
    public void lineTextSizeSpNonBackground() {
        assertEquals(16, LyricsViewSupport.lineTextSizeSp(false, 16));
    }

    @Test
    public void lineTextSizeSpBackground() {
        // BACKGROUND_TEXT_SIZE_FACTOR = 0.7f
        assertEquals(11, LyricsViewSupport.lineTextSizeSp(true, 16));
    }

    @Test
    public void lineTextSizeSpBackgroundZero() {
        assertEquals(0, LyricsViewSupport.lineTextSizeSp(true, 0));
    }

    @Test
    public void lineTextSizeSpNonBackgroundZero() {
        assertEquals(0, LyricsViewSupport.lineTextSizeSp(false, 0));
    }

    @Test
    public void hasTranslationNullList() {
        List<LyricsLine> originals = List.of(new LyricsLine(0, "hello"));
        assertFalse(LyricsViewSupport.hasTranslation(null, originals));
    }

    @Test
    public void hasTranslationEmptyList() {
        List<LyricsLine> originals = List.of(new LyricsLine(0, "hello"));
        assertFalse(LyricsViewSupport.hasTranslation(List.of(), originals));
    }

    @Test
    public void hasTranslationSameText() {
        List<String> translated = List.of("hello");
        List<LyricsLine> originals = List.of(new LyricsLine(0, "hello"));
        assertFalse(LyricsViewSupport.hasTranslation(translated, originals));
    }

    @Test
    public void hasTranslationDifferentText() {
        List<String> translated = List.of("hola");
        List<LyricsLine> originals = List.of(new LyricsLine(0, "hello"));
        assertTrue(LyricsViewSupport.hasTranslation(translated, originals));
    }

    @Test
    public void hasTranslationNullEntryInList() {
        List<String> translated = java.util.Arrays.asList(null, "hola");
        List<LyricsLine> originals = List.of(new LyricsLine(0, "hello"), new LyricsLine(0, "world"));
        assertTrue(LyricsViewSupport.hasTranslation(translated, originals));
    }

    @Test
    public void hasTranslationAllNullOrEmpty() {
        List<String> translated = java.util.Arrays.asList(null, "");
        List<LyricsLine> originals = List.of(new LyricsLine(0, "hello"), new LyricsLine(0, "world"));
        assertFalse(LyricsViewSupport.hasTranslation(translated, originals));
    }

    @Test
    public void hasTranslationShorterList() {
        List<String> translated = List.of("hola");
        List<LyricsLine> originals = List.of(
                new LyricsLine(0, "hello"), new LyricsLine(0, "world"));
        assertTrue(LyricsViewSupport.hasTranslation(translated, originals));
    }

    @Test
    public void lineScaleAvailableWhenRelaxScrollStoredTrueButSpringScrollOff() {
        boolean prevEnabled = Settings.LYRICS_ENABLED.get();
        boolean prevSpring = Settings.LYRICS_SPRING_SCROLL.get();
        boolean prevRelax = Settings.LYRICS_RELAX_SCROLL.get();
        try {
            Settings.LYRICS_ENABLED.save(true);
            Settings.LYRICS_SPRING_SCROLL.save(true);
            Settings.LYRICS_RELAX_SCROLL.save(true);
            assertFalse(Settings.LYRICS_LINE_SCALE.isAvailable());

            Settings.LYRICS_SPRING_SCROLL.save(false);
            assertTrue(Settings.LYRICS_LINE_SCALE.isAvailable());
        } finally {
            Settings.LYRICS_ENABLED.save(prevEnabled);
            Settings.LYRICS_SPRING_SCROLL.save(prevSpring);
            Settings.LYRICS_RELAX_SCROLL.save(prevRelax);
        }
    }

    @Test
    public void sameLineStructureDistinguishesDifferentCandidatesWithSameLineCount() {
        Lyrics base = new Lyrics(
                List.of(new LyricsLine(1000L, 3000L, "line one", List.of(), null, false, false, null)),
                "Musixmatch", true, null, null, null, null, null, null, null, null, null);
        Lyrics withRuby = base.withLines(List.of(new LyricsLine(
                1000L, 3000L, "line one",
                List.of(new Word(1000L, 2000L, "line", null, true, "rain")),
                null, false, false, "Verse")));
        Lyrics differentCandidate = new Lyrics(
                List.of(new LyricsLine(1500L, 3500L, "other line", List.of(), null, false, false, null)),
                "LRCLIB", true, null, null, null, null, null, null, null, null, null);

        assertTrue(LyricsPanelView.sameLineStructure(base, withRuby, false));
        assertFalse(LyricsPanelView.sameLineStructure(base, differentCandidate, false));
    }

    @Test
    public void hasMatchingSongPartsDetectsSectionChangesForInPlaceSafety() {
        Lyrics base = new Lyrics(
                List.of(new LyricsLine(1000L, 3000L, "line one", List.of(), null, false, false, "Verse 1")),
                "Musixmatch", true, null, null, null, null, null, null, null, null, null);
        Lyrics samePart = base.withLines(List.of(new LyricsLine(
                1000L, 3000L, "line one",
                List.of(new Word(1000L, 2000L, "line", null, true, "rain")),
                null, false, false, "Verse 1")));
        Lyrics changedPart = base.withLines(List.of(new LyricsLine(
                1000L, 3000L, "line one", List.of(), null, false, false, "Chorus")));

        assertTrue(LyricsPanelView.hasMatchingSongParts(base, samePart));
        assertFalse(LyricsPanelView.hasMatchingSongParts(base, changedPart));
    }

    @Test
    public void footerBottomPaddingDoesNotExceedViewportClearance() {
        int portrait = LyricsViewSupport.computeFooterBottomPaddingPx(
                1800, 72, 220, 96, 288, 288, 384);
        assertEquals(384, portrait);

        int compact = LyricsViewSupport.computeFooterBottomPaddingPx(
                720, 72, 220, 96, 115, 288, 384);
        assertEquals(288, compact);

        int unmeasured = LyricsViewSupport.computeFooterBottomPaddingPx(
                0, 72, 0, 96, 0, 288, 384);
        assertEquals(384, unmeasured);
    }

    @Test
    public void clampScrollTargetYAccountsForPendingLayoutDeltas() {
        assertEquals(1200, LyricsViewSupport.clampScrollTargetY(1500, 1800, 3000, 0));
        assertEquals(1350, LyricsViewSupport.clampScrollTargetY(1350, 1800, 3000, 200));
        assertEquals(1100, LyricsViewSupport.clampScrollTargetY(1350, 1800, 3000, -100));
        assertEquals(420, LyricsViewSupport.clampScrollTargetY(420, 0, 3000, 0));
    }

    @Test
    public void karaokeCompletedAndDeactivatingLineStaysDimmedInsteadOfFlashingFullAlpha() {
        // Deactivating after last word: lookCurAlpha starts at 1.0f, while lookCurUnsungAlpha
        // stays dimmed at ~0.36f. Karaoke must keep using lookCurUnsungAlpha so the previous
        // line does not flash bright white on line change.
        boolean karaokeDeactivatingDim = LyricsViewSupport.shouldDimBaseForWordSweep(
                0x5CFFFFFF, true, true, true, false, true, true);
        assertTrue(karaokeDeactivatingDim);
        assertEquals(0.36f, LyricsViewSupport.resolveUnsungMainAlpha(
                true, karaokeDeactivatingDim, 0.36f, 1.0f, true, 1.0f, 1.0f), 0.001f);

        // Active line waiting after final word also stays dimmed in Karaoke.
        assertTrue(LyricsViewSupport.shouldDimBaseForWordSweep(
                0x5CFFFFFF, true, true, true, true, false, true));

        // Uninitialized fallback stays at UNSUNG_ALPHA in Karaoke even when allSung is set.
        assertEquals(LyricsColors.UNSUNG_ALPHA, LyricsViewSupport.resolveUnsungMainAlpha(
                false, true, 0.36f, 1.0f, true, 1.0f, 1.0f), 0.001f);

        // Smooth/Sharp/Character completed lines already ended lit, so they fade from lookCurAlpha.
        boolean smoothDeactivatingDim = LyricsViewSupport.shouldDimBaseForWordSweep(
                0x5CFFFFFF, true, true, true, false, true, false);
        assertFalse(smoothDeactivatingDim);
        assertEquals(1.0f, LyricsViewSupport.resolveUnsungMainAlpha(
                true, smoothDeactivatingDim, 0.36f, 1.0f, false, 1.0f, 1.0f), 0.001f);
    }
}
