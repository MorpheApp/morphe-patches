/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7246
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsManager;
import app.morphe.extension.music.patches.smartdownloads.sync.SmartSyncManager;
import app.morphe.extension.shared.Utils;

@SuppressWarnings({"deprecation", "unused"})
public class SmartDownloadsSyncNowPreference extends Preference {

    public SmartDownloadsSyncNowPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        setSummary(SmartSyncManager.getLastSyncSummary(context));
    }

    public SmartDownloadsSyncNowPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setSummary(SmartSyncManager.getLastSyncSummary(context));
    }

    public SmartDownloadsSyncNowPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        setSummary(SmartSyncManager.getLastSyncSummary(context));
    }

    public SmartDownloadsSyncNowPreference(Context context) {
        super(context);
        setSummary(SmartSyncManager.getLastSyncSummary(context));
    }

    @Override
    protected void onClick() {
        Utils.showToastShort(str("morphe_music_smart_downloads_sync_backing_up"));
        SmartDownloadsManager.getInstance().triggerCloudBackup(true, message -> {
            setSummary(SmartSyncManager.getLastSyncSummary(getContext()));
            Utils.showToastLong(message);
        });
    }
}
