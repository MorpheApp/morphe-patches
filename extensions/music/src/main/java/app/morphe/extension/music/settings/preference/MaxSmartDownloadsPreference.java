/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5782
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.preference.ListPreference;
import android.text.InputType;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.TextView;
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
    protected void onClick() {
        Context context = getContext();
        CharSequence[] entries = getEntries();
        CharSequence[] entryValues = getEntryValues();
        if (entries == null || entryValues == null || entries.length == 0) {
            return;
        }

        int checkedIndex = findIndexOfValue(Settings.SMART_DOWNLOADS_MAX_SONGS.get());
        if (checkedIndex < 0) {
            checkedIndex = entries.length - 1;
        }

        ArrayAdapter<CharSequence> adapter = new ArrayAdapter<>(
                context, android.R.layout.select_dialog_singlechoice, entries) {
            @Override
            public View getView(final int position, View convertView, ViewGroup parent) {
                View view = super.getView(position, convertView, parent);
                if (view instanceof TextView tv) {
                    tv.setTextColor(Color.WHITE);
                }
                return view;
            }
        };

        new AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(getTitle())
                .setSingleChoiceItems(adapter, checkedIndex, (dialog, which) -> {
                    dialog.dismiss();
                    if (which < 0 || which >= entryValues.length) return;
                    String selected = entryValues[which].toString();
                    if (CUSTOM_VALUE.equals(selected)) {
                        showCustomInputDialog();
                    } else {
                        try {
                            final int parsed = Math.max(SmartDownloadsManager.MIN_CAPACITY, Integer.parseInt(selected));
                            String strVal = String.valueOf(parsed);
                            setValue(strVal);
                            Settings.SMART_DOWNLOADS_MAX_SONGS.save(strVal);
                            setSummary(entries[which]);
                        } catch (NumberFormatException ex) {
                            Logger.printDebug(() -> "MaxSmartDownloadsPreference: invalid preset value: " + selected, ex);
                        }
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void showCustomInputDialog() {
        Context context = getContext();
        EditText input = new EditText(context);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setTextColor(Color.WHITE);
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
                        String strVal = String.valueOf(val);
                        setValue(CUSTOM_VALUE);
                        Settings.SMART_DOWNLOADS_MAX_SONGS.save(strVal);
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
