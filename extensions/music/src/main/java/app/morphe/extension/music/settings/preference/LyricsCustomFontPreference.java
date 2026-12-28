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
    public static final int PICK_FULLSCREEN_FONT_REQUEST_CODE = 0xC028;

    private static final AtomicBoolean IMPORT_IN_FLIGHT = new AtomicBoolean(false);
    @Nullable
    private static volatile Runnable pendingOnChanged;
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
        dialogOpen = true;
        showFontDialog(context, false, this::updateSummary, () -> dialogOpen = false);
    }

    /** Shows the font dialog for one surface slot; picking or resetting applies at once. */
    public static void showFontDialog(Context context, boolean fullscreenSlot,
                                      @Nullable Runnable onChanged, @Nullable Runnable onDismiss) {
        if (!ActivityUtils.canShowDialog(context)) {
            if (onDismiss != null) {
                onDismiss.run();
            }
            return;
        }
        boolean hasActiveFont = !LyricsFontManager.activeFontSummaryName(fullscreenSlot).isEmpty();
        Context appContext = context.getApplicationContext();
        CustomDialog customDialog = new CustomDialog.Builder(context)
                .setTitle(str("morphe_music_lyrics_custom_font_title"))
                .setMessage(str("morphe_music_lyrics_custom_font_dialog_message"))
                .setOkButton(str("morphe_music_lyrics_custom_font_choose"), () -> {
                    pendingOnChanged = onChanged;
                    DocumentPicker.open(fullscreenSlot
                                    ? PICK_FULLSCREEN_FONT_REQUEST_CODE : PICK_FONT_REQUEST_CODE,
                            DocumentPicker.MIME_TYPE_ANY);
                })
                .setCancelButton()
                .setNeutralButton(hasActiveFont ? str("morphe_music_lyrics_custom_font_reset") : null,
                        hasActiveFont ? () -> Utils.runOnBackgroundThread(() -> {
                            LyricsFontManager.clearCustomFont(appContext, fullscreenSlot);
                            Utils.runOnMainThread(() -> {
                                if (onChanged != null) {
                                    onChanged.run();
                                }
                                LyricsPanelInstaller.onCustomFontLoaded();
                                Utils.showToastShort(str("morphe_music_lyrics_custom_font_cleared"));
                            });
                        }) : null)
                .build();
        customDialog.getDialog().setOnDismissListener(d -> {
            if (onDismiss != null) {
                onDismiss.run();
            }
        });
        try {
            customDialog.show();
        } catch (WindowManager.BadTokenException ex) {
            if (onDismiss != null) {
                onDismiss.run();
            }
            Logger.printDebug(() -> "Could not show custom font dialog", ex);
        }
    }

    /** Opens the file picker directly, without a confirmation dialog, for one surface slot. */
    public static void startFontPick(boolean fullscreenSlot, @Nullable Runnable onChanged) {
        pendingOnChanged = onChanged;
        DocumentPicker.open(fullscreenSlot
                        ? PICK_FULLSCREEN_FONT_REQUEST_CODE : PICK_FONT_REQUEST_CODE,
                DocumentPicker.MIME_TYPE_ANY);
    }

    /** Resets the font of one surface slot at once, then runs {@code onChanged} on the main thread. */
    public static void resetFont(Context appContext, boolean fullscreenSlot,
                                 @Nullable Runnable onChanged) {
        Utils.runOnBackgroundThread(() -> {
            LyricsFontManager.clearCustomFont(appContext, fullscreenSlot);
            Utils.runOnMainThread(() -> {
                if (onChanged != null) {
                    onChanged.run();
                }
                LyricsPanelInstaller.onCustomFontLoaded();
                Utils.showToastShort(str("morphe_music_lyrics_custom_font_cleared"));
            });
        });
    }

    /** Handles the result of {@link DocumentPicker} from {@link MusicPreferenceFragment}. */
    public static void handleActivityResult(@Nullable Context context, int resultCode, @Nullable Intent data) {
        handleActivityResult(context, PICK_FONT_REQUEST_CODE, resultCode, data);
    }

    public static void handleActivityResult(@Nullable Context context, int requestCode,
                                            int resultCode, @Nullable Intent data) {
        final boolean fullscreenSlot = requestCode == PICK_FULLSCREEN_FONT_REQUEST_CODE;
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
                    FontImportResult result = LyricsFontManager.importFontFile(
                            appContext, uri, fileName, fullscreenSlot);
                    Utils.runOnMainThread(() -> {
                        if (!result.success()) {
                            pendingOnChanged = null;
                            Utils.showToastLong(str("morphe_music_lyrics_custom_font_invalid"));
                            return;
                        }
                        if (!fullscreenSlot) {
                            LyricsCustomFontPreference pref = shownPreference.get();
                            if (pref != null) {
                                pref.updateSummary();
                            }
                        }
                        Runnable changed = pendingOnChanged;
                        pendingOnChanged = null;
                        if (changed != null) {
                            changed.run();
                        }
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
