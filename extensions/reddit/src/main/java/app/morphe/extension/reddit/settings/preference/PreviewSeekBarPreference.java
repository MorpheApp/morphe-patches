/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7381
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import android.content.Context;
import android.view.View;

import androidx.annotation.Nullable;

import app.morphe.extension.reddit.patches.LivePreview;
import app.morphe.extension.reddit.settings.preference.LivePreviewPreference.PreviewFactory;
import app.morphe.extension.shared.settings.IntegerSetting;

/**
 * Slider with a {@link LivePreview} in its dialog, which shows the value that is not saved yet.
 */
@SuppressWarnings("deprecation")
public class PreviewSeekBarPreference extends SeekBarSettingPreference {

    private final IntegerSetting setting;
    @Nullable
    private final PreviewFactory factory;

    /**
     * @param factory Creates the preview, or null to show no preview.
     */
    public PreviewSeekBarPreference(Context context, IntegerSetting setting, @Nullable PreviewFactory factory) {
        super(context, setting);
        this.setting = setting;
        this.factory = factory;
    }

    @Nullable
    @Override
    protected final View createDialogHeader(Context context) {
        return factory == null ? null : factory.create(context);
    }

    @Override
    protected final void updateDialogHeader(View header, int value) {
        ((LivePreview) header).setPendingValue(setting, value);
    }
}
