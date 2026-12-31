/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6571
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import android.content.Context;

import androidx.annotation.Nullable;

import app.morphe.extension.reddit.patches.GlassNavigationBarPreview;
import app.morphe.extension.shared.settings.IntegerSetting;

/**
 * Slider for navigation bar settings that previews changes live inside the dialog.
 */
@SuppressWarnings("deprecation")
public final class NavigationBarSeekBarPreference extends PreviewSeekBarPreference<GlassNavigationBarPreview> {

    public NavigationBarSeekBarPreference(Context context, IntegerSetting setting) {
        super(context, setting);
    }

    @Nullable
    @Override
    protected GlassNavigationBarPreview createPreview(Context context) {
        return GlassNavigationBarPreview.isSupported()
                ? new GlassNavigationBarPreview(context)
                : null;
    }

    @Override
    protected void setPendingValue(GlassNavigationBarPreview preview, IntegerSetting setting, int value) {
        preview.setPendingValue(setting, value);
    }
}
