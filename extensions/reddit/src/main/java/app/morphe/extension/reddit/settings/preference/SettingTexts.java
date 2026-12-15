/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.preference.Preference;

import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.settings.Setting;

/**
 * Texts of the preferences of a setting that are made in code, named after the key of the setting.
 */
@SuppressWarnings("deprecation")
final class SettingTexts {

    private SettingTexts() {
    }

    /**
     * Sets the title of the preference, and its summary if the setting has one.
     *
     * @return If the setting has a summary.
     */
    static boolean apply(Preference preference, Setting<?> setting) {
        preference.setTitle(str(setting.key + "_title"));
        String summaryKey = setting.key + "_summary";
        if (ResourceUtils.getStringIdentifier(summaryKey) == 0) {
            return false;
        }
        preference.setSummary(str(summaryKey));
        return true;
    }
}
