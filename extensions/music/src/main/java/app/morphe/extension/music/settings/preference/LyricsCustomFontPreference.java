/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.preference.Preference;
import android.util.AttributeSet;
import android.view.WindowManager;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.concurrent.atomic.AtomicBoolean;

import app.morphe.extension.music.patches.lyrics.ui.LyricsFontManager;
import app.morphe.extension.music.patches.lyrics.ui.LyricsFontManager.FontImportResult;
import app.morphe.extension.music.patches.lyrics.ui.LyricsPanelInstaller;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.utils.ActivityUtils;
import app.morphe.extension.shared.utils.DocumentPicker;

/**
 * Preference row in the Lyrics Display section allowing the user to upload a custom
 * {@code .ttf} / {@code .otf} font file (e.g., SF Pro Bold, Inter Bold, Inter ExtraBold)
 * or revert to the default font without restarting the app.
 */
@SuppressWarnings({"unused", "deprecation"})
public class LyricsCustomFontPreference extends Preference {

    public static final int PICK_FONT_REQUEST_CODE = 0xC025;

    private static final AtomicBoolean IMPORT_IN_FLIGHT = new AtomicBoolean(false);
    private static WeakReference<LyricsCustomFontPreference> shownPreference = new WeakReference<>(null);
    private boolean dialogOpen;

    public LyricsCustomFontPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        initialize();
    }

    private void initialize() {
        shownPreference = new WeakReference<>(this);
        setTitle(str("morphe_music_lyrics_custom_font_title"));
        updateSummary();
        setOnPreferenceClickListener(preference -> {
            showFontDialog(getContext());
            return true;
        });
    }

    public void updateSummary() {
        String activeName = LyricsFontManager.activeFontSummaryName();
        setSummary(activeName.isEmpty()
                ? str("morphe_music_lyrics_custom_font_summary_default")
                : str("morphe_music_lyrics_custom_font_summary_active", activeName));
    }

    private void showFontDialog(Context context) {
        if (dialogOpen || !ActivityUtils.canShowDialog(context)) {
            return;
        }
        boolean hasActiveFont = !LyricsFontManager.activeFontSummaryName().isEmpty();
        dialogOpen = true;
        Context appContext = context.getApplicationContext();
        CustomDialog customDialog = new CustomDialog.Builder(context)
                .setTitle(str("morphe_music_lyrics_custom_font_title"))
                .setMessage(str("morphe_music_lyrics_custom_font_dialog_message"))
                .setOkButton(str("morphe_music_lyrics_custom_font_choose"), this::openPicker)
                .setCancelButton()
                .setNeutralButton(hasActiveFont ? str("morphe_music_lyrics_custom_font_reset") : null,
                        hasActiveFont ? () -> Utils.runOnBackgroundThread(() -> {
                            LyricsFontManager.clearCustomFont(appContext);
                            Utils.runOnMainThread(() -> {
                                updateSummary();
                                LyricsPreviewPreference.refreshOpenPreviews();
                                LyricsPanelInstaller.onCustomFontLoaded();
                                Utils.showToastShort(str("morphe_music_lyrics_custom_font_cleared"));
                            });
                        }) : null)
                .build();
        customDialog.getDialog().setOnDismissListener(d -> dialogOpen = false);
        try {
            customDialog.show();
        } catch (WindowManager.BadTokenException ex) {
            dialogOpen = false;
            Logger.printDebug(() -> "Could not show custom font dialog", ex);
        } catch (RuntimeException ex) {
            dialogOpen = false;
            throw ex;
        }
    }

    private void openPicker() {
        // The SFNT header of the file is checked on import.
        DocumentPicker.open(PICK_FONT_REQUEST_CODE, DocumentPicker.MIME_TYPE_ANY);
    }

    /** Handles the result of {@link DocumentPicker} from {@link MusicPreferenceFragment}. */
    public static void handleActivityResult(@Nullable Context context, int resultCode, @Nullable Intent data) {
        try {
            Uri uri = DocumentPicker.getPickedFile(resultCode, data);
            if (context == null || uri == null) {
                return;
            }
            if (!IMPORT_IN_FLIGHT.compareAndSet(false, true)) {
                return;
            }
            Context appContext = context.getApplicationContext();
            Utils.runOnBackgroundThread(() -> {
                try {
                    String fileName = DocumentPicker.getFileName(appContext, uri);
                    FontImportResult result = LyricsFontManager.importFontFile(appContext, uri, fileName);
                    Utils.runOnMainThread(() -> {
                        if (!result.success()) {
                            Utils.showToastLong(str("morphe_music_lyrics_custom_font_invalid"));
                            return;
                        }
                        LyricsCustomFontPreference pref = shownPreference.get();
                        if (pref != null) {
                            pref.updateSummary();
                        }
                        LyricsPreviewPreference.refreshOpenPreviews();
                        LyricsPanelInstaller.onCustomFontLoaded();
                        Utils.showToastShort(str("morphe_music_lyrics_custom_font_applied", result.displayLabel()));
                    });
                } catch (Exception ex) {
                    Logger.printException(() -> "LyricsCustomFontPreference background import failure", ex);
                    Utils.runOnMainThread(() -> Utils.showToastLong(str("morphe_music_lyrics_custom_font_invalid")));
                } finally {
                    IMPORT_IN_FLIGHT.set(false);
                }
            });
        } catch (Exception ex) {
            IMPORT_IN_FLIGHT.set(false);
            Logger.printException(() -> "LyricsCustomFontPreference.handleActivityResult failure", ex);
        }
    }
}
