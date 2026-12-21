/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference.categories;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.preference.Preference;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;

import app.morphe.extension.reddit.patches.ChangeStartPagePatch;
import app.morphe.extension.reddit.patches.CollapsedHeadersPatch;
import app.morphe.extension.reddit.patches.CustomFeedsSidebarRowPatch;
import app.morphe.extension.reddit.patches.DisableBottomBarAutoHidePatch;
import app.morphe.extension.reddit.patches.GlassNavigationBarPatch;
import app.morphe.extension.reddit.patches.GlassNavigationBarPreview;
import app.morphe.extension.reddit.patches.HideCommunityMenuBadgePatch;
import app.morphe.extension.reddit.patches.HideNavigationButtonsPatch;
import app.morphe.extension.reddit.patches.HideSidebarComponentsPatch;
import app.morphe.extension.reddit.patches.HighContrastNavigationButtonsPatch;
import app.morphe.extension.reddit.patches.NavigationIconSizePatch;
import app.morphe.extension.reddit.patches.NavigationLabelSizePatch;
import app.morphe.extension.reddit.patches.NavigationProfileButtonPatch;
import app.morphe.extension.reddit.patches.RecentlyVisitedLimitPatch;
import app.morphe.extension.reddit.patches.SettingsInSidebarPatch;
import app.morphe.extension.reddit.patches.SubredditCreateButtonPatch;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.settings.preference.BooleanSettingPreference;
import app.morphe.extension.reddit.settings.preference.GlassNavigationBarPresetPreference;
import app.morphe.extension.reddit.settings.preference.NavigationBarPreviewPreference;
import app.morphe.extension.reddit.settings.preference.NavigationBarSeekBarPreference;
import app.morphe.extension.reddit.settings.preference.NavigationBarTabsPreference;
import app.morphe.extension.reddit.settings.preference.NavigationProfileButtonPreference;
import app.morphe.extension.reddit.settings.preference.NumberSettingPreference;
import app.morphe.extension.reddit.settings.preference.RedditSettingsStyle;
import app.morphe.extension.reddit.settings.preference.SeekBarSettingPreference;
import app.morphe.extension.reddit.settings.preference.StartPagePreference;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;

@SuppressWarnings("deprecation")
public class NavigationBarPreferenceCategory extends ConditionalPreferenceCategory {
    /**
     * Updates the On/Off summary of the glass navigation bar page.
     * Assigned in {@link #addPreferences(Context)}, which runs in the super constructor before
     * field initializers, and kept here because SharedPreferences holds its listeners weakly.
     */
    private SharedPreferences.OnSharedPreferenceChangeListener glassPageSummaryListener;

    public NavigationBarPreferenceCategory(Context context, PreferenceScreen screen) {
        super(context, screen, "morphe_navigation_bar_screen",
                "morphe_navigation_screen_title", "morphe_navigation_screen_summary");
    }

    @Override
    public boolean getSettingsStatus() {
        return ChangeStartPagePatch.isPatchIncluded() ||
                DisableBottomBarAutoHidePatch.isPatchIncluded() ||
                GlassNavigationBarPatch.isPatchIncluded() ||
                HideNavigationButtonsPatch.isPatchIncluded() ||
                HighContrastNavigationButtonsPatch.isPatchIncluded() ||
                NavigationIconSizePatch.isPatchIncluded() ||
                NavigationLabelSizePatch.isPatchIncluded() ||
                CollapsedHeadersPatch.isPatchIncluded() ||
                SettingsInSidebarPatch.isPatchIncluded() ||
                CustomFeedsSidebarRowPatch.isPatchIncluded() ||
                RecentlyVisitedLimitPatch.isPatchIncluded() ||
                HideCommunityMenuBadgePatch.isPatchIncluded() ||
                HideSidebarComponentsPatch.isPatchIncluded();
    }

    @Override
    public void addPreferences(Context context) {
        if (GlassNavigationBarPreview.isSupported()) {
            addPreference(new NavigationBarPreviewPreference(context));
        }

        if (GlassNavigationBarPatch.isPatchIncluded()) {
            addGlassPreferences(context);
        }

        addSection(context, "morphe_glass_navigation_bar_category_buttons",
                group -> addButtonsPreferences(context, group));
        addSection(context, "morphe_navigation_bar_category_behavior",
                group -> addBehaviorPreferences(context, group));
        addSection(context, "morphe_navigation_section_top_bar_title",
                group -> addTopBarPreferences(context, group));
        addSection(context, "morphe_screen_sidebar_title",
                group -> addSidebarPreferences(context, group));
    }

    private void addGlassPreferences(Context context) {
        // The modern style shows the settings on their own page, the legacy settings a flat list.
        PreferenceGroup glassPage = null;
        SharedPreferences sharedPreferences = getSharedPreferences();

        if (page != null) {
            PreferenceScreen subPage = RedditSettingsStyle.createSubPage(
                    getPreferenceManager(),
                    context,
                    "morphe_glass_navigation_bar_screen",
                    str("morphe_navigation_bar_style_screen_title"),
                    null
            );
            addPreference(subPage);
            updateGlassPageSummary(subPage);
            glassPageSummaryListener = (prefs, key) -> {
                if (Settings.GLASS_NAVIGATION_BAR.key.equals(key)) {
                    updateGlassPageSummary(subPage);
                }
            };
            if (sharedPreferences != null) {
                sharedPreferences.registerOnSharedPreferenceChangeListener(glassPageSummaryListener);
            }
            glassPage = subPage;
        }

        PreferenceGroup target = glassPage != null ? glassPage : this;
        if (glassPage != null && GlassNavigationBarPreview.isSupported()) {
            glassPage.addPreference(new NavigationBarPreviewPreference(context));
        }
        target.addPreference(new GlassNavigationBarPresetPreference(context));

        target.addPreference(new BooleanSettingPreference(
                context,
                Settings.GLASS_NAVIGATION_BAR
        ));

        addSection(context, glassPage, "morphe_glass_navigation_bar_category_look", look -> {
            look.addPreference(new CustomDialogListPreference(
                    context,
                    Settings.GLASS_NAVIGATION_BAR_COLOR
            ));
            look.addPreference(new CustomDialogListPreference(
                    context,
                    Settings.GLASS_NAVIGATION_BAR_STYLE
            ));
            addIndentedPreference(look, new NavigationBarSeekBarPreference(
                    context,
                    Settings.GLASS_NAVIGATION_BAR_BLUR
            ));
            addIndentedPreference(look, new NavigationBarSeekBarPreference(
                    context,
                    Settings.GLASS_NAVIGATION_BAR_READABILITY
            ));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                addIndentedPreference(look, new NavigationBarSeekBarPreference(
                        context,
                        Settings.GLASS_NAVIGATION_BAR_REFRACTION
                ));
            }
            look.addPreference(new CustomDialogListPreference(
                    context,
                    Settings.GLASS_NAVIGATION_BAR_STRENGTH
            ));
            look.addPreference(new NavigationBarSeekBarPreference(
                    context,
                    Settings.GLASS_NAVIGATION_BAR_OPACITY
            ));
            look.addPreference(new NavigationBarSeekBarPreference(
                    context,
                    Settings.GLASS_NAVIGATION_BAR_SHINE
            ));
            look.addPreference(new NavigationBarSeekBarPreference(
                    context,
                    Settings.GLASS_NAVIGATION_BAR_GRAIN
            ));
            look.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.GLASS_NAVIGATION_BAR_ROUND_ENDS
            ));
            look.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.GLASS_NAVIGATION_BAR_SHOW_LABELS
            ));
            look.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.GLASS_NAVIGATION_BAR_LABELS_SELECTED_ONLY
            ));
            if (GlassNavigationBarPatch.isLabelBesideIconSupported()) {
                look.addPreference(new BooleanSettingPreference(
                        context,
                        Settings.GLASS_NAVIGATION_BAR_LABEL_BESIDE_ICON
                ));
                look.addPreference(new BooleanSettingPreference(
                        context,
                        Settings.GLASS_NAVIGATION_BAR_SLIDING_SELECTION
                ));
            }
        });

        addSection(context, glassPage, "morphe_glass_navigation_bar_category_size", size -> {
            size.addPreference(new NavigationBarSeekBarPreference(
                    context,
                    Settings.GLASS_NAVIGATION_BAR_HEIGHT
            ));
            size.addPreference(new NavigationBarSeekBarPreference(
                    context,
                    Settings.GLASS_NAVIGATION_BAR_WIDTH
            ));
            size.addPreference(new NavigationBarSeekBarPreference(
                    context,
                    Settings.GLASS_NAVIGATION_BAR_POSITION
            ));
        });

        if (GlassNavigationBarPatch.isSearchButtonSupported()) {
            addSection(context, glassPage, "morphe_glass_navigation_bar_category_search_tabs", searchAndTabs -> {
                searchAndTabs.addPreference(new BooleanSettingPreference(
                        context,
                        Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON
                ));
                searchAndTabs.addPreference(new CustomDialogListPreference(
                        context,
                        Settings.GLASS_NAVIGATION_BAR_SEARCH_SIDE
                ));
                searchAndTabs.addPreference(new BooleanSettingPreference(
                        context,
                        Settings.GLASS_NAVIGATION_BAR_TOP_TABS
                ));
                searchAndTabs.addPreference(new BooleanSettingPreference(
                        context,
                        Settings.GLASS_NAVIGATION_BAR_TOP_TABS_GLASS
                ));
                searchAndTabs.addPreference(new SeekBarSettingPreference(
                        context,
                        Settings.GLASS_NAVIGATION_BAR_TOP_TABS_HEIGHT
                ));
                searchAndTabs.addPreference(new SeekBarSettingPreference(
                        context,
                        Settings.GLASS_NAVIGATION_BAR_TOP_TABS_WIDTH
                ));
            });
        }
    }

    private void addButtonsPreferences(Context context, PreferenceGroup group) {
        if (HighContrastNavigationButtonsPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIGH_CONTRAST_NAVIGATION_BUTTONS
            ));
        }

        if (NavigationIconSizePatch.isPatchIncluded()) {
            group.addPreference(new NavigationBarSeekBarPreference(
                    context,
                    Settings.NAVIGATION_ICON_SIZE
            ));
        }

        if (NavigationLabelSizePatch.isPatchIncluded()) {
            group.addPreference(new NavigationBarSeekBarPreference(
                    context,
                    Settings.NAVIGATION_LABEL_SIZE
            ));
        }

        if (HideNavigationButtonsPatch.isPatchIncluded()) {
            group.addPreference(new NavigationBarTabsPreference(context));
            if (NavigationProfileButtonPatch.isPatchIncluded()) {
                group.addPreference(new NavigationProfileButtonPreference(context));
            }
            if (SubredditCreateButtonPatch.isPatchIncluded()) {
                group.addPreference(new BooleanSettingPreference(
                        context,
                        Settings.SUBREDDIT_CREATE_BUTTON
                ));
            }
        }
    }

    private void addBehaviorPreferences(Context context, PreferenceGroup group) {
        if (ChangeStartPagePatch.isPatchIncluded()) {
            group.addPreference(new StartPagePreference(context));
        }

        if (DisableBottomBarAutoHidePatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.DISABLE_BOTTOM_BAR_AUTO_HIDE
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.SWIPE_BOTTOM_BAR
            ));
        }
    }

    private void addTopBarPreferences(Context context, PreferenceGroup group) {
        if (CollapsedHeadersPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.COLLAPSED_PAGE_HEADERS
            ));
        }

        if (HideCommunityMenuBadgePatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_COMMUNITY_MENU_BADGE
            ));
        }
    }

    private void addSidebarPreferences(Context context, PreferenceGroup group) {
        if (SettingsInSidebarPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.SETTINGS_IN_SIDEBAR
            ));
        }

        if (CustomFeedsSidebarRowPatch.isPatchIncluded()) {
            BooleanSettingPreference preference = new BooleanSettingPreference(
                    context,
                    Settings.CUSTOM_FEEDS_SIDEBAR_ROW
            );
            if (CustomFeedsSidebarRowPatch.isSectionIncluded()) {
                preference.setTitle(str("morphe_custom_feeds_sidebar_section_title"));
                preference.setSummary(str("morphe_custom_feeds_sidebar_section_summary"));
            }
            group.addPreference(preference);
        }

        if (RecentlyVisitedLimitPatch.isPatchIncluded()) {
            NumberSettingPreference preference = new NumberSettingPreference(context, Settings.RECENTLY_VISITED_LIMIT);
            preference.setSummary(str("morphe_recently_visited_limit_summary",
                    RecentlyVisitedLimitPatch.MIN_LIMIT, RecentlyVisitedLimitPatch.MAX_LIMIT));
            preference.setOnPreferenceChangeListener((pref, value) -> {
                if (RecentlyVisitedLimitPatch.parseLimit(value.toString()) != null) {
                    return true;
                }
                Utils.showToastShort(str("morphe_recently_visited_limit_invalid",
                        RecentlyVisitedLimitPatch.MIN_LIMIT, RecentlyVisitedLimitPatch.MAX_LIMIT));
                return false;
            });
            group.addPreference(preference);
        }

        if (HideSidebarComponentsPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_POPULAR_SHELF
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_LATEST_SHELF
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_DISCOVER_COMMUNITIES_SHELF
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_START_A_COMMUNITY_SHELF
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_GAMES_ON_REDDIT_SHELF
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_RECENTLY_VISITED_SHELF
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_REDDIT_PRO_SHELF
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_RESOURCES_SHELF
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_ABOUT_SHELF
            ));
        }
    }

    private static void updateGlassPageSummary(Preference glassPage) {
        glassPage.setSummary(str(Settings.GLASS_NAVIGATION_BAR.get()
                ? "morphe_glass_navigation_bar_screen_summary_on"
                : "morphe_glass_navigation_bar_screen_summary_off"));
    }
}
