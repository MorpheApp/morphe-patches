/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import android.app.Activity;
import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.shortsseekbar.SeekbarStudio;
import app.morphe.extension.youtube.patches.shortsseekbar.ShortsSeekbarSettings;

/**
 * Opens the Shorts seekbar position dialog.
 */
@SuppressWarnings({"unused", "deprecation"})
public class ShortsSeekbarPositionPreference extends Preference {

    public ShortsSeekbarPositionPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        initialize(context);
    }

    public ShortsSeekbarPositionPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        initialize(context);
    }

    public ShortsSeekbarPositionPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        initialize(context);
    }

    public ShortsSeekbarPositionPreference(Context context) {
        super(context);
        initialize(context);
    }

    private void initialize(Context context) {
        updateSummary();
    }

    private void updateSummary() {
        setSummary(ShortsSeekbarSettings.buildSummary());
    }

    @Override
    protected void onClick() {
        Activity activity = Utils.findActivity(getContext());
        if (activity == null) {
            Logger.printException(() -> "No activity to show the dialog");
            return;
        }
        SeekbarStudio.show(activity, this::updateSummary);
    }
}
