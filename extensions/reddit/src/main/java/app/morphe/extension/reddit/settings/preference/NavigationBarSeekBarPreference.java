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
@SuppressWarnings({"deprecation", "unused"})
public final class NavigationBarSeekBarPreference extends SeekBarSettingPreference {

    private final IntegerSetting setting;
    @Nullable
    private GlassNavigationBarPreview preview;
    private int lastPreviewValue = Integer.MIN_VALUE;

    public NavigationBarSeekBarPreference(Context context, IntegerSetting setting) {
        super(context, setting);
        this.setting = setting;
    }

    @Nullable
    @Override
    protected View onCreateDialogHeader(Context context, int value) {
        if (!GlassNavigationBarPreview.isSupported()) {
            preview = null;
            return null;
        }
        GlassNavigationBarPreview view = new GlassNavigationBarPreview(context);
        view.setOverride(setting, value);
        view.refresh();
        preview = view;
        lastPreviewValue = value;
        return view;
    }

    @Override
    protected void onPendingValueChanged(int value) {
        if (preview != null && lastPreviewValue != value) {
            lastPreviewValue = value;
            preview.setOverride(setting, value);
            preview.refresh();
        }
    }
}
