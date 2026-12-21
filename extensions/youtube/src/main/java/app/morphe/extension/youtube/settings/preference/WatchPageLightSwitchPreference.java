/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6834
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import android.content.Context;
import android.util.AttributeSet;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.preference.BooleanSettingPreference;
import app.morphe.extension.youtube.settings.Settings;

/**
 * The switch of Enhanced Ambient mode or of the watch page ambient colors. Both light the watch page,
 * so turning one on turns the other off.
 */
@SuppressWarnings({"deprecation", "unused"})
public class WatchPageLightSwitchPreference extends BooleanSettingPreference {

    public WatchPageLightSwitchPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public WatchPageLightSwitchPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public WatchPageLightSwitchPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public WatchPageLightSwitchPreference(Context context) {
        super(context);
    }

    @Override
    protected boolean persistBoolean(boolean value) {
        BooleanSetting setting = getSetting();
        final boolean wasOn = setting != null && setting.get();
        final boolean persisted = super.persistBoolean(value);

        // Only once the user turned it on, and not when the preference shows the setting.
        BooleanSetting other = otherSetting(setting);
        if (!wasOn && setting != null && setting.get() && other != null && other.get()) {
            // The settings fragment shows the change.
            other.save(false);
        }
        return persisted;
    }

    @Nullable
    private static BooleanSetting otherSetting(@Nullable BooleanSetting setting) {
        if (setting == Settings.ENHANCED_AMBIENT_MODE) return Settings.WATCH_PAGE_AMBIENT_COLORS;
        if (setting == Settings.WATCH_PAGE_AMBIENT_COLORS) return Settings.ENHANCED_AMBIENT_MODE;
        return null;
    }
}
