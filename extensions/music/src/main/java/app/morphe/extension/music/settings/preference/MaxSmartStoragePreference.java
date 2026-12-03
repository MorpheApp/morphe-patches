package app.morphe.extension.music.settings.preference;

import android.app.AlertDialog;
import android.content.Context;
import android.preference.ListPreference;
import android.text.InputType;
import android.util.AttributeSet;
import android.widget.EditText;
import android.widget.Toast;

import app.morphe.extension.music.patches.smartdownloads.SmartCleanupEngine;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsManager;
import app.morphe.extension.music.settings.Settings;

@SuppressWarnings({"deprecation", "unused"})
public class MaxSmartStoragePreference extends ListPreference {

    public MaxSmartStoragePreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onDialogClosed(boolean positiveResult) {
        super.onDialogClosed(positiveResult);
        if (!positiveResult) return;

        String value = getValue();
        if ("custom".equals(value)) {
            showCustomStorageDialog();
        } else {
            try {
                int mb = Math.max(SmartCleanupEngine.MIN_STORAGE_MB, Integer.parseInt(value));
                Settings.SMART_DOWNLOADS_MAX_STORAGE_MB.save(String.valueOf(mb));
            } catch (NumberFormatException ignored) {
            }
        }
    }

    private void showCustomStorageDialog() {
        Context context = getContext();
        EditText input = new EditText(context);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setText(String.valueOf(SmartDownloadsManager.getMaxStorageBytes() / (1024L * 1024L)));

        new AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(getTitle())
                .setMessage("Enter max cache storage in MB (minimum 250 MB):")
                .setView(input)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    try {
                        int val = Integer.parseInt(input.getText().toString().trim());
                        if (val < SmartCleanupEngine.MIN_STORAGE_MB) {
                            Toast.makeText(context, "Minimum is 250 MB", Toast.LENGTH_SHORT).show();
                            val = SmartCleanupEngine.MIN_STORAGE_MB;
                        }
                        Settings.SMART_DOWNLOADS_MAX_STORAGE_MB.save(String.valueOf(val));
                        setSummary(val + " MB");
                    } catch (NumberFormatException ex) {
                        Toast.makeText(context, "Invalid number", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}
