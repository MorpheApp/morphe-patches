/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference.categories;

import android.content.Context;
import android.preference.PreferenceScreen;

import app.morphe.extension.reddit.patches.CustomFeedsSidebarRowPatch;
import app.morphe.extension.reddit.patches.HideSidebarComponentsPatch;
import app.morphe.extension.reddit.patches.SettingsInSidebarPatch;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.settings.preference.BooleanSettingPreference;
import app.morphe.extension.shared.Utils;

@SuppressWarnings("deprecation")
public class SidebarPreferenceCategory extends ConditionalPreferenceCategory {
    public SidebarPreferenceCategory(Context context, PreferenceScreen screen) {
        super(context, screen, "morphe_sidebar_screen", "morphe_screen_sidebar_title", "morphe_sidebar_screen_summary");
    }

    @Override
    public boolean getSettingsStatus() {
        return SettingsInSidebarPatch.isPatchIncluded() ||
                HideSidebarComponentsPatch.isPatchIncluded() ||
                CustomFeedsSidebarRowPatch.isPatchIncluded();
    }

    @Override
    public void addPreferences(Context context) {
        if (SettingsInSidebarPatch.isPatchIncluded()) {
            addPreference(new BooleanSettingPreference(
                    context,
                    Settings.SETTINGS_IN_SIDEBAR
            ));
        }

        if (CustomFeedsSidebarRowPatch.isPatchIncluded()) {
            addPreference(new BooleanSettingPreference(
                    context,
                    Settings.CUSTOM_FEEDS_SIDEBAR_ROW
            ));
        }

        if (HideSidebarComponentsPatch.isPatchIncluded()) {
            addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_POPULAR_SHELF
            ));
            addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_LATEST_SHELF
            ));
            addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_DISCOVER_COMMUNITIES_SHELF
            ));
            addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_START_A_COMMUNITY_SHELF
            ));
            addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_GAMES_ON_REDDIT_SHELF
            ));
            addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_RECENTLY_VISITED_SHELF
            ));
            addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_REDDIT_PRO_SHELF
            ));
            addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_RESOURCES_SHELF
            ));
            addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_ABOUT_SHELF
            ));
        }

        Utils.setPreferenceTitlesToMultiLine(this);
    }
}
