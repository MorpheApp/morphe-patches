/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5751
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import android.content.Context;
import android.graphics.Typeface;
import android.preference.PreferenceCategory;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.theme.ThemeUtils;

/**
 * Category with a title styled like the section titles of the YouTube settings.
 */
@SuppressWarnings({"unused", "deprecation"})
public class TitledPreferenceCategory extends PreferenceCategory {

    /**
     * Font of the section titles of the app settings, or null to use the bold system font.
     */
    @Nullable
    private static Typeface appTitleTypeface;
    private static boolean appTitleTypefaceResolved;

    public TitledPreferenceCategory(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public TitledPreferenceCategory(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public TitledPreferenceCategory(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }

    public TitledPreferenceCategory(Context context) {
        super(context);
    }

    @Override
    protected void onBindView(View view) {
        super.onBindView(view);

        // Not the accent colored title of the platform category.
        if (view.findViewById(android.R.id.title) instanceof TextView title) {
            title.setAllCaps(false);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
            Typeface typeface = getAppTitleTypefaceOnce(title.getContext());
            title.setTypeface(typeface != null
                    ? typeface
                    : Typeface.create(title.getTypeface(), Typeface.BOLD));
            title.setTextColor(ThemeUtils.getAppForegroundColor());
        }
    }

    @Nullable
    private static Typeface getAppTitleTypefaceOnce(Context context) {
        if (!appTitleTypefaceResolved) {
            appTitleTypefaceResolved = true;
            try {
                appTitleTypeface = getAppTitleTypeface(context);
            } catch (Exception ex) {
                Logger.printException(() -> "getAppTitleTypeface failure", ex);
            }
        }
        return appTitleTypeface;
    }

    /**
     * Method is modified during patching to return the font the app shows its own section titles in,
     * which the app chooses by its version and server flags. Returns null if the app has no such font.
     */
    @Nullable
    private static Typeface getAppTitleTypeface(Context context) {
        return null;
    }
}
