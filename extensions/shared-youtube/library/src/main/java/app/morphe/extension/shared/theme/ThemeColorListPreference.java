/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2524
 * https://github.com/MorpheApp/morphe-patches/pull/6551
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.theme;

import android.content.Context;
import android.util.AttributeSet;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.settings.preference.ColorListPreference;
import app.morphe.extension.shared.theme.ThemeColorPatch.ThemeColorDark;
import app.morphe.extension.shared.theme.ThemeColorPatch.ThemeColorLight;

/**
 * Shows the color of every background next to its name, the same way the app icons are shown.
 */
@SuppressWarnings({"unused", "deprecation"})
public class ThemeColorListPreference extends ColorListPreference {

    public ThemeColorListPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public ThemeColorListPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public ThemeColorListPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public ThemeColorListPreference(Context context) {
        super(context);
    }

    private boolean isDark() {
        return SharedYouTubeSettings.THEME_COLOR_DARK.key.equals(getKey());
    }

    @Override
    protected int getEntryColor(String value) {
        return ThemeColorPatch.getThemeColor(getContext(), isDark(), findIndexOfValue(value));
    }

    @Nullable
    @Override
    protected String getCustomColorKey(String value) {
        final boolean dark = isDark();
        final String custom = dark ? ThemeColorDark.CUSTOM.name() : ThemeColorLight.CUSTOM.name();
        if (!custom.equals(value)) {
            return null;
        }
        return dark
                ? SharedYouTubeSettings.THEME_COLOR_DARK_CUSTOM.key
                : SharedYouTubeSettings.THEME_COLOR_LIGHT_CUSTOM.key;
    }
}
