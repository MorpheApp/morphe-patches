/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import android.content.Context;

import app.morphe.extension.shared.settings.IntegerSetting;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;

/**
 * Slider for an integer setting that has a registered {@link SeekBarConfig}.
 */
@SuppressWarnings({"deprecation", "unused"})
public class SeekBarSettingPreference extends SeekBarPreference {
    public SeekBarSettingPreference(Context context, IntegerSetting setting) {
        super(context);
        SettingTexts.apply(this, setting);

        setKey(setting.key);
    }
}
