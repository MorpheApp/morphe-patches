/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.PreferenceManager;
import android.util.AttributeSet;

import app.morphe.extension.shared.settings.preference.BooleanSettingPreference;

/**
 * Switch with a summary for each state, from the strings of its key that end with
 * {@code _summary_on} and {@code _summary_off}.
 */
@SuppressWarnings({"unused", "deprecation"})
public final class CrossfadeOptionPreference extends BooleanSettingPreference {

    public CrossfadeOptionPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onAttachedToHierarchy(PreferenceManager preferenceManager) {
        super.onAttachedToHierarchy(preferenceManager);
        setSummaryOn(str(getKey() + "_summary_on"));
        setSummaryOff(str(getKey() + "_summary_off"));
    }
}
