/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.preference.PreferenceGroup;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.View;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.SettingsGroupCategory;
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
    protected void onBindView(View view) {
        super.onBindView(view);

        // Rows are reused for other sections, so the line is set on every bind.
        // The first section has no line above it, but keeps its space like the YouTube settings.
        PreferenceGroup parent = getParent();
        final boolean isFirstSection = parent != null && parent.getPreference(0) == this;
        view.setForeground(isFirstSection ? null : createDivider());
    }

    private static Drawable createDivider() {
        // Neutral white or black, not the tinted text color.
        final int color = Utils.isDarkModeEnabled()
                ? Color.argb(DIVIDER_ALPHA, 255, 255, 255)
                : Color.argb(DIVIDER_ALPHA, 0, 0, 0);
        LayerDrawable divider = new LayerDrawable(new Drawable[]{new ColorDrawable(color)});
        divider.setLayerHeight(0, Dim.dp1);
        divider.setLayerGravity(0, Gravity.TOP);
        return divider;
    }
}
