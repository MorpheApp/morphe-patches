/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7246
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.app.AlertDialog;
import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsManager;
import app.morphe.extension.shared.Utils;

@SuppressWarnings({"deprecation", "unused"})
public class SmartDownloadsRestoreNowPreference extends Preference {

    public SmartDownloadsRestoreNowPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public SmartDownloadsRestoreNowPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public SmartDownloadsRestoreNowPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public SmartDownloadsRestoreNowPreference(Context context) {
        super(context);
    }

    @Override
    protected void onClick() {
        Utils.showToastShort(str("morphe_music_smart_downloads_sync_restoring"));
        SmartDownloadsManager.getInstance().triggerCloudRestore(true, message -> {
            try {
                new AlertDialog.Builder(getContext())
                        .setTitle(str("morphe_music_smart_downloads_sync_welcome_title"))
                        .setMessage(message)
                        .setPositiveButton(android.R.string.ok, null)
                        .show();
            } catch (Exception ignored) {
                Utils.showToastLong(message);
            }
        });
    }
}
