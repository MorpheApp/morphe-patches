/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6571
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import android.content.Context;
import android.view.View;
import android.widget.FrameLayout;

import androidx.annotation.Nullable;

import app.morphe.extension.reddit.patches.GlassNavigationBarPreview;
import app.morphe.extension.shared.settings.preference.SettingsPreviewPreference;
import app.morphe.extension.shared.ui.Dim;

/**
 * Row with a live {@link GlassNavigationBarPreview}, which follows the saved settings.
 */
public final class NavigationBarPreviewPreference extends SettingsPreviewPreference {

    @Nullable
    private GlassNavigationBarPreview preview;

    public NavigationBarPreviewPreference(Context context) {
        super(context, "morphe_navigation_bar_preview");
    }

    @Override
    protected View createView(Context context) {
        preview = new GlassNavigationBarPreview(context);

        FrameLayout container = new FrameLayout(context);
        container.setPaddingRelative(Dim.dp16, Dim.dp8, Dim.dp16, Dim.dp12);
        container.addView(preview, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT));
        return container;
    }

    @Override
    protected void refresh() {
        if (preview != null) {
            preview.refresh();
        }
    }
}
