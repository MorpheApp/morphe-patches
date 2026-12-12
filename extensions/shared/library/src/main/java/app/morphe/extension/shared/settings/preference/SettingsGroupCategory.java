/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5751
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import android.content.Context;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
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
    protected View onCreateView(ViewGroup parent) {
        if (hideTitleWithoutIcons() && !screensShowIcons()) {
            // Zero height view, like NoTitlePreferenceCategory.
            return new View(getContext());
        }

        return super.onCreateView(parent);
    }

    @Override
    protected void onBindView(View view) {
        super.onBindView(view);

        // The category layouts of the apps indent the title differently,
        // so the title is aligned with the icons of the screens by itself,
        // or with the titles of the screens if the screens show no icons.
        if (view.findViewById(android.R.id.title) instanceof TextView title) {
            final int titleStart = screensShowIcons()
                    ? Dim.dp16
                    : getListItemPaddingStart(title.getContext());
            view.setPaddingRelative(0, view.getPaddingTop(), view.getPaddingEnd(), view.getPaddingBottom());
            title.setPaddingRelative(titleStart, title.getPaddingTop(), title.getPaddingEnd(), title.getPaddingBottom());
        }
    }

    /**
     * If the screens of this section show icons.
     * Without the menu icons the settings use a separate preferences file with all icons removed,
     * so the first preference of the section tells for all of them.
     */
    private boolean screensShowIcons() {
        return getPreferenceCount() > 0 && getPreference(0).getIcon() != null;
    }

    /**
     * Method is modified during patching to return true for apps whose settings have no section titles,
     * like the YouTube Music settings. Without the menu icons the section then shows no title,
     * so the screens are one list.
     */
    private static boolean hideTitleWithoutIcons() {
        return false;
    }

    /**
     * Start padding of the list items, where the platform preference layout starts the title.
     */
    private static int getListItemPaddingStart(Context context) {
        TypedValue value = new TypedValue();
        context.getTheme().resolveAttribute(android.R.attr.listPreferredItemPaddingStart, value, true);
        return TypedValue.complexToDimensionPixelSize(value.data, context.getResources().getDisplayMetrics());
    }
}
