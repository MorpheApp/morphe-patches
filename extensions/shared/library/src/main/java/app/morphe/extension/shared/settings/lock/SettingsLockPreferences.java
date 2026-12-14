/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.settings.lock;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.preference.Preference;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.settings.preference.SettingPreference;

/**
 * Shared UI helpers for Settings Lock preference widgets.
 */
@SuppressWarnings("deprecation")
final class SettingsLockPreferences {

    private static final String[] REFRESH_KEYS = {
            SharedSettings.SETTINGS_LOCK_SCOPE.key,
            SharedSettings.SETTINGS_LOCK_METHOD.key,
            SharedSettings.SETTINGS_LOCK_DELAY_SECONDS.key,
            SettingsLockManager.PREF_KEY_SET_PIN,
            SettingsLockManager.PREF_KEY_MANAGE_KEYS,
            SettingsLockManager.PREF_KEY_LOCK_NOW
    };

    private SettingsLockPreferences() {
    }

    @Nullable
    static Activity resolveActivity(@Nullable Context context) {
        AbstractPreferenceFragment fragment = AbstractPreferenceFragment.instance.get();
        if (fragment != null) {
            Activity activity = fragment.getActivity();
            if (activity != null) {
                return activity;
            }
        }
        Context current = context;
        while (current instanceof ContextWrapper wrapper) {
            if (current instanceof Activity activity) {
                return activity;
            }
            current = wrapper.getBaseContext();
        }
        return null;
    }

    static void refreshAll() {
        AbstractPreferenceFragment fragment = AbstractPreferenceFragment.instance.get();
        if (fragment == null) {
            return;
        }
        for (String key : REFRESH_KEYS) {
            Preference pref = fragment.findPreference(key);
            if (pref instanceof SettingPreference settingPref) {
                settingPref.updateFromSetting();
            }
        }
    }
}
