/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.settings.Settings;

public class LyricsCoverTextColorTest {

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
        LyricsPaletteCache.resetForTests();
    }

    @After
    public void tearDown() {
        LyricsPaletteCache.resetForTests();
        Settings.LYRICS_TEXT_COLOR_SEPARATE.resetToDefault();
        Settings.LYRICS_TEXT_COLOR_SLOT.resetToDefault();
        Settings.LYRICS_FULLSCREEN_TEXT_COLOR_SLOT.resetToDefault();
        LyricsColors.applyFullscreenOverride(null);
        LyricsColors.invalidate();
    }

    @Test
    public void autoFallsBackToNonWhiteBeforeAnyCoverIsSampled() {
        assertFalse(LyricsPaletteCache.hasExtractedPalette());
        int auto = LyricsTextColor.auto();
        assertEquals(0xFF000000, auto & 0xFF000000);
        assertNotEquals(0xFFFFFFFF, auto);
        assertFalse(isWhite(auto));
    }

    @Test
    public void autoUsesSampledCoverColor() {
        int[] blueCover = new int[100];
        for (int i = 0; i < blueCover.length; i++) {
            blueCover[i] = 0xFF1428C8;
        }
        LyricsPaletteCache.setPaletteFromPixels(blueCover);
        assertTrue(LyricsPaletteCache.hasExtractedPalette());
        int auto = LyricsTextColor.auto();
        assertEquals(0xFF000000, auto & 0xFF000000);
        assertNotEquals(0xFFFFFFFF, auto);
        assertEquals(LyricsPaletteCache.albumPalette().secondaryTextColor() & 0x00FFFFFF,
                auto & 0x00FFFFFF);
    }

    @Test
    public void defaultSlotResolvesWhiteOnBothSurfaces() {
        Settings.LYRICS_TEXT_COLOR_SEPARATE.save(false);
        Settings.LYRICS_TEXT_COLOR_SLOT.save(0);
        Settings.LYRICS_FULLSCREEN_TEXT_COLOR_SLOT.save(0);
        assertTrue(LyricsBackgroundStyle.isDefaultTextColorSlot(
                LyricsBackgroundStyle.savedTextColorSlot(false)));
        assertTrue(LyricsBackgroundStyle.isDefaultTextColorSlot(
                LyricsBackgroundStyle.savedTextColorSlot(true)));
        assertEquals(0xFFFFFFFF, LyricsBackgroundStyle.resolveSurfaceTextColor(false));
        assertEquals(0xFFFFFFFF, LyricsBackgroundStyle.resolveSurfaceTextColor(true));
    }

    @Test
    public void v1SwatchMatchesRenderedNormalLineColor() {
        LyricsColors.applyFullscreenOverride(0xFF112233);
        try {
            int rendered = LyricsColors.lineTextColor() | 0xFF000000;
            int swatch = LyricsDuetColors.normalLineTextColor();
            assertEquals(rendered & 0x00FFFFFF, swatch & 0x00FFFFFF);
            assertEquals(0x112233, rendered & 0x00FFFFFF);
        } finally {
            LyricsColors.applyFullscreenOverride(null);
            LyricsColors.invalidate();
        }
    }

    private static boolean isWhite(int argb) {
        return (argb & 0x00FFFFFF) == 0xFFFFFF;
    }
}
