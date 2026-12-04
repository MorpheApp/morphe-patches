/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.app.AlertDialog;
import android.content.Context;
import android.preference.ListPreference;
import android.text.InputType;
import android.util.AttributeSet;
import android.widget.EditText;
import android.widget.Toast;

import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsManager;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;

/**
 * List preference with custom input validation enforcing the minimum smart cache song cap.
 */
@SuppressWarnings({"deprecation", "unused"})
public class MaxSmartDownloadsPreference extends ListPreference {

    private static final String CUSTOM_VALUE = "custom";

    public MaxSmartDownloadsPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onDialogClosed(final boolean positiveResult) {
        super.onDialogClosed(positiveResult);
        if (!positiveResult) return;

        String value = getValue();
        if (CUSTOM_VALUE.equals(value)) {
            showCustomInputDialog();
        } else {
            try {
                final int parsed = Math.max(SmartDownloadsManager.MIN_CAPACITY, Integer.parseInt(value));
                Settings.SMART_DOWNLOADS_MAX_SONGS.save(String.valueOf(parsed));
            } catch (NumberFormatException ex) {
                Logger.printDebug(() -> "MaxSmartDownloadsPreference: invalid preset value: " + value, ex);
            }
        }
    }

    private void showCustomInputDialog() {
        Context context = getContext();
        EditText input = new EditText(context);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setText(String.valueOf(SmartDownloadsManager.getMaxCapacity()));

        new AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(getTitle())
                .setMessage(str("morphe_smart_downloads_custom_songs_msg", SmartDownloadsManager.MIN_CAPACITY))
                .setView(input)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    try {
                        int val = Integer.parseInt(input.getText().toString().trim());
                        if (val < SmartDownloadsManager.MIN_CAPACITY) {
                            Toast.makeText(context,
                                    str("morphe_smart_downloads_min_songs_toast", SmartDownloadsManager.MIN_CAPACITY),
                                    Toast.LENGTH_SHORT).show();
                            val = SmartDownloadsManager.MIN_CAPACITY;
                        }
                        Settings.SMART_DOWNLOADS_MAX_SONGS.save(String.valueOf(val));
                        setSummary(str("morphe_smart_downloads_songs_summary", val));
                    } catch (NumberFormatException ex) {
                        Logger.printDebug(() -> "MaxSmartDownloadsPreference: invalid custom input", ex);
                        Toast.makeText(context, str("morphe_smart_downloads_invalid_number"), Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}
