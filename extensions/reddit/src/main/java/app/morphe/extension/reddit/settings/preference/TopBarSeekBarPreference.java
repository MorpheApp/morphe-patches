/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7381
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import android.content.Context;

import androidx.annotation.Nullable;

import app.morphe.extension.reddit.patches.TopBarPreview;
import app.morphe.extension.reddit.patches.TopBarPreview.Scene;
import app.morphe.extension.shared.settings.IntegerSetting;

/**
 * Slider for top bar settings that previews changes live inside the dialog.
 */
@SuppressWarnings("deprecation")
public final class TopBarSeekBarPreference extends PreviewSeekBarPreference<TopBarPreview> {

    public TopBarSeekBarPreference(Context context, IntegerSetting setting) {
        super(context, setting);
    }

    @Nullable
    @Override
    protected TopBarPreview createPreview(Context context) {
        return new TopBarPreview(context, Scene.HOME);
    }

    @Override
    protected void setPendingValue(TopBarPreview preview, IntegerSetting setting, int value) {
        preview.setPendingValue(setting, value);
    }
}
