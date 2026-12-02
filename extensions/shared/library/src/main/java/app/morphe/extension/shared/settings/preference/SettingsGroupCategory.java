/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.widget.TextView;

import app.morphe.extension.shared.ui.Dim;

/**
 * Titled section of the main settings screen that groups related screens.
 * The section only labels the main screen, so search results leave it out of their path.
 */
@SuppressWarnings({"unused", "deprecation"})
public class SettingsGroupCategory extends TitledPreferenceCategory {

    public SettingsGroupCategory(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public SettingsGroupCategory(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public SettingsGroupCategory(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public SettingsGroupCategory(Context context) {
        super(context);
    }

    @Override
    protected void onBindView(View view) {
        super.onBindView(view);

        // The category layouts of the apps indent the title differently,
        // so the title is aligned with the icons of the screens by itself.
        if (view.findViewById(android.R.id.title) instanceof TextView title) {
            view.setPaddingRelative(0, view.getPaddingTop(), view.getPaddingEnd(), view.getPaddingBottom());
            title.setPaddingRelative(Dim.dp16, title.getPaddingTop(), title.getPaddingEnd(), title.getPaddingBottom());
        }
    }
}
