/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.settings.preference;

import android.app.Activity;
import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

import app.morphe.extension.youtube.patches.liquidglass.SeekbarStudio;
import app.morphe.extension.youtube.patches.liquidglass.ShortsSeekbarSettings;

/**
 * Opens the interactive Shorts seekbar Y-axis positioner from Shorts player settings.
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
        ShortsSeekbarSettings.ensureLoaded(context);
        setSummary(ShortsSeekbarSettings.buildSummary());
    }

    @Override
    protected void onClick() {
        Context context = getContext();
        if (context instanceof Activity activity) {
            ShortsSeekbarSettings.ensureLoaded(activity);
            SeekbarStudio.show(activity, () -> setSummary(ShortsSeekbarSettings.buildSummary()));
        }
    }
}
