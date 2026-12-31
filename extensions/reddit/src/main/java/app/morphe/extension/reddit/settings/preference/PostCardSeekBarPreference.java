/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7381
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import android.content.Context;

import androidx.annotation.Nullable;

import app.morphe.extension.reddit.patches.PostCardStylePreview;
import app.morphe.extension.shared.settings.IntegerSetting;

/**
 * Slider for post card settings that previews changes live inside the dialog.
 */
@SuppressWarnings("deprecation")
public final class PostCardSeekBarPreference extends PreviewSeekBarPreference<PostCardStylePreview> {

    public PostCardSeekBarPreference(Context context, IntegerSetting setting) {
        super(context, setting);
    }

    @Nullable
    @Override
    protected PostCardStylePreview createPreview(Context context) {
        return PostCardStylePreview.isSupported()
                ? new PostCardStylePreview(context)
                : null;
    }

    @Override
    protected void setPendingValue(PostCardStylePreview preview, IntegerSetting setting, int value) {
        preview.setPendingValue(setting, value);
    }
}
