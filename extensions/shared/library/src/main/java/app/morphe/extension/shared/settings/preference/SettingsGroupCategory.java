/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5751
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import android.content.Context;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.util.LinkedHashSet;
import java.util.Set;

import app.morphe.extension.shared.ui.Dim;

/**
 * Titled section of the main settings screen that groups related screens.
 * The section only labels the main screen, so search results leave it out of their path.
 */
@SuppressWarnings({"unused", "deprecation"})
public class SettingsGroupCategory extends TitledPreferenceCategory {

    private static final String SUB_FOLDER_SEPARATOR = " · ";

    public SettingsGroupCategory(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    /**
     * Visually displays each root {@link PreferenceScreen}'s real localized sub-screens
     * and titled categories beneath it inside a {@link SettingsGroupCategory}.
     * Preserves existing entries, theme colors, fonts, icons, and dividers.
     */
    static void displaySubFolders(PreferenceGroup root) {
        for (int i = 0, groupCount = root.getPreferenceCount(); i < groupCount; i++) {
            if (!(root.getPreference(i) instanceof SettingsGroupCategory group)) {
                continue;
            }
            for (int j = 0, prefCount = group.getPreferenceCount(); j < prefCount; j++) {
                if (!(group.getPreference(j) instanceof PreferenceScreen screen)) {
                    continue;
                }
                if (!TextUtils.isEmpty(screen.getSummary())) {
                    continue;
                }
                Set<String> labels = new LinkedHashSet<>();
                collectSubFolderLabels(screen, labels);
                if (!labels.isEmpty()) {
                    screen.setSummary(TextUtils.join(SUB_FOLDER_SEPARATOR, labels));
                }
            }
        }
    }

    private static void collectSubFolderLabels(PreferenceGroup group, Set<String> labels) {
        for (int i = 0, count = group.getPreferenceCount(); i < count; i++) {
            Preference child = group.getPreference(i);
            if (child instanceof ScreenInfoCategory) {
                continue;
            }
            if (child instanceof NoTitlePreferenceCategory noTitleGroup) {
                collectSubFolderLabels(noTitleGroup, labels);
                continue;
            }
            if (child instanceof PreferenceScreen || child instanceof PreferenceCategory) {
                CharSequence rawTitle = NewIndicatorSpan.removeFrom(child.getTitle());
                if (rawTitle != null) {
                    String title = rawTitle.toString().trim();
                    if (!title.isEmpty()) {
                        labels.add(title);
                    }
                }
            }
        }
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
