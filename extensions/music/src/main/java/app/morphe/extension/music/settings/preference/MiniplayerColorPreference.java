/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7091
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import android.content.Context;
import android.util.AttributeSet;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.settings.preference.ColorListPreference;

/**
 * Color of the miniplayer. Choosing the custom color opens its color picker.
 */
@SuppressWarnings("unused")
public class MiniplayerColorPreference extends ColorListPreference {

    public MiniplayerColorPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected StringSetting getCustomColorSetting() {
        return Settings.CUSTOM_MINIPLAYER_COLOR_VALUE;
    }
}
