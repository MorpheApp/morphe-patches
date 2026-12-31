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

import app.morphe.extension.shared.settings.IntegerSetting;

/**
 * Base slider preference that previews changes live inside the dialog header.
 */
@SuppressWarnings("deprecation")
abstract class PreviewSeekBarPreference<V extends View> extends SeekBarSettingPreference {

    private final IntegerSetting setting;

    PreviewSeekBarPreference(Context context, IntegerSetting setting) {
        super(context, setting);
        this.setting = setting;
    }

    @Nullable
    protected abstract V createPreview(Context context);

    protected abstract void setPendingValue(V preview, IntegerSetting setting, int value);

    @Nullable
    @Override
    protected final View createDialogHeader(Context context) {
        return createPreview(context);
    }

    @SuppressWarnings("unchecked")
    @Override
    protected final void updateDialogHeader(View header, int value) {
        setPendingValue((V) header, setting, value);
    }
}
