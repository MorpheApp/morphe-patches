/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import android.content.Context;

import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.settings.preference.ResettableEditTextPreference;

@SuppressWarnings({"deprecation", "unused"})
public class StringSettingPreference extends ResettableEditTextPreference {

    public StringSettingPreference(Context context, StringSetting setting) {
        super(context);
        SettingTexts.apply(this, setting);

        setKey(setting.key);
        setSetting(setting);
    }
}
