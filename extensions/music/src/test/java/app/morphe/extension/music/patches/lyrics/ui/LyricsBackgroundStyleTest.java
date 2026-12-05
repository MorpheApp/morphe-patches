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

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import app.morphe.extension.music.patches.lyrics.LyricsDirectories;
import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.patches.lyrics.ui.LyricsBackgroundStyle.AppearanceScope;
import app.morphe.extension.music.patches.lyrics.ui.LyricsShareCardRenderer.BackgroundMode;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.settings.preference.LyricsTextColorPreference;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;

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
                LyricsTextColorPreference.colorNameKeyForSlot(9));
        assertEquals("morphe_settings_name_default_item",
                LyricsTextColorPreference.colorNameKeyForSlot(0));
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
        LyricsBackgroundStyle.saveMode(BackgroundMode.BLUR_MESH);
        assertTrue(LyricsBackgroundStyle.usesBlurMeshFallback(null, null));

        LyricsBackgroundStyle.saveMode(BackgroundMode.CUSTOM_IMAGE);
        assertTrue(LyricsBackgroundStyle.usesBlurMeshFallback(null, null));

        LyricsBackgroundStyle.saveMode(BackgroundMode.ALBUM_COVER);
        assertTrue(LyricsBackgroundStyle.usesBlurMeshFallback(null, null));

        LyricsBackgroundStyle.saveMode(BackgroundMode.SOLID_COLOR);
        assertFalse(LyricsBackgroundStyle.usesBlurMeshFallback(null, null));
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

        assertEquals(BackgroundMode.BLUR_MESH, LyricsBackgroundStyle.savedPanelMode());
        assertEquals(0, LyricsBackgroundStyle.savedPanelColorSlot());
        assertEquals(Integer.valueOf(0), Settings.LYRICS_TEXT_COLOR_SLOT.get());

        LyricsBackgroundStyle.savePanelMode(BackgroundMode.SOLID_COLOR);
        LyricsBackgroundStyle.savePanelColorSlot(3);
        LyricsBackgroundStyle.savePanelColor(0xFF112233);
        LyricsBackgroundStyle.savePanelColorSlot(-1);

        assertEquals(BackgroundMode.ALBUM_COVER, LyricsBackgroundStyle.savedMode());
        assertEquals(2, LyricsBackgroundStyle.savedColorSlot());
        assertEquals(0xFF112233, LyricsBackgroundStyle.panelSolidColor(0xFF000000));
        assertFalse(LyricsBackgroundStyle.usesPanelBlurMeshFallback(null, null));

        LyricsBackgroundStyle.savePanelMode(BackgroundMode.CUSTOM_IMAGE);
        assertTrue(LyricsBackgroundStyle.usesPanelBlurMeshFallback(null, null));
        assertFalse(LyricsBackgroundStyle.shouldShowPanelDynamicBlur(null, null));
    }

    @Test
    public void resetPanelBackgroundRestoresUnifiedDefaults() {
        Settings.LYRICS_TEXT_COLOR_SLOT.save(4);
        Settings.LYRICS_DYNAMIC_BACKGROUND.save(false);
        Settings.LYRICS_DYNAMIC_BACKGROUND_ANIMATED.save(false);
        Settings.LYRICS_PANEL_BG_SCOPE.save(AppearanceScope.PANEL);
        LyricsBackgroundStyle.savePanelMode(BackgroundMode.ALBUM_COVER);

        LyricsBackgroundStyle.resetPanelBackground(null);

        assertEquals(BackgroundMode.BLUR_MESH, LyricsBackgroundStyle.savedPanelMode());
        assertTrue(Settings.LYRICS_DYNAMIC_BACKGROUND.get());
        assertTrue(Settings.LYRICS_DYNAMIC_BACKGROUND_ANIMATED.get());
        assertEquals(AppearanceScope.BOTH, Settings.LYRICS_PANEL_BG_SCOPE.get());
        assertEquals(Integer.valueOf(4), Settings.LYRICS_TEXT_COLOR_SLOT.get());
        assertTrue(LyricsBackgroundStyle.appliesToPanel());
        assertTrue(LyricsBackgroundStyle.appliesToFullscreen());
    }

    @Test
    public void resetPanelTextColorRestoresDefaultsWithoutResettingBackground() {
        LyricsBackgroundStyle.savePanelMode(BackgroundMode.ALBUM_COVER);
        Settings.LYRICS_TEXT_COLOR_SLOT.save(5);
        Settings.LYRICS_FULLSCREEN_TEXT_COLOR.save("#112233");
        Settings.LYRICS_TEXT_COLOR_SCOPE.save(AppearanceScope.PANEL);

        LyricsBackgroundStyle.resetPanelTextColor();

        assertEquals(Integer.valueOf(0), Settings.LYRICS_TEXT_COLOR_SLOT.get());
        assertEquals("#FFFFFF", Settings.LYRICS_FULLSCREEN_TEXT_COLOR.get());
        assertEquals(AppearanceScope.BOTH, Settings.LYRICS_TEXT_COLOR_SCOPE.get());
        assertEquals(BackgroundMode.ALBUM_COVER, LyricsBackgroundStyle.savedPanelMode());
    }

    @Test
    public void scopeHelpersFilterPanelAndFullscreenIndependently() {
        Settings.LYRICS_PANEL_BG_SCOPE.save(AppearanceScope.PANEL);
        assertTrue(LyricsBackgroundStyle.appliesToPanel());
        assertFalse(LyricsBackgroundStyle.appliesToFullscreen());

        Settings.LYRICS_PANEL_BG_SCOPE.save(AppearanceScope.FULLSCREEN);
        assertFalse(LyricsBackgroundStyle.appliesToPanel());
        assertTrue(LyricsBackgroundStyle.appliesToFullscreen());

        Settings.LYRICS_PANEL_BG_SCOPE.save(AppearanceScope.BOTH);
        assertTrue(LyricsBackgroundStyle.appliesToPanel());
        assertTrue(LyricsBackgroundStyle.appliesToFullscreen());

        Settings.LYRICS_TEXT_COLOR_SCOPE.save(AppearanceScope.PANEL);
        assertTrue(LyricsBackgroundStyle.appliesTextColorToPanel());
        assertFalse(LyricsBackgroundStyle.appliesTextColorToFullscreen());

        Settings.LYRICS_TEXT_COLOR_SCOPE.save(AppearanceScope.FULLSCREEN);
        assertFalse(LyricsBackgroundStyle.appliesTextColorToPanel());
        assertTrue(LyricsBackgroundStyle.appliesTextColorToFullscreen());

        Settings.LYRICS_TEXT_COLOR_SCOPE.save(AppearanceScope.BOTH);
        assertTrue(LyricsBackgroundStyle.appliesTextColorToPanel());
        assertTrue(LyricsBackgroundStyle.appliesTextColorToFullscreen());
    }

    @Test
    public void thumbnailDownloadRejectsUnsafeIdsRedirectsAndOversizedHeaders() throws Exception {
        assertTrue(DynamicBackgroundView.isValidVideoId("dQw4w9WgXcQ"));
        assertFalse(DynamicBackgroundView.isValidVideoId(null));
        assertFalse(DynamicBackgroundView.isValidVideoId("short"));
        assertFalse(DynamicBackgroundView.isValidVideoId("../etc/pass"));
        assertFalse(DynamicBackgroundView.isValidVideoId("dQw4w9WgXcQ?x=1"));
        assertFalse(DynamicBackgroundView.isValidVideoId("dQw4w9WgXcQ#f"));

        AtomicInteger openCount = new AtomicInteger();
        AtomicBoolean followRedirectsObserved = new AtomicBoolean(true);
        AtomicBoolean inputOpened = new AtomicBoolean(false);
        AtomicInteger mockStatus = new AtomicInteger(HttpURLConnection.HTTP_MOVED_TEMP);
        AtomicInteger mockLength = new AtomicInteger(1024);

        Requester.setConnectionProvider(url -> new StubHttpURLConnection(url, mockStatus, mockLength,
                followRedirectsObserved, inputOpened, openCount));
        try {
            assertNull(DynamicBackgroundView.downloadThumbnail("../evil1234", 48));
            assertEquals(0, openCount.get());

            assertNull(DynamicBackgroundView.downloadThumbnail("dQw4w9WgXcQ", 48));
            assertEquals(1, openCount.get());
            assertFalse(followRedirectsObserved.get());
            assertFalse(inputOpened.get());

            mockStatus.set(HttpURLConnection.HTTP_OK);
            mockLength.set(10 * 1024 * 1024);
            assertNull(DynamicBackgroundView.downloadThumbnail("dQw4w9WgXcQ", 48));
            assertEquals(2, openCount.get());
            assertFalse(inputOpened.get());
        } finally {
            Requester.setConnectionProvider(null);
        }
    }

    @Test
    public void photoImportValidationEnforcesSchemeMimeBoundsAndGeneration() throws IOException {
        assertTrue(LyricsBackgroundStyle.isAllowedPhotoScheme("content"));
        assertFalse(LyricsBackgroundStyle.isAllowedPhotoScheme("file"));
        assertFalse(LyricsBackgroundStyle.isAllowedPhotoScheme("android.resource"));
        assertFalse(LyricsBackgroundStyle.isAllowedPhotoScheme(null));

        assertTrue(LyricsBackgroundStyle.isAllowedImageMimeType("image/jpeg"));
        assertTrue(LyricsBackgroundStyle.isAllowedImageMimeType("IMAGE/WEBP"));
        assertFalse(LyricsBackgroundStyle.isAllowedImageMimeType("image/svg+xml"));
        assertFalse(LyricsBackgroundStyle.isAllowedImageMimeType("text/html"));
        assertFalse(LyricsBackgroundStyle.isAllowedImageMimeType(null));

        assertTrue(LyricsBackgroundStyle.isValidSourceDimensions(4000, 3000));
        assertFalse(LyricsBackgroundStyle.isValidSourceDimensions(0, 100));
        assertFalse(LyricsBackgroundStyle.isValidSourceDimensions(100000, 100));
        assertEquals(8, LyricsBackgroundStyle.sampleSizeFor(16384, 1000, 2048));

        byte[] exact = new byte[128];
        assertEquals(128, LyricsBackgroundStyle.readBoundedBytes(
                new ByteArrayInputStream(exact), 128).length);
        assertNull(LyricsBackgroundStyle.readBoundedBytes(
                new ByteArrayInputStream(new byte[129]), 128));

        File bgDir = LyricsDirectories.directory(Utils.getContext(), LyricsDirectories.BACKGROUND);
        File savedPhoto = new File(bgDir, "custom_panel_bg.jpg");
        Files.write(savedPhoto.toPath(), new byte[]{1, 2, 3, 4});
        assertTrue(LyricsBackgroundStyle.hasSavedPanelPhoto(Utils.getContext()));

        LyricsBackgroundStyle.clearPanelPhoto(Utils.getContext());
        assertFalse(LyricsBackgroundStyle.hasSavedPanelPhoto(Utils.getContext()));
        assertFalse(savedPhoto.exists());
    }

    private static final class StubHttpURLConnection extends HttpURLConnection {
        private final AtomicInteger status;
        private final AtomicInteger contentLength;
        private final AtomicBoolean followRedirectsObserved;
        private final AtomicBoolean inputOpened;

        StubHttpURLConnection(
                URL url,
                AtomicInteger status,
                AtomicInteger contentLength,
                AtomicBoolean followRedirectsObserved,
                AtomicBoolean inputOpened,
                AtomicInteger openCount) {
            super(url);
            this.status = status;
            this.contentLength = contentLength;
            this.followRedirectsObserved = followRedirectsObserved;
            this.inputOpened = inputOpened;
            openCount.incrementAndGet();
        }

        @Override
        public int getResponseCode() {
            followRedirectsObserved.set(getInstanceFollowRedirects());
            return status.get();
        }

        @Override
        public int getContentLength() {
            return contentLength.get();
        }

        @Override
        public InputStream getInputStream() {
            inputOpened.set(true);
            return new ByteArrayInputStream(new byte[0]);
        }

        @Override
        public void disconnect() {
        }

        @Override
        public boolean usingProxy() {
            return false;
        }

        @Override
        public void connect() {
        }
    }
}
