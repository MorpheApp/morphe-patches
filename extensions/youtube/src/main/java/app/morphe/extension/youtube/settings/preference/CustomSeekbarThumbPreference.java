/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4494
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.content.Intent;
import android.preference.Preference;
import android.util.AttributeSet;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.utils.DocumentPicker;
import app.morphe.extension.youtube.patches.CustomSeekbarThumbPatch;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Picks the custom seekbar thumb image and shows the name of the picked file.
 */
@SuppressWarnings({"unused", "deprecation"})
public class CustomSeekbarThumbPreference extends Preference {

    public static final int PICK_THUMB_REQUEST_CODE = 0xC002;

    private static WeakReference<CustomSeekbarThumbPreference> shownPreference = new WeakReference<>(null);

    public CustomSeekbarThumbPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        initialize();
    }

    private void initialize() {
        shownPreference = new WeakReference<>(this);
        updateSummary();
        setOnPreferenceClickListener(preference -> {
            DocumentPicker.open(PICK_THUMB_REQUEST_CODE, "image/*");
            return true;
        });
    }

    private void updateSummary() {
        String fileName = Settings.CUSTOM_SEEKBAR_THUMB_FILE.get();
        setSummary(fileName.isEmpty()
                ? str("morphe_custom_seekbar_thumb_file_summary")
                : fileName);
    }

    /**
     * Called by the settings fragment with the result of the file picker.
     */
    public static void handleActivityResult(Context context, int resultCode, @Nullable Intent data) {
        try {
            DocumentPicker.importPickedFile(context, resultCode, data,
                    (appContext, uri, fileName) -> fileName != null
                            && CustomSeekbarThumbPatch.importThumbFile(appContext, uri),
                    fileName -> {
                        Settings.CUSTOM_SEEKBAR_THUMB_FILE.save(fileName);
                        AbstractPreferenceFragment.keepWhenDiscarded(Settings.CUSTOM_SEEKBAR_THUMB_FILE);

                        CustomSeekbarThumbPreference preference = shownPreference.get();
                        if (preference != null) {
                            preference.updateSummary();
                        }

                        CustomSeekbarThumbPatch.reloadThumb();
                    },
                    str("morphe_custom_seekbar_thumb_file_invalid"));
        } catch (Exception ex) {
            Logger.printException(() -> "handleActivityResult failure", ex);
        }
    }
}
