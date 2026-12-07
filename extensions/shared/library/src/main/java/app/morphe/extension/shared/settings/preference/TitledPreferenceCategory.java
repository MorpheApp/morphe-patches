/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5751
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.preference.PreferenceCategory;
import android.preference.PreferenceGroup;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;

/**
 * Category with a title styled like the section titles of the YouTube settings.
 */
@SuppressWarnings({"unused", "deprecation"})
public class TitledPreferenceCategory extends PreferenceCategory {

    /**
     * Opacity of the line above the category, the same as the Material divider.
     */
    private static final int DIVIDER_ALPHA = 0x1F;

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
            if (!applyAppTitleStyle(title)) {
                title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
                title.setTypeface(Typeface.create(title.getTypeface(), Typeface.BOLD));
            }
            title.setTextColor(ThemeUtils.getAppForegroundColor());
        }

        if (showDividers()) {
            // Rows are reused for other categories, so the line is set on every bind.
            // The first category has no line above it, but keeps its space like the YouTube settings.
            PreferenceGroup parent = getParent();
            final boolean isFirstCategory = parent != null && parent.getPreference(0) == this;
            view.setForeground(isFirstCategory ? null : createDivider());
        }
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

    /**
     * Method is modified during patching to return true for apps whose settings show a line
     * above each titled category, like the YouTube settings.
     */
    private static boolean showDividers() {
        return false;
    }

    /**
     * Shows the text in the font, size and line spacing of the section titles of the app settings.
     * The app shows the title of its settings toolbar in the same style.
     *
     * @return If the style was applied. False if the app has no such style.
     */
    public static boolean applyAppTitleStyle(TextView view) {
        TextView style = null;
        try {
            style = getAppTitleStyle(view.getContext());
        } catch (Exception ex) {
            Logger.printException(() -> "getAppTitleStyle failure", ex);
        }
        if (style == null) {
            return false;
        }

        view.setTypeface(style.getTypeface());
        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, style.getTextSize());
        view.setLineSpacing(style.getLineSpacingExtra(), style.getLineSpacingMultiplier());
        return true;
    }

    /**
     * Method is modified during patching to return a text view styled like the app section titles,
     * which the app styles by its version and server flags. Returns null if the app has no such style.
     */
    @Nullable
    private static TextView getAppTitleStyle(Context context) {
        return null;
    }
}
