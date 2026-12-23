/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

import app.morphe.extension.shared.Logger;

/**
 * Preference that shows a dialog of the settings screen when it is tapped.
 */
@SuppressWarnings("deprecation")
abstract class SettingsFragmentPreference extends Preference {

    {
        setOnPreferenceClickListener(preference -> {
            try {
                AbstractPreferenceFragment fragment = AbstractPreferenceFragment.instance.get();
                if (fragment != null) {
                    showDialog(fragment);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "onPreferenceClick failure", ex);
            }
            return true;
        });
    }

    SettingsFragmentPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    SettingsFragmentPreference(Context context) {
        super(context);
    }

    protected abstract void showDialog(AbstractPreferenceFragment fragment);
}
