/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7245
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import app.morphe.extension.reddit.patches.PostCardStylePreview;
import app.morphe.extension.shared.settings.preference.SettingsPreviewPreference;

/**
 * Row with a live {@link PostCardStylePreview}, which follows the saved settings.
 */
public final class PostCardStylePreviewPreference extends SettingsPreviewPreference {

    @Nullable
    private PostCardStylePreview preview;

    public PostCardStylePreviewPreference(Context context) {
        super(context, "morphe_post_card_style_preview");
    }

    @Override
    protected View createView(Context context) {
        preview = new PostCardStylePreview(context);
        return createRow(preview, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    @Override
    protected void refresh() {
        if (preview != null) {
            preview.refresh();
        }
    }
}
