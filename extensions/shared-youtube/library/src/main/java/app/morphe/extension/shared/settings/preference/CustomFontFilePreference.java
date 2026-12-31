/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3579
 * https://github.com/MorpheApp/morphe-patches/pull/3673
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.content.Intent;
import android.preference.Preference;
import android.util.AttributeSet;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.patches.CustomFontPatch;
import app.morphe.extension.shared.patches.CustomFontPatch.FontType;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.utils.DocumentPicker;

/**
 * Picks the custom font file and shows the name of the picked file.
 */
@SuppressWarnings({"unused", "deprecation"})
public class CustomFontFilePreference extends Preference {

    public static final int PICK_FONT_REQUEST_CODE = 0xC001;

    private static WeakReference<CustomFontFilePreference> shownPreference = new WeakReference<>(null);

    public CustomFontFilePreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        initialize();
    }

    private void initialize() {
        shownPreference = new WeakReference<>(this);
        updateSummary();
        setOnPreferenceClickListener(preference -> {
            openPicker();
            return true;
        });
    }

    private void updateSummary() {
        String fileName = SharedYouTubeSettings.CUSTOM_FONT_FILE.get();
        setSummary(fileName.isEmpty()
                ? str("morphe_custom_font_file_summary")
                : fileName);
    }

    static void openPicker() {
        DocumentPicker.open(PICK_FONT_REQUEST_CODE, DocumentPicker.MIME_TYPE_ANY);
    }

    /**
     * Called by the settings fragment with the result of the file picker.
     */
    public static void handleActivityResult(Context context, int resultCode, @Nullable Intent data) {
        try {
            DocumentPicker.importPickedFile(context, resultCode, data,
                    (appContext, uri, fileName) -> DocumentPicker.isFontFileName(fileName)
                            && CustomFontPatch.importFontFile(appContext, uri),
                    fileName -> {
                        // The font file can also be picked when the custom font is selected without a file.
                        SharedYouTubeSettings.CUSTOM_FONT_FILE.save(fileName);
                        AbstractPreferenceFragment.keepWhenDiscarded(SharedYouTubeSettings.CUSTOM_FONT_FILE);
                        SharedYouTubeSettings.CUSTOM_FONT_TYPE.save(FontType.CUSTOM);

                        CustomFontFilePreference preference = shownPreference.get();
                        if (preference != null) {
                            preference.updateSummary();
                        }

                        AbstractPreferenceFragment.setRestartNeeded();
                    },
                    str("morphe_custom_font_file_invalid"));
        } catch (Exception ex) {
            Logger.printException(() -> "handleActivityResult failure", ex);
        }
    }
}
