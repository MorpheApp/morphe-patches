/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5782
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.settings.preference;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.util.AttributeSet;

import androidx.annotation.Nullable;

import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsDashboard;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsManager;
import app.morphe.extension.shared.Utils;

@SuppressWarnings({"deprecation", "unused"})
public class SmartDownloadsStatusPreference extends SmartDownloadsPreference {

    public SmartDownloadsStatusPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onSmartDownloadsEnabled() {
        SmartDownloadsManager manager = SmartDownloadsManager.getInstance();
        manager.resumePendingQueue();
        setSummary(manager.getStatusSummary());
    }

    @Override
    protected void onClick() {
        super.onClick();
        setSummary(SmartDownloadsManager.getInstance().getStatusSummary());
        Activity activity = unwrapActivity(getContext());
        if (activity == null) activity = Utils.getActivity();
        if (activity != null && !activity.isFinishing() && !activity.isDestroyed()) {
            SmartDownloadsDashboard.show(activity);
        }
    }

    @Nullable
    private static Activity unwrapActivity(@Nullable Context context) {
        while (context instanceof ContextWrapper wrapper) {
            if (context instanceof Activity activity) return activity;
            context = wrapper.getBaseContext();
        }
        return null;
    }
}
