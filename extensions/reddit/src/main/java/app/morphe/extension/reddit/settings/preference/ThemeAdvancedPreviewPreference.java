/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7456
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;

import app.morphe.extension.reddit.patches.ThemePreview;
import app.morphe.extension.reddit.settings.preference.ThemePreviewPreference.ModeSwitch;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.SettingsPreviewPreference;
import app.morphe.extension.shared.ui.Dim;

/**
 * Read-only {@link ThemePreview} with a Light / Dark switch for the advanced colors sub-page.
 */
public final class ThemeAdvancedPreviewPreference extends SettingsPreviewPreference {

    private boolean darkMode = Utils.isDarkModeEnabled();
    @Nullable
    private ModeSwitch modeSwitch;
    @Nullable
    private ThemePreview preview;

    public ThemeAdvancedPreviewPreference(Context context) {
        super(context, "morphe_theme_advanced_preview");
    }

    @Override
    protected View createView(Context context) {
        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPaddingRelative(Dim.dp16, Dim.dp8, Dim.dp16, Dim.dp12);

        modeSwitch = ThemePreviewPreference.createModeSwitch(context, this::setDarkMode);
        modeSwitch.update(darkMode);
        LinearLayout.LayoutParams switchParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        switchParams.gravity = Gravity.END;
        container.addView(modeSwitch.view(), switchParams);

        preview = new ThemePreview(context);
        preview.setClickable(false);
        preview.setFocusable(false);
        preview.setContentDescription(str("morphe_theme_preview_title"));
        preview.setSelectedPart(null);
        preview.setOnPartClickListener(null);
        preview.setShowStock(false);
        preview.setDarkMode(darkMode);
        LinearLayout.LayoutParams previewParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        previewParams.topMargin = Dim.dp8;
        container.addView(preview, previewParams);

        return container;
    }

    private void setDarkMode(boolean dark) {
        if (darkMode == dark) {
            return;
        }
        darkMode = dark;
        if (modeSwitch != null) {
            modeSwitch.update(darkMode);
        }
        if (preview != null) {
            preview.setDarkMode(darkMode);
        }
    }

    @Override
    protected void refresh() {
        if (modeSwitch != null) {
            modeSwitch.update(darkMode);
        }
        if (preview != null) {
            preview.refresh();
        }
    }
}
