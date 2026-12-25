/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5782
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.settings.preference;

import android.content.Context;
import android.util.AttributeSet;

import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsDashboard;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsManager;

/**
 * Shows the totals of Smart downloads, and opens its dashboard.
 */
@SuppressWarnings({"deprecation", "unused"})
public class SmartDownloadsStatusPreference extends SmartDownloadsPreference {

    public SmartDownloadsStatusPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onSmartDownloadsEnabled() {
        setSummary(SmartDownloadsManager.getInstance().getStatusSummary());
    }

    @Override
    protected void onClick() {
        super.onClick();
        SmartDownloadsDashboard.show(getContext(), this::onSmartDownloadsEnabled);
    }
}
