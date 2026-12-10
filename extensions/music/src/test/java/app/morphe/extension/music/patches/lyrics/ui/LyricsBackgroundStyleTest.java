/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

import app.morphe.extension.music.patches.lyrics.LyricsDirectories;
import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.patches.lyrics.ui.LyricsShareCardRenderer.BackgroundMode;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.settings.preference.LyricsTextSizeColorPreference;
import app.morphe.extension.shared.Utils;

public class LyricsBackgroundStyleTest {

    @Before
    public void setUp() {
        LyricsTestEnv.bootstrap();
    }

    @Test
    public void savedModeDefaultsToBlur() {
        Settings.LYRICS_SHARE_BG_MODE.resetToDefault();
        assertEquals(BackgroundMode.BLUR_MESH, LyricsBackgroundStyle.savedMode());
    }

    @Test
    public void currentSizeOmitsUnit() {
        assertEquals("18", LyricsTextSizeColorPreference.formatCurrentSize(18));
        assertEquals("24", LyricsTextSizeColorPreference.formatCurrentSize(24));
    }

    @Test
    public void saveModeRoundTripsAllFourModes() {
        LyricsBackgroundStyle.saveMode(BackgroundMode.ALBUM_COVER);
        assertEquals(BackgroundMode.ALBUM_COVER, LyricsBackgroundStyle.savedMode());
        LyricsBackgroundStyle.saveMode(BackgroundMode.SOLID_COLOR);
        assertEquals(BackgroundMode.SOLID_COLOR, LyricsBackgroundStyle.savedMode());
        LyricsBackgroundStyle.saveMode(BackgroundMode.CUSTOM_IMAGE);
        assertEquals(BackgroundMode.CUSTOM_IMAGE, LyricsBackgroundStyle.savedMode());
        LyricsBackgroundStyle.saveMode(BackgroundMode.BLUR_MESH);
        assertEquals(BackgroundMode.BLUR_MESH, LyricsBackgroundStyle.savedMode());
    }

    @Test
    public void fullscreenScrimIsSlightlyDeeperThanShareCardScrim() {
        int[] card = LyricsShareCardRenderer.COVER_SCRIM_COLORS;
        int[] fullscreen = LyricsBackgroundStyle.FULLSCREEN_SCRIM_COLORS;
        assertArrayEquals(new int[]{0x8A000000, 0x7A000000, 0xA6000000}, card);
        for (int i = 0; i < card.length; i++) {
            assertTrue((fullscreen[i] >>> 24) > (card[i] >>> 24));
        }
    }

    @Test
    public void textColorSlotResolvesAutoPresetAndCustom() {
        Settings.LYRICS_TEXT_COLOR_SLOT.resetToDefault();
        assertEquals(Integer.valueOf(0), Settings.LYRICS_TEXT_COLOR_SLOT.get());
        assertEquals(0xFFFFFFFF, LyricsTextColor.defaultWhite());
        assertEquals(0xFFFFFFFF, LyricsTextColor.resolve(0, "#00FF00"));
        assertEquals(LyricsTextColor.auto(), LyricsTextColor.resolve(1, "#00FF00"));
        assertEquals(LyricsShareCardRenderer.textColorPreset(2),
                LyricsTextColor.resolve(2, "#00FF00"));
        assertEquals(LyricsShareCardRenderer.textColorPreset(9),
                LyricsTextColor.resolve(9, "#00FF00"));
        assertEquals("morphe_music_lyrics_text_color_preset_7",
                LyricsTextSizeColorPreference.colorNameKeyForSlot(9));
        assertEquals("morphe_settings_name_default_item",
                LyricsTextSizeColorPreference.colorNameKeyForSlot(0));
    }

    @Test
    public void cardTextColorIgnoresDefaultAndWhitePreset() {
        Settings.LYRICS_SHARE_TEXT_COLOR_SLOT.save(0);
        assertNull(LyricsShareDialog.readCardTextColor());
        Settings.LYRICS_SHARE_TEXT_COLOR_SLOT.save(1);
        assertNull(LyricsShareDialog.readCardTextColor());
        Settings.LYRICS_SHARE_TEXT_COLOR_SLOT.save(2);
        assertNull(LyricsShareDialog.readCardTextColor());
        Settings.LYRICS_SHARE_TEXT_COLOR_SLOT.save(3);
        assertEquals(Integer.valueOf(LyricsShareCardRenderer.textColorPreset(3)),
                LyricsShareDialog.readCardTextColor());
        Settings.LYRICS_SHARE_TEXT_COLOR_SLOT.resetToDefault();
    }

    @Test
    public void solidColorFollowsTheSelectedSlot() {
        int fallback = 0xFF1A1A22;
        LyricsBackgroundStyle.saveColorSlot(0);
        assertEquals(LyricsPaletteCache.albumPalette().backgroundColor(),
                LyricsBackgroundStyle.solidColor(fallback));
        LyricsBackgroundStyle.saveColorSlot(1);
        assertEquals(LyricsShareCardRenderer.solidPresetColor(1),
                LyricsBackgroundStyle.solidColor(fallback));
        LyricsBackgroundStyle.saveColor(0xFF336699);
        LyricsBackgroundStyle.saveColorSlot(-1);
        assertEquals(0xFF336699, LyricsBackgroundStyle.solidColor(fallback));
    }

    @Test
    public void colorRoundTripsIncludingCustom() {
        Settings.LYRICS_SHARE_BG_COLOR.resetToDefault();
        int fallback = 0xFF1A1A22;
        assertEquals(fallback, LyricsBackgroundStyle.savedColor(fallback));
        LyricsBackgroundStyle.saveColor(0xFF336699);
        assertEquals(0xFF336699, LyricsBackgroundStyle.savedColor(fallback));
        LyricsBackgroundStyle.saveColor(0xFFFFFFFF);
        assertEquals(0xFFFFFFFF, LyricsBackgroundStyle.savedColor(fallback));
    }

    @Test
    public void blurMeshFallbackAppliesWhenCoverOrPhotoIsMissing() {
        assertTrue(LyricsBackgroundStyle.usesBlurMeshFallback(BackgroundMode.BLUR_MESH, null, null));
        assertTrue(LyricsBackgroundStyle.usesBlurMeshFallback(BackgroundMode.CUSTOM_IMAGE, null, null));
        assertTrue(LyricsBackgroundStyle.usesBlurMeshFallback(BackgroundMode.ALBUM_COVER, null, null));
        assertFalse(LyricsBackgroundStyle.usesBlurMeshFallback(BackgroundMode.SOLID_COLOR, null, null));
    }

    @Test
    public void canvasUsesDynamicBlurFallbackWhenNoCanvasVideoIsActive() {
        Settings.LYRICS_PANEL_BG_SEPARATE.save(false);
        LyricsBackgroundStyle.saveSurfaceMode(false, BackgroundMode.CANVAS);

        assertTrue(LyricsBackgroundStyle.isCanvas(false));
        assertTrue(LyricsBackgroundStyle.isCanvas(true));
        assertTrue(LyricsBackgroundStyle.usesSurfaceBlurMeshFallback(false, null, null));
        assertTrue(LyricsBackgroundStyle.shouldShowSurfaceDynamicBlur(false, null));
        assertTrue(LyricsBackgroundStyle.shouldShowSurfaceDynamicBlur(true, null));
        LyricsBackgroundStyle.saveDynamicBlurEnabled(false, false);
        assertTrue(LyricsBackgroundStyle.shouldShowSurfaceDynamicBlur(false, null));
    }

    @Test
    public void canvasSurfaceModeRoundTripsWithoutChangingShareCardMode() {
        Settings.LYRICS_PANEL_BG_SEPARATE.save(false);
        LyricsBackgroundStyle.saveMode(BackgroundMode.BLUR_MESH);
        LyricsBackgroundStyle.saveSurfaceMode(false, BackgroundMode.CANVAS);

        assertEquals(BackgroundMode.CANVAS, LyricsBackgroundStyle.savedSurfaceMode(false));
        assertEquals(BackgroundMode.CANVAS, LyricsBackgroundStyle.savedSurfaceMode(true));
        assertEquals(Settings.SHARE_BG_CANVAS,
                Settings.LYRICS_PANEL_BG_MODE.get());
        assertEquals(BackgroundMode.BLUR_MESH, LyricsBackgroundStyle.savedMode());
    }

    @Test
    public void canvasFullscreenSeparateModeRoundTrips() {
        Settings.LYRICS_PANEL_BG_SEPARATE.save(true);
        LyricsBackgroundStyle.saveSurfaceMode(false, BackgroundMode.BLUR_MESH);
        LyricsBackgroundStyle.saveSurfaceMode(true, BackgroundMode.CANVAS);

        assertEquals(BackgroundMode.BLUR_MESH, LyricsBackgroundStyle.savedSurfaceMode(false));
        assertEquals(BackgroundMode.CANVAS, LyricsBackgroundStyle.savedSurfaceMode(true));
        assertTrue(LyricsBackgroundStyle.isCanvas(true));
        assertFalse(LyricsBackgroundStyle.isCanvas(false));
    }

    @Test
    public void resetPanelBackgroundClearsCanvas() {
        LyricsBackgroundStyle.saveSurfaceMode(false, BackgroundMode.CANVAS);
        LyricsBackgroundStyle.saveSurfaceMode(true, BackgroundMode.CANVAS);

        LyricsBackgroundStyle.resetPanelBackground(null);

        assertEquals(BackgroundMode.BLUR_MESH, LyricsBackgroundStyle.savedSurfaceMode(false));
        assertEquals(BackgroundMode.BLUR_MESH, LyricsBackgroundStyle.savedSurfaceMode(true));
        assertFalse(LyricsBackgroundStyle.isCanvas(false));
        assertFalse(LyricsBackgroundStyle.isCanvas(true));
    }

    @Test
    public void canvasPreviewFallsBackWithoutBreakingDrawableRendering() {
        assertTrue(LyricsBackgroundStyle.createPanelPreviewDrawable(BackgroundMode.CANVAS, true, 0, null) != null);
    }

    @Test
    public void panelBackgroundIsIsolatedFromShareCardBackground() {
        Settings.LYRICS_SHARE_BG_MODE.resetToDefault();
        Settings.LYRICS_PANEL_BG_MODE.resetToDefault();
        Settings.LYRICS_SHARE_BG_COLOR_SLOT.resetToDefault();
        Settings.LYRICS_PANEL_BG_COLOR_SLOT.resetToDefault();
        Settings.LYRICS_SHARE_TEXT_COLOR_SLOT.resetToDefault();
        Settings.LYRICS_TEXT_COLOR_SLOT.resetToDefault();

        LyricsBackgroundStyle.saveMode(BackgroundMode.ALBUM_COVER);
        LyricsBackgroundStyle.saveColorSlot(2);
        Settings.LYRICS_SHARE_TEXT_COLOR_SLOT.save(4);

        assertEquals(BackgroundMode.BLUR_MESH, LyricsBackgroundStyle.savedSurfaceMode(false));
        assertEquals(0, LyricsBackgroundStyle.savedSurfaceColorSlot(false));
        assertEquals(Integer.valueOf(0), Settings.LYRICS_TEXT_COLOR_SLOT.get());

        LyricsBackgroundStyle.saveSurfaceMode(false, BackgroundMode.SOLID_COLOR);
        LyricsBackgroundStyle.saveSurfaceColorSlot(false, 3);
        LyricsBackgroundStyle.saveSurfaceColor(false, 0xFF112233);
        LyricsBackgroundStyle.saveSurfaceColorSlot(false, -1);

        assertEquals(BackgroundMode.ALBUM_COVER, LyricsBackgroundStyle.savedMode());
        assertEquals(2, LyricsBackgroundStyle.savedColorSlot());
        assertEquals(0xFF112233, LyricsBackgroundStyle.surfaceSolidColor(false, 0xFF000000));
        assertFalse(LyricsBackgroundStyle.usesSurfaceBlurMeshFallback(false, null, null));

        LyricsBackgroundStyle.saveSurfaceMode(false, BackgroundMode.CUSTOM_IMAGE);
        assertTrue(LyricsBackgroundStyle.usesSurfaceBlurMeshFallback(false, null, null));
        assertFalse(LyricsBackgroundStyle.shouldShowSurfaceDynamicBlur(false, null));
    }

    @Test
    public void resetPanelBackgroundRestoresUnifiedDefaults() {
        Settings.LYRICS_TEXT_COLOR_SLOT.save(4);
        Settings.LYRICS_PANEL_BG_SEPARATE.save(true);
        Settings.LYRICS_DYNAMIC_BACKGROUND.save(false);
        Settings.LYRICS_DYNAMIC_BACKGROUND_ANIMATED.save(false);
        LyricsBackgroundStyle.saveSurfaceMode(false, BackgroundMode.ALBUM_COVER);
        Settings.LYRICS_FULLSCREEN_DYNAMIC_BACKGROUND.save(false);
        Settings.LYRICS_FULLSCREEN_DYNAMIC_BACKGROUND_ANIMATED.save(false);
        LyricsBackgroundStyle.saveSurfaceMode(true, BackgroundMode.SOLID_COLOR);
        LyricsBackgroundStyle.saveSurfaceColorSlot(true, 2);

        LyricsBackgroundStyle.resetPanelBackground(null);

        assertFalse(Settings.LYRICS_PANEL_BG_SEPARATE.get());
        assertEquals(BackgroundMode.BLUR_MESH, LyricsBackgroundStyle.savedSurfaceMode(false));
        assertEquals(BackgroundMode.BLUR_MESH, LyricsBackgroundStyle.savedSurfaceMode(true));
        assertTrue(Settings.LYRICS_DYNAMIC_BACKGROUND.get());
        assertTrue(Settings.LYRICS_DYNAMIC_BACKGROUND_ANIMATED.get());
        assertTrue(Settings.LYRICS_FULLSCREEN_DYNAMIC_BACKGROUND.get());
        assertTrue(Settings.LYRICS_FULLSCREEN_DYNAMIC_BACKGROUND_ANIMATED.get());
        assertEquals(Integer.valueOf(0), Settings.LYRICS_FULLSCREEN_BG_COLOR_SLOT.get());
        assertEquals(Integer.valueOf(4), Settings.LYRICS_TEXT_COLOR_SLOT.get());
    }

    @Test
    public void resetPanelTextColorRestoresDefaultsWithoutResettingBackground() {
        LyricsBackgroundStyle.saveSurfaceMode(false, BackgroundMode.ALBUM_COVER);
        Settings.LYRICS_TEXT_COLOR_SEPARATE.save(true);
        Settings.LYRICS_TEXT_COLOR_SLOT.save(5);
        Settings.LYRICS_FULLSCREEN_TEXT_COLOR.save("#112233");
        Settings.LYRICS_FULLSCREEN_TEXT_COLOR_SLOT.save(6);
        Settings.LYRICS_FULLSCREEN_CUSTOM_TEXT_COLOR.save("#445566");

        LyricsBackgroundStyle.resetPanelTextColor();

        assertFalse(Settings.LYRICS_TEXT_COLOR_SEPARATE.get());
        assertEquals(Integer.valueOf(0), Settings.LYRICS_TEXT_COLOR_SLOT.get());
        assertEquals("#FFFFFF", Settings.LYRICS_FULLSCREEN_TEXT_COLOR.get());
        assertEquals(Integer.valueOf(0), Settings.LYRICS_FULLSCREEN_TEXT_COLOR_SLOT.get());
        assertEquals("#FFFFFF", Settings.LYRICS_FULLSCREEN_CUSTOM_TEXT_COLOR.get());
        assertEquals(BackgroundMode.ALBUM_COVER, LyricsBackgroundStyle.savedSurfaceMode(false));
    }

    @Test
    public void separateModeIsolatesPanelAndFullscreenAppearance() {
        LyricsBackgroundStyle.resetPanelBackground(null);
        LyricsBackgroundStyle.resetPanelTextColor();

        // Shared mode mirrors panel style and color onto fullscreen.
        Settings.LYRICS_PANEL_BG_SEPARATE.save(false);
        LyricsBackgroundStyle.saveSurfaceMode(false, BackgroundMode.ALBUM_COVER);
        LyricsBackgroundStyle.saveDynamicBlurAnimated(false, false);
        LyricsBackgroundStyle.saveSurfaceMode(true, BackgroundMode.SOLID_COLOR);
        assertEquals(BackgroundMode.ALBUM_COVER, LyricsBackgroundStyle.savedSurfaceMode(true));
        assertFalse(LyricsBackgroundStyle.isDynamicBlurAnimated(true));

        // Separate mode resolves each surface independently.
        Settings.LYRICS_PANEL_BG_SEPARATE.save(true);
        LyricsBackgroundStyle.saveSurfaceMode(false, BackgroundMode.BLUR_MESH);
        LyricsBackgroundStyle.saveDynamicBlurEnabled(false, true);
        LyricsBackgroundStyle.saveDynamicBlurAnimated(false, true);
        LyricsBackgroundStyle.saveSurfaceMode(true, BackgroundMode.SOLID_COLOR);
        LyricsBackgroundStyle.saveSurfaceColor(true, 0xFF224466);
        LyricsBackgroundStyle.saveSurfaceColorSlot(true, -1);
        LyricsBackgroundStyle.saveDynamicBlurAnimated(true, false);

        assertEquals(BackgroundMode.BLUR_MESH, LyricsBackgroundStyle.savedSurfaceMode(false));
        assertTrue(LyricsBackgroundStyle.isDynamicBlurAnimated(false));
        assertEquals(BackgroundMode.SOLID_COLOR, LyricsBackgroundStyle.savedSurfaceMode(true));
        assertEquals(0xFF224466, LyricsBackgroundStyle.surfaceSolidColor(true, 0xFF000000));
        assertFalse(LyricsBackgroundStyle.isDynamicBlurAnimated(true));
        assertFalse(LyricsBackgroundStyle.usesSurfaceBlurMeshFallback(true, null, null));
        assertTrue(LyricsBackgroundStyle.usesSurfaceBlurMeshFallback(false, null, null));

        // Text color: shared -> independent.
        Settings.LYRICS_TEXT_COLOR_SEPARATE.save(false);
        LyricsBackgroundStyle.saveSurfaceTextColor(false, 4, "#FFFFFF");
        LyricsBackgroundStyle.saveSurfaceTextColor(true, 6, "#112233");
        assertEquals(4, LyricsBackgroundStyle.savedTextColorSlot(true));
        assertEquals(LyricsTextColor.resolve(4, "#FFFFFF"),
                LyricsBackgroundStyle.resolveSurfaceTextColor(true));

        Settings.LYRICS_TEXT_COLOR_SEPARATE.save(true);
        assertEquals(4, LyricsBackgroundStyle.savedTextColorSlot(false));
        assertEquals(6, LyricsBackgroundStyle.savedTextColorSlot(true));
        assertEquals(LyricsTextColor.resolve(4, "#FFFFFF"),
                LyricsBackgroundStyle.resolveSurfaceTextColor(false));
        assertEquals(LyricsTextColor.resolve(6, "#112233"),
                LyricsBackgroundStyle.resolveSurfaceTextColor(true));
        LyricsBackgroundStyle.saveSurfaceTextColor(true, -1, "#123456");
        assertEquals(-1, LyricsBackgroundStyle.savedTextColorSlot(true));
        assertEquals("#123456", LyricsBackgroundStyle.savedCustomTextColor(true));
        assertEquals("#FFFFFF", LyricsBackgroundStyle.savedCustomTextColor(false));
        assertEquals(LyricsTextColor.resolve(-1, "#123456"),
                LyricsBackgroundStyle.resolveSurfaceTextColor(true));
    }

    @Test
    public void savedPhotoIsDetectedAndCleared() throws IOException {
        File bgDir = LyricsDirectories.directory(Utils.getContext(), LyricsDirectories.BACKGROUND);
        File savedPhoto = new File(bgDir, "custom_panel_bg.jpg");
        Files.write(savedPhoto.toPath(), new byte[]{1, 2, 3, 4});
        assertTrue(LyricsBackgroundStyle.hasSavedSurfacePhoto(Utils.getContext(), false, false));

        LyricsBackgroundStyle.clearSurfacePhoto(Utils.getContext(), false);
        assertFalse(LyricsBackgroundStyle.hasSavedSurfacePhoto(Utils.getContext(), false, false));
        assertFalse(savedPhoto.exists());
    }

    @Test
    public void hasSavedFullscreenConfigDetectsCustomFullscreenOverrides() {
        LyricsBackgroundStyle.resetPanelBackground(Utils.getContext());
        LyricsBackgroundStyle.resetPanelTextColor();

        assertFalse(LyricsBackgroundStyle.hasSavedFullscreenBackground(Utils.getContext()));
        assertFalse(LyricsBackgroundStyle.hasSavedFullscreenTextColor());

        Settings.LYRICS_FULLSCREEN_BG_MODE.save(Settings.SHARE_BG_COVER);
        assertTrue(LyricsBackgroundStyle.hasSavedFullscreenBackground(Utils.getContext()));

        Settings.LYRICS_FULLSCREEN_TEXT_COLOR_SLOT.save(4);
        assertTrue(LyricsBackgroundStyle.hasSavedFullscreenTextColor());

        LyricsBackgroundStyle.resetPanelBackground(Utils.getContext());
        LyricsBackgroundStyle.resetPanelTextColor();
        assertFalse(LyricsBackgroundStyle.hasSavedFullscreenBackground(Utils.getContext()));
        assertFalse(LyricsBackgroundStyle.hasSavedFullscreenTextColor());
    }
}
