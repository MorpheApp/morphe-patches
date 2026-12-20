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

import app.morphe.extension.youtube.patches.liquidglass.ShortsLikePhotoSettings;
import app.morphe.extension.youtube.patches.liquidglass.ShortsLikePhotoStudio;

/**
 * Opens the interactive Shorts custom liked-heart photo picker from Shorts player settings.
 */
@SuppressWarnings({"unused", "deprecation"})
public class ShortsLikePhotoPreference extends Preference {

    public ShortsLikePhotoPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        initialize(context);
    }

    public ShortsLikePhotoPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        initialize(context);
    }

    public ShortsLikePhotoPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        initialize(context);
    }

    public ShortsLikePhotoPreference(Context context) {
        super(context);
        initialize(context);
    }

    private void initialize(Context context) {
        ShortsLikePhotoSettings.ensureLoaded(context);
        setSummary(ShortsLikePhotoSettings.buildSummary(context));
    }

    @Override
    protected void onClick() {
        Context context = getContext();
        if (context instanceof Activity activity) {
            ShortsLikePhotoSettings.ensureLoaded(activity);
            ShortsLikePhotoStudio.show(activity, () -> setSummary(ShortsLikePhotoSettings.buildSummary(activity)));
        }
    }
}
