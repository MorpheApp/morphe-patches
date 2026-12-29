/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7173
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.content.Intent;

import androidx.annotation.Nullable;

import app.morphe.extension.music.patches.lyrics.ui.LyricsFontManager;
import app.morphe.extension.music.patches.lyrics.ui.LyricsPanelInstaller;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.utils.DocumentPicker;

/**
 * Picks a {@code .ttf} or {@code .otf} font file for the lyrics panel or for fullscreen lyrics.
 * A picked font is used at once, without restarting the app.
 */
final class LyricsFontPicker {

    private static final int PICK_PANEL_FONT_REQUEST_CODE = 0xC025;
    private static final int PICK_FULLSCREEN_FONT_REQUEST_CODE = 0xC028;

    private LyricsFontPicker() {
    }

    static void open(boolean fullscreen) {
        // The header of the file is checked on import.
        DocumentPicker.open(fullscreen
                ? PICK_FULLSCREEN_FONT_REQUEST_CODE : PICK_PANEL_FONT_REQUEST_CODE, DocumentPicker.MIME_TYPE_ANY);
    }

    static void reset(Context context, boolean fullscreen) {
        Context appContext = context.getApplicationContext();
        Utils.runOnBackgroundThread(() -> {
            LyricsFontManager.clearCustomFont(appContext, fullscreen);
            Utils.runOnMainThread(() -> {
                LyricsPanelInstaller.onCustomFontLoaded();
                Utils.showToastShort(str("morphe_music_lyrics_custom_font_cleared"));
            });
        });
    }

    /**
     * Called by the settings fragment with the result of a file picker, which can be of another preference.
     */
    static void handleActivityResult(Context context, int requestCode, int resultCode, @Nullable Intent data) {
        if (requestCode != PICK_PANEL_FONT_REQUEST_CODE && requestCode != PICK_FULLSCREEN_FONT_REQUEST_CODE) {
            return;
        }
        final boolean fullscreen = requestCode == PICK_FULLSCREEN_FONT_REQUEST_CODE;
        DocumentPicker.importPickedFile(context, resultCode, data,
                (appContext, uri, fileName) ->
                        LyricsFontManager.importFontFile(appContext, uri, fileName, fullscreen),
                fileName -> {
                    LyricsPanelInstaller.onCustomFontLoaded();
                    Utils.showToastShort(str("morphe_music_lyrics_custom_font_applied",
                            LyricsFontManager.fontName(fullscreen)));
                },
                str("morphe_music_lyrics_custom_font_invalid"));
    }
}
