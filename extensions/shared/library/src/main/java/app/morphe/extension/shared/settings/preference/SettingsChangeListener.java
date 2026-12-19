/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import android.content.SharedPreferences;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;

/**
 * Updates a preference when any setting changes, while the preference is shown.
 * The preferences keep it in a field, as the shared preferences keep their listeners weakly.
 */
public final class SettingsChangeListener implements SharedPreferences.OnSharedPreferenceChangeListener {

    private final Runnable update;

    public SettingsChangeListener(Runnable update) {
        this.update = update;
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
        // This can run before the settings fragment updates the settings,
        // so the update runs after all the other listeners.
        Utils.runOnMainThread(update);
    }

    /**
     * Call when the preference is attached to the hierarchy.
     */
    public void register() {
        Setting.preferences.preferences.registerOnSharedPreferenceChangeListener(this);
    }

    /**
     * Call when the preference is removed.
     */
    public void unregister() {
        Setting.preferences.preferences.unregisterOnSharedPreferenceChangeListener(this);
    }
}
