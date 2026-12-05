/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import android.content.Context;
import android.graphics.Color;
import android.preference.PreferenceGroup;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import app.morphe.extension.shared.settings.preference.SettingsGroupCategory;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;

/**
 * Section of the main settings screen with a line above it, like the sections of the YouTube settings.
 */
@SuppressWarnings({"unused", "deprecation"})
public class YouTubeSettingsGroupCategory extends SettingsGroupCategory {

    /**
     * Opacity of the line, the same as the Material divider.
     */
    private static final int DIVIDER_ALPHA = 0x1F;

    private static final String DIVIDER_TAG = "morphe_settings_group_divider";

    public YouTubeSettingsGroupCategory(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public YouTubeSettingsGroupCategory(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public YouTubeSettingsGroupCategory(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public YouTubeSettingsGroupCategory(Context context) {
        super(context);
    }

    @Override
    protected View onCreateView(ViewGroup parent) {
        View category = super.onCreateView(parent);
        Context context = category.getContext();

        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);

        View divider = new View(context);
        divider.setTag(DIVIDER_TAG);
        final int foreground = ThemeUtils.getAppForegroundColor();
        divider.setBackgroundColor(Color.argb(DIVIDER_ALPHA,
                Color.red(foreground), Color.green(foreground), Color.blue(foreground)));
        LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Dim.dp1);
        dividerParams.bottomMargin = Dim.dp8;
        layout.addView(divider, dividerParams);

        layout.addView(category, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return layout;
    }

    @Override
    protected void onBindView(View view) {
        super.onBindView(view);

        // Rows are reused for other sections, so the line is shown or hidden on every bind.
        // The first section has no line above it, but keeps its space like the YouTube settings.
        PreferenceGroup parent = getParent();
        final boolean isFirstSection = parent != null && parent.getPreference(0) == this;
        view.findViewWithTag(DIVIDER_TAG).setVisibility(isFirstSection ? View.INVISIBLE : View.VISIBLE);
    }
}
