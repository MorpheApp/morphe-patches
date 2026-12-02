/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5717
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import android.content.SharedPreferences;
import android.preference.Preference;
import android.preference.PreferenceGroup;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.EnumSetting;
import app.morphe.extension.shared.settings.Setting;

/**
 * Shows or hides a custom color picker row based on whether an enum setting is set to its custom value.
 */
@SuppressWarnings("deprecation")
public final class ThemeCustomColorRow {
    private final PreferenceGroup group;
    private final Preference picker;
    private final EnumSetting<?> setting;
    private final Enum<?> customValue;
    private boolean registered;
    // Strong reference required because SharedPreferences stores listeners weakly.
    private final SharedPreferences.OnSharedPreferenceChangeListener listener =
            (preferences, key) -> update();

    public ThemeCustomColorRow(PreferenceGroup group,
                               Preference picker,
                               EnumSetting<?> setting,
                               Enum<?> customValue) {
        this.group = group;
        this.picker = picker;
        this.setting = setting;
        this.customValue = customValue;
    }

    public void start() {
        update();
        if (!registered) {
            Setting.preferences.preferences.registerOnSharedPreferenceChangeListener(listener);
            registered = true;
        }
    }

    public void stop() {
        if (registered) {
            Setting.preferences.preferences.unregisterOnSharedPreferenceChangeListener(listener);
            registered = false;
        }
    }

    private void update() {
        try {
            boolean custom = setting.get() == customValue;
            boolean shown = group.findPreference(picker.getKey()) != null;
            if (custom && !shown) {
                group.addPreference(picker);
            } else if (!custom && shown) {
                group.removePreference(picker);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "update failure", ex);
        }
    }
}
