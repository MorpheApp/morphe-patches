/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5451
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import android.graphics.Bitmap;

import app.morphe.extension.music.patches.lyrics.LyricsManager;
import app.morphe.extension.shared.Utils;

/** The album colour for the auto swatch, refreshed when the track changes. */
public final class LyricsPaletteCache {

    private static volatile LyricsShareCardRenderer.CardPalette albumPalette =
            LyricsShareCardRenderer.CardPalette.DEFAULT;
    /** Whether a palette has ever been extracted from a real cover. */
    private static volatile boolean extracted;

    private LyricsPaletteCache() {
    }

    static LyricsShareCardRenderer.CardPalette albumPalette() {
        return albumPalette;
    }

    /** {@return whether a real cover colour is available for the auto swatch} */
    static boolean hasExtractedPalette() {
        return extracted;
    }

    /** Seeds the palette from pixels; used by tests. */
    static void setPaletteFromPixels(int[] pixels) {
        albumPalette = LyricsShareCardRenderer.extractPaletteFromPixels(pixels);
        extracted = albumPalette != LyricsShareCardRenderer.CardPalette.DEFAULT;
    }

    /** Resets to the white default; used by tests. */
    static void resetForTests() {
        albumPalette = LyricsShareCardRenderer.CardPalette.DEFAULT;
        extracted = false;
    }

    /** Samples the current cover. Keeps the last palette when no artwork is available. */
    public static void refresh() {
        Utils.runOnMainThread(() -> {
            final Bitmap artwork = LyricsManager.getInstance().getCurrentArtworkBitmap();
            Utils.runOnBackgroundThread(() -> {
                if (artwork == null || artwork.isRecycled()
                        || artwork.getWidth() <= 0 || artwork.getHeight() <= 0) {
                    return;
                }
                final LyricsShareCardRenderer.CardPalette extractedPalette =
                        LyricsShareCardRenderer.extractPaletteFromBitmap(artwork);
                if (extractedPalette == LyricsShareCardRenderer.CardPalette.DEFAULT) {
                    return;
                }
                if (extractedPalette != albumPalette) {
                    albumPalette = extractedPalette;
                    extracted = true;
                    Utils.runOnMainThread(() -> {
                        LyricsBackgroundStyle.notifyStyleChanged();
                        PlayerLiveLyricsView.onTextColorPaletteChanged();
                    });
                }
            });
        });
    }
}
