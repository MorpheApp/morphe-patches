/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6571
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import android.content.Context;
import android.view.View;

import androidx.annotation.Nullable;

import app.morphe.extension.reddit.patches.GlassNavigationBarPreview;
import app.morphe.extension.shared.settings.IntegerSetting;

/**
 * Slider for navigation bar settings that previews changes live inside the dialog.
 */
@SuppressWarnings("deprecation")
public final class NavigationBarSeekBarPreference extends SeekBarSettingPreference {

    private final IntegerSetting setting;

    public NavigationBarSeekBarPreference(Context context, IntegerSetting setting) {
        super(context, setting);
        this.setting = setting;
    }

    @Nullable
    @Override
    protected View createDialogHeader(Context context) {
        return GlassNavigationBarPreview.isSupported()
                ? new GlassNavigationBarPreview(context)
                : null;
    }

    @Override
    protected void updateDialogHeader(View header, int value) {
        ((GlassNavigationBarPreview) header).setPendingValue(setting, value);
    }
}
