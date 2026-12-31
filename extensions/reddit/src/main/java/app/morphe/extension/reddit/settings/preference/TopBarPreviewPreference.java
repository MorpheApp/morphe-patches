/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7381
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import app.morphe.extension.reddit.patches.TopBarPreview;
import app.morphe.extension.reddit.patches.TopBarPreview.Scene;
import app.morphe.extension.shared.settings.preference.SettingsPreviewPreference;

/**
 * Row with a live {@link TopBarPreview}, which follows the saved settings.
 */
public final class TopBarPreviewPreference extends SettingsPreviewPreference {

    private final Scene scene;
    @Nullable
    private TopBarPreview preview;

    public TopBarPreviewPreference(Context context, Scene scene) {
        super(context, switch (scene) {
            case HOME -> "morphe_top_bar_preview_home";
            case SCROLLING -> "morphe_top_bar_preview_scrolling";
            case COMMUNITY -> "morphe_top_bar_preview_community";
        });
        this.scene = scene;
    }

    @Override
    protected View createView(Context context) {
        preview = new TopBarPreview(context, scene);
        return createRow(preview, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    @Override
    protected void refresh() {
        if (preview != null) {
            preview.refresh();
        }
    }
}
