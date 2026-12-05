/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5782
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.settings.preference;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.Preference;
import android.preference.PreferenceManager;
import android.util.AttributeSet;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;

/**
 * A preference of Smart downloads that opens a dialog. It's disabled while Smart downloads is off,
 * so the tracks are not loaded and nothing runs.
 */
@SuppressWarnings("deprecation")
abstract class SmartDownloadsPreference extends Preference {

    private final SharedPreferences.OnSharedPreferenceChangeListener listener =
            // Runs after the settings fragment saved the change.
            (sharedPreferences, key) -> Utils.runOnMainThread(this::updateEnabled);

    SmartDownloadsPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected void onAttachedToHierarchy(PreferenceManager preferenceManager) {
        super.onAttachedToHierarchy(preferenceManager);
        updateEnabled();
        Setting.preferences.preferences.registerOnSharedPreferenceChangeListener(listener);
    }

    @Override
    protected void onPrepareForRemoval() {
        super.onPrepareForRemoval();
        Setting.preferences.preferences.unregisterOnSharedPreferenceChangeListener(listener);
    }

    private void updateEnabled() {
        final boolean enabled = Settings.SMART_DOWNLOADS.get();
        setEnabled(enabled);
        if (enabled) {
            onSmartDownloadsEnabled();
        }
    }

    /**
     * Called when the preference is shown or a setting changes while Smart downloads is on.
     */
    protected void onSmartDownloadsEnabled() {
    }
}
