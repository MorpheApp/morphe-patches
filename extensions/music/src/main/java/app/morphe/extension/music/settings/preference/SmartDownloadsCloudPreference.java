/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7246
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import android.content.Context;
import android.util.AttributeSet;

import app.morphe.extension.music.patches.smartdownloads.sync.SmartSyncManager;
import app.morphe.extension.shared.settings.preference.SelfUpdatingPreference;

/**
 * A preference of the cloud backup of Smart downloads. It's disabled while the cloud backup is off.
 */
@SuppressWarnings("deprecation")
abstract class SmartDownloadsCloudPreference extends SelfUpdatingPreference {

    SmartDownloadsCloudPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void updateUI() {
        setEnabled(SmartSyncManager.isEnabled());
    }
}
