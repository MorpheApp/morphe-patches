/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5717
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.Preference;
import android.preference.PreferenceManager;

import app.morphe.extension.reddit.patches.ThemeColorPreset;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.settings.preference.SettingsChangeListener;

/**
 * Sets the theme background and accent settings to Material You colors from the wallpaper.
 */
@SuppressWarnings("deprecation")
public final class ThemeWallpaperPreference extends Preference {

    private static final String KEY = "morphe_theme_wallpaper";

    private final SettingsChangeListener listener = new SettingsChangeListener(this::updateSummary);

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
        listener.register();
    }

    @Override
    protected void onPrepareForRemoval() {
        super.onPrepareForRemoval();
        listener.unregister();
    }

    @Override
    protected void onClick() {
        try {
            if (!ThemeColorPreset.WALLPAPER.matches()) {
                ThemeColorPreset.WALLPAPER.apply();
                AbstractPreferenceFragment.setRestartNeeded();
            }
            Utils.showToastShort(str(KEY + "_applied"));
        } catch (Exception ex) {
            Logger.printException(() -> "onClick failure", ex);
        }
    }

    private void updateSummary() {
        setSummary(str(ThemeColorPreset.WALLPAPER.matches() ? KEY + "_summary_on" : KEY + "_summary_off"));
    }
}
