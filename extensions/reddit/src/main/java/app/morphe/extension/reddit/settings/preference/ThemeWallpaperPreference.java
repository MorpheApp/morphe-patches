/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5717
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.Preference;
import android.preference.PreferenceManager;

import app.morphe.extension.reddit.patches.ThemePatch;
import app.morphe.extension.reddit.patches.ThemePatch.ThemeAccent;
import app.morphe.extension.reddit.patches.ThemePatch.ThemeBackground;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;

/**
 * Sets the theme background and accent settings to Material You colors from the wallpaper.
 */
@SuppressWarnings("deprecation")
public final class ThemeWallpaperPreference extends Preference {

    private static final String KEY = "morphe_theme_wallpaper";

    private final SharedPreferences.OnSharedPreferenceChangeListener listener =
            (sharedPreferences, key) -> updateSummary();

    public ThemeWallpaperPreference(Context context) {
        super(context);
        // Not a setting key, but the settings search needs one.
        setKey(KEY);
        setTitle(str(KEY + "_title"));
        setPersistent(false);
    }

    @Override
    protected void onAttachedToHierarchy(PreferenceManager preferenceManager) {
        super.onAttachedToHierarchy(preferenceManager);
        updateSummary();
        Setting.preferences.preferences.registerOnSharedPreferenceChangeListener(listener);
    }

    @Override
    protected void onPrepareForRemoval() {
        super.onPrepareForRemoval();
        Setting.preferences.preferences.unregisterOnSharedPreferenceChangeListener(listener);
    }

    @Override
    protected void onClick() {
        try {
            if (!matches()) {
                Settings.THEME_DARK.save(ThemeBackground.MATERIAL_YOU_NEUTRAL);
                Settings.THEME_DARK_SECONDARY.save(ThemeBackground.MATERIAL_YOU_SECONDARY);
                Settings.THEME_LIGHT.save(ThemeBackground.MATERIAL_YOU_NEUTRAL);
                Settings.THEME_LIGHT_SECONDARY.save(ThemeBackground.MATERIAL_YOU_SECONDARY);
                if (ThemePatch.isAccentSupported()) {
                    Settings.THEME_ACCENT.save(ThemeAccent.MATERIAL_YOU_PRIMARY);
                }
                AbstractPreferenceFragment.setRestartNeeded();
            }
            Utils.showToastShort(str(KEY + "_applied"));
        } catch (Exception ex) {
            Logger.printException(() -> "onClick failure", ex);
        }
    }

    private static boolean matches() {
        return Settings.THEME_DARK.get() == ThemeBackground.MATERIAL_YOU_NEUTRAL
                && Settings.THEME_DARK_SECONDARY.get() == ThemeBackground.MATERIAL_YOU_SECONDARY
                && Settings.THEME_LIGHT.get() == ThemeBackground.MATERIAL_YOU_NEUTRAL
                && Settings.THEME_LIGHT_SECONDARY.get() == ThemeBackground.MATERIAL_YOU_SECONDARY
                && (!ThemePatch.isAccentSupported()
                || Settings.THEME_ACCENT.get() == ThemeAccent.MATERIAL_YOU_PRIMARY);
    }

    private void updateSummary() {
        setSummary(str(matches() ? KEY + "_summary_on" : KEY + "_summary_off"));
    }
}
