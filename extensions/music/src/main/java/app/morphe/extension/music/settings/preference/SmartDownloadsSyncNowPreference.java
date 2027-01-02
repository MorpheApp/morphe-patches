/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7246
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.util.AttributeSet;

import app.morphe.extension.music.patches.smartdownloads.sync.SmartSyncManager;

/**
 * Makes a cloud backup of Smart downloads, and shows when the last one was made.
 */
@SuppressWarnings({"deprecation", "unused"})
public class SmartDownloadsSyncNowPreference extends SmartDownloadsCloudPreference {

    public SmartDownloadsSyncNowPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void updateUI() {
        super.updateUI();
        setSummary(str("morphe_music_smart_downloads_sync_now_summary")
                + "\n" + SmartSyncManager.getLastBackupText());
    }

    @Override
    protected void onClick() {
        super.onClick();
        SmartSyncManager.backUpNow(getContext());
    }
}
