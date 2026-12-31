/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7381
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import android.content.Context;

import androidx.annotation.Nullable;

import app.morphe.extension.reddit.patches.PostPreview;
import app.morphe.extension.reddit.patches.PostPreview.Scene;
import app.morphe.extension.shared.settings.IntegerSetting;

/**
 * Slider for post detail settings that previews changes live inside the dialog.
 */
@SuppressWarnings("deprecation")
public final class PostPreviewSeekBarPreference extends PreviewSeekBarPreference<PostPreview> {

    public PostPreviewSeekBarPreference(Context context, IntegerSetting setting) {
        super(context, setting);
    }

    @Nullable
    @Override
    protected PostPreview createPreview(Context context) {
        return new PostPreview(context, Scene.DETAILS);
    }

    @Override
    protected void setPendingValue(PostPreview preview, IntegerSetting setting, int value) {
        preview.setPendingValue(setting, value);
    }
}
