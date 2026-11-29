/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.SwitchPreference;

import app.morphe.extension.reddit.patches.HideNavigationButtonsPatch;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.settings.preference.SettingPreference;

/**
 * Moves the You tab between the navigation bar and the Home top bar.
 * Shows the same setting as {@link NavigationBarTabsPreference}, which refreshes this preference.
 */
@SuppressWarnings("deprecation")
public final class NavigationProfileButtonPreference extends SwitchPreference implements SettingPreference {

    public static final String KEY = "morphe_navigation_bar_profile_button";

    public NavigationProfileButtonPreference(Context context) {
        super(context);

        setKey(KEY);
        setPersistent(false);
        setTitle(str("morphe_navigation_bar_profile_button_title"));
        setSummaryOn(str("morphe_navigation_bar_profile_button_summary_on"));
        setSummaryOff(str("morphe_navigation_bar_profile_button_summary_off"));
        updateFromSetting();
        setOnPreferenceChangeListener((preference, newValue) -> {
            HideNavigationButtonsPatch.setTabRemoved(HideNavigationButtonsPatch.TAB_PROFILE, (Boolean) newValue);
            AbstractPreferenceFragment.setRestartNeeded();
            return true;
        });
    }

    @Override
    public void updateFromSetting() {
        setChecked(HideNavigationButtonsPatch.isTabRemoved(HideNavigationButtonsPatch.TAB_PROFILE));
    }
}
