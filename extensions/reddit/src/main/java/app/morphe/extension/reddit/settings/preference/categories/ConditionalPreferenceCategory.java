/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference.categories;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.content.Context;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;

import app.morphe.extension.reddit.settings.preference.BooleanSettingPreference;
import app.morphe.extension.reddit.settings.preference.RedditSettingsStyle;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.EnumSetting;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;

@SuppressWarnings("deprecation")
public abstract class ConditionalPreferenceCategory extends PreferenceCategory {
    /**
     * Page that holds this category with the modern style, otherwise null.
     * Categories cannot be added to a category, so titled sections go on the page.
     */
    @Nullable
    protected PreferenceScreen page;

    public ConditionalPreferenceCategory(Context context, PreferenceScreen screen,
                                         String pageKey, String titleKey, String summaryKey) {
        super(context);

        if (getSettingsStatus()) {
            if (RedditSettingsStyle.isModernStyle()) {
                page = RedditSettingsStyle.createSubPage(
                        screen.getPreferenceManager(),
                        context,
                        pageKey,
                        str(titleKey),
                        str(summaryKey)
                );
                screen.addPreference(page);
                // Distinct layout resource prevents PreferenceGroupAdapter from recycling this zero-height view for titled categories.
                setLayoutResource(android.R.layout.simple_list_item_1);
                page.addPreference(this);
            } else {
                setTitle(str(titleKey));
                screen.addPreference(this);
            }
            addPreferences(context);
            Utils.setPreferenceTitlesToMultiLine(page != null ? page : this);
        }
    }

    @Override
    @SuppressLint("MissingSuperCall")
    protected View onCreateView(ViewGroup parent) {
        if (RedditSettingsStyle.isModernStyle()) {
            View view = new View(getContext());
            view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            return view;
        }
        return super.onCreateView(parent);
    }

    public abstract boolean getSettingsStatus();

    public abstract void addPreferences(Context context);

    /**
     * Adds the settings of a section in a titled category on the page with the modern style,
     * otherwise to the flat list of the legacy settings.
     */
    protected void addSection(Context context, String titleKey, Consumer<PreferenceGroup> populate) {
        addSection(context, page, titleKey, populate);
    }

    /**
     * Adds the settings of a section in a titled category on {@code targetPage} with the modern style,
     * otherwise to the flat list of the legacy settings.
     */
    protected void addSection(Context context, @Nullable PreferenceGroup targetPage,
                              String titleKey, Consumer<PreferenceGroup> populate) {
        if (page == null || targetPage == null) {
            populate.accept(this);
            return;
        }

        PreferenceCategory category = new PreferenceCategory(context);
        category.setTitle(str(titleKey));
        // Add to the page first so PreferenceManager is attached while child preferences are added.
        targetPage.addPreference(category);
        populate.accept(category);
        if (category.getPreferenceCount() == 0) {
            targetPage.removePreference(category);
        }
    }

    /**
     * Adds the settings of a section on its own sub-page with the modern style,
     * otherwise to the flat list of the legacy settings.
     * The row of the sub-page is above all sections, so the call order only matters for the flat list
     * and between sub-pages.
     */
    protected void addSubPage(Context context, String pageKey, String titleKey, String summaryKey,
                              Consumer<PreferenceGroup> populate) {
        // This category is above all sections of the page.
        addSubPage(context, this, pageKey, titleKey, summaryKey, populate);
    }

    /**
     * Adds the settings of a section on a sub-page of {@code parent} with the modern style,
     * otherwise to the flat list of the legacy settings.
     */
    protected void addSubPage(Context context, PreferenceGroup parent, String pageKey,
                              String titleKey, String summaryKey, Consumer<PreferenceGroup> populate) {
        if (page == null) {
            populate.accept(parent);
            return;
        }

        PreferenceScreen subPage = RedditSettingsStyle.createSubPage(
                getPreferenceManager(),
                context,
                pageKey,
                str(titleKey),
                str(summaryKey)
        );
        // Add to the parent first so PreferenceManager is attached while child preferences are added.
        parent.addPreference(subPage);
        populate.accept(subPage);
        if (subPage.getPreferenceCount() == 0) {
            parent.removePreference(subPage);
        }
    }

    protected void addSwitches(PreferenceGroup group, BooleanSetting... settings) {
        for (BooleanSetting setting : settings) {
            group.addPreference(new BooleanSettingPreference(getContext(), setting));
        }
    }

    /**
     * Adds a switch that is a child setting of the preference above it.
     */
    protected void addIndentedSwitch(PreferenceGroup group, BooleanSetting setting) {
        addIndentedPreference(group, new BooleanSettingPreference(getContext(), setting));
    }

    protected void addList(PreferenceGroup group, Setting<?> setting) {
        group.addPreference(new CustomDialogListPreference(getContext(), setting));
    }

    /**
     * Adds a list without an entry that is not supported with this app version.
     *
     * @param replacement Saved if the unsupported value is selected, because a list
     *                    cannot show a value that has no entry.
     */
    protected <T extends Enum<T>> void addListWithout(PreferenceGroup group, EnumSetting<T> setting,
                                                      T unsupported, T replacement) {
        if (setting.get() == unsupported) {
            setting.save(replacement);
        }

        CustomDialogListPreference preference = new CustomDialogListPreference(getContext(), setting);
        List<CharSequence> entries = new ArrayList<>(Arrays.asList(preference.getEntries()));
        List<CharSequence> values = new ArrayList<>(Arrays.asList(preference.getEntryValues()));
        final int index = preference.findIndexOfValue(unsupported.name());
        entries.remove(index);
        values.remove(index);
        preference.setEntries(entries.toArray(new CharSequence[0]));
        preference.setEntryValues(values.toArray(new CharSequence[0]));
        group.addPreference(preference);
    }

    /**
     * Adds a list that is a child setting of the preference above it.
     */
    protected void addIndentedList(PreferenceGroup group, Setting<?> setting) {
        addIndentedPreference(group, new CustomDialogListPreference(getContext(), setting));
    }

    /**
     * Adds a child setting of the preference above it, indented with the modern settings style.
     */
    protected static void addIndentedPreference(PreferenceGroup group, Preference preference) {
        RedditSettingsStyle.setIndented(preference);
        group.addPreference(preference);
    }
}
