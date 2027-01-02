/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference.categories;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.os.Build;
import android.preference.PreferenceGroup;

import app.morphe.extension.reddit.patches.ChangeStartPagePatch;
import app.morphe.extension.reddit.patches.CollapsedHeadersPatch;
import app.morphe.extension.reddit.patches.CustomFeedsSidebarRowPatch;
import app.morphe.extension.reddit.patches.CustomizeSearchBarPatch;
import app.morphe.extension.reddit.patches.CustomizeSearchBarPatch.SearchBarOutline;
import app.morphe.extension.reddit.patches.DisableBottomBarAutoHidePatch;
import app.morphe.extension.reddit.patches.GlassNavigationBarPatch;
import app.morphe.extension.reddit.patches.GlassNavigationBarPreview;
import app.morphe.extension.reddit.patches.HideAskButtonPatch;
import app.morphe.extension.reddit.patches.HideCommunityMenuBadgePatch;
import app.morphe.extension.reddit.patches.HideNavigationButtonsPatch;
import app.morphe.extension.reddit.patches.HideSearchBarLogoPatch;
import app.morphe.extension.reddit.patches.HideSidebarComponentsPatch;
import app.morphe.extension.reddit.patches.HighContrastNavigationButtonsPatch;
import app.morphe.extension.reddit.patches.ImmersiveModePatch;
import app.morphe.extension.reddit.patches.NavigationIconSizePatch;
import app.morphe.extension.reddit.patches.NavigationLabelSizePatch;
import app.morphe.extension.reddit.patches.NavigationProfileButtonPatch;
import app.morphe.extension.reddit.patches.RecentlyVisitedLimitPatch;
import app.morphe.extension.reddit.patches.SeeThroughStatusBarPatch;
import app.morphe.extension.reddit.patches.SettingsInSidebarPatch;
import app.morphe.extension.reddit.patches.SidebarPreview;
import app.morphe.extension.reddit.patches.SubredditCreateButtonPatch;
import app.morphe.extension.reddit.patches.TabStylePatch;
import app.morphe.extension.reddit.patches.ThemePatch;
import app.morphe.extension.reddit.patches.TopBarPreview;
import app.morphe.extension.reddit.patches.TopBarPreview.Scene;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.settings.preference.BooleanSettingPreference;
import app.morphe.extension.reddit.settings.preference.GlassNavigationBarPresetPreference;
import app.morphe.extension.reddit.settings.preference.LivePreviewPreference;
import app.morphe.extension.reddit.settings.preference.NavigationBarPreviewPreference;
import app.morphe.extension.reddit.settings.preference.NavigationBarSeekBarPreference;
import app.morphe.extension.reddit.settings.preference.NavigationBarTabsPreference;
import app.morphe.extension.reddit.settings.preference.NavigationProfileButtonPreference;
import app.morphe.extension.reddit.settings.preference.NumberSettingPreference;
import app.morphe.extension.reddit.settings.preference.PreviewSeekBarPreference;
import app.morphe.extension.reddit.settings.preference.StartPagePreference;
import app.morphe.extension.reddit.settings.preference.StringSettingPreference;
import app.morphe.extension.reddit.settings.preference.TabStylePreference;
import app.morphe.extension.shared.Utils;

@SuppressWarnings("deprecation")
final class AppearanceBars {
    private final ConditionalPreferenceCategory category;

    AppearanceBars(ConditionalPreferenceCategory category) {
        this.category = category;
    }

    static boolean getSettingsStatus() {
        return ChangeStartPagePatch.isPatchIncluded() ||
                DisableBottomBarAutoHidePatch.isPatchIncluded() ||
                GlassNavigationBarPatch.isPatchIncluded() ||
                HideNavigationButtonsPatch.isPatchIncluded() ||
                HighContrastNavigationButtonsPatch.isPatchIncluded() ||
                NavigationIconSizePatch.isPatchIncluded() ||
                NavigationLabelSizePatch.isPatchIncluded() ||
                HideAskButtonPatch.isPatchIncluded() ||
                HideSearchBarLogoPatch.isPatchIncluded() ||
                CustomizeSearchBarPatch.isPatchIncluded() ||
                CollapsedHeadersPatch.isPatchIncluded() ||
                TabStylePatch.isPatchIncluded() ||
                ImmersiveModePatch.isPatchIncluded() ||
                SeeThroughStatusBarPatch.isPatchIncluded() ||
                SettingsInSidebarPatch.isPatchIncluded() ||
                CustomFeedsSidebarRowPatch.isPatchIncluded() ||
                RecentlyVisitedLimitPatch.isPatchIncluded() ||
                HideCommunityMenuBadgePatch.isPatchIncluded() ||
                HideSidebarComponentsPatch.isPatchIncluded();
    }

    void addTabsPreferences(Context context, PreferenceGroup group) {
        category.addSection(context, group, "morphe_glass_navigation_bar_category_search_tabs",
                section -> addSearchAndTabsPreferences(context, section));
        category.addSection(context, group, "morphe_navigation_section_top_bar_title",
                section -> addTopBarPreferences(context, section));
        category.addSection(context, group, "morphe_general_section_screen_title",
                section -> addScreenPreferences(context, section));
    }

    void addNavigationBarPreferences(Context context, PreferenceGroup group) {
        if (GlassNavigationBarPreview.isSupported()) {
            group.addPreference(new NavigationBarPreviewPreference(context));
        }

        if (GlassNavigationBarPatch.isPatchIncluded()) {
            addGlassPreferences(context, group);
        }

        category.addSection(context, group, "morphe_glass_navigation_bar_category_buttons",
                section -> addButtonsPreferences(context, section));
        category.addSection(context, group, "morphe_navigation_bar_category_behavior",
                section -> addBehaviorPreferences(context, section));
        category.addSubPage(context, group, "morphe_navigation_sidebar_screen",
                "morphe_screen_sidebar_title", "morphe_navigation_sidebar_screen_summary",
                section -> addSidebarPreferences(context, section));
    }

    private void addGlassPreferences(Context context, PreferenceGroup target) {
        target.addPreference(new GlassNavigationBarPresetPreference(context));
        category.addSwitches(target, Settings.GLASS_NAVIGATION_BAR);

        category.addSection(context, target, "morphe_glass_navigation_bar_category_look", look -> {
            category.addList(look, Settings.GLASS_NAVIGATION_BAR_COLOR);
            category.addList(look, Settings.GLASS_NAVIGATION_BAR_STYLE);
            ConditionalPreferenceCategory.addIndentedPreference(look, new NavigationBarSeekBarPreference(
                    context,
                    Settings.GLASS_NAVIGATION_BAR_BLUR
            ));
            ConditionalPreferenceCategory.addIndentedPreference(look, new NavigationBarSeekBarPreference(
                    context,
                    Settings.GLASS_NAVIGATION_BAR_READABILITY
            ));
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ConditionalPreferenceCategory.addIndentedPreference(look, new NavigationBarSeekBarPreference(
                        context,
                        Settings.GLASS_NAVIGATION_BAR_REFRACTION
                ));
            }
            category.addList(look, Settings.GLASS_NAVIGATION_BAR_STRENGTH);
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
            category.addSwitches(look,
                    Settings.GLASS_NAVIGATION_BAR_ROUND_ENDS,
                    Settings.GLASS_NAVIGATION_BAR_SHOW_LABELS,
                    Settings.GLASS_NAVIGATION_BAR_LABELS_SELECTED_ONLY);
            if (GlassNavigationBarPatch.isLabelBesideIconSupported()) {
                category.addSwitches(look,
                        Settings.GLASS_NAVIGATION_BAR_LABEL_BESIDE_ICON,
                        Settings.GLASS_NAVIGATION_BAR_SLIDING_SELECTION);
            }
        });

        category.addSection(context, target, "morphe_glass_navigation_bar_category_size", size -> {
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
    }

    private void addButtonsPreferences(Context context, PreferenceGroup group) {
        addButtonLookPreferences(context, group);

        if (HideNavigationButtonsPatch.isPatchIncluded()) {
            group.addPreference(new NavigationBarTabsPreference(context));
            if (SubredditCreateButtonPatch.isPatchIncluded()) {
                category.addSwitches(group, Settings.SUBREDDIT_CREATE_BUTTON);
            }
        }
    }

    private void addButtonLookPreferences(Context context, PreferenceGroup group) {
        if (HighContrastNavigationButtonsPatch.isPatchIncluded()) {
            category.addSwitches(group, Settings.HIGH_CONTRAST_NAVIGATION_BUTTONS);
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
    }

    private void addBehaviorPreferences(Context context, PreferenceGroup group) {
        if (ChangeStartPagePatch.isPatchIncluded()) {
            group.addPreference(new StartPagePreference(context));
        }

        if (DisableBottomBarAutoHidePatch.isPatchIncluded()) {
            category.addSwitches(group,
                    Settings.DISABLE_BOTTOM_BAR_AUTO_HIDE,
                    Settings.SWIPE_BOTTOM_BAR);
        }
    }

    private void addSearchAndTabsPreferences(Context context, PreferenceGroup group) {
        final boolean searchIncluded = GlassNavigationBarPatch.isPatchIncluded()
                && GlassNavigationBarPatch.isSearchButtonSupported();
        final boolean tabStyleIncluded = TabStylePatch.isPatchIncluded();

        if (searchIncluded || tabStyleIncluded) {
            group.addPreference(new LivePreviewPreference(
                    context, "morphe_top_bar_preview_home",
                    ctx -> new TopBarPreview(ctx, Scene.HOME)));
        }

        if (searchIncluded) {
            category.addSwitches(group, Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON);
            category.addList(group, Settings.GLASS_NAVIGATION_BAR_SEARCH_SIDE);
            category.addSwitches(group, Settings.GLASS_NAVIGATION_BAR_TOP_TABS);
            group.addPreference(new PreviewSeekBarPreference(
                    context,
                    Settings.GLASS_NAVIGATION_BAR_TOP_TABS_WIDTH,
                    ctx -> new TopBarPreview(ctx, Scene.HOME)
            ));
        }

        if (searchIncluded || tabStyleIncluded) {
            group.addPreference(new TabStylePreference(context));
        }

        if (searchIncluded) {
            group.addPreference(new PreviewSeekBarPreference(
                    context,
                    Settings.GLASS_NAVIGATION_BAR_TOP_TABS_HEIGHT,
                    ctx -> new TopBarPreview(ctx, Scene.HOME)
            ));
        }
    }

    private void addTopBarPreferences(Context context, PreferenceGroup group) {
        if (HideAskButtonPatch.isPatchIncluded() ||
                HideSearchBarLogoPatch.isPatchIncluded() ||
                CustomizeSearchBarPatch.isPatchIncluded()) {
            group.addPreference(new LivePreviewPreference(
                    context, "morphe_search_bar_preview",
                    ctx -> new TopBarPreview(ctx, Scene.SEARCH)));
        }

        if (HideAskButtonPatch.isPatchIncluded()) {
            category.addSwitches(group, Settings.HIDE_ASK_BUTTON);
        }

        if (HideSearchBarLogoPatch.isPatchIncluded()) {
            category.addSwitches(group, Settings.HIDE_SEARCH_BAR_LOGO);
        }

        if (CustomizeSearchBarPatch.isPatchIncluded()) {
            StringSettingPreference textPreference = new StringSettingPreference(
                    context,
                    Settings.SEARCH_BAR_TEXT
            );
            textPreference.getEditText().setSingleLine();
            group.addPreference(textPreference);
            category.addList(group, Settings.SEARCH_BAR_HEIGHT);
            if (ThemePatch.isAccentSupported()) {
                category.addList(group, Settings.SEARCH_BAR_OUTLINE);
            } else {
                // Without an accent, the theme outline is gray.
                category.addListWithout(group, Settings.SEARCH_BAR_OUTLINE,
                        SearchBarOutline.THEME, SearchBarOutline.GRAY);
            }
        }

        if (HideNavigationButtonsPatch.isPatchIncluded()
                && NavigationProfileButtonPatch.isPatchIncluded()) {
            group.addPreference(new LivePreviewPreference(
                    context, "morphe_top_bar_preview_profile",
                    ctx -> new TopBarPreview(ctx, Scene.HOME)));
            group.addPreference(new NavigationProfileButtonPreference(context));
        }

        if (CollapsedHeadersPatch.isPatchIncluded()) {
            group.addPreference(new LivePreviewPreference(
                    context, "morphe_top_bar_preview_community",
                    ctx -> new TopBarPreview(ctx, Scene.COMMUNITY)));
            category.addSwitches(group, Settings.COLLAPSED_PAGE_HEADERS);
        }

        if (HideCommunityMenuBadgePatch.isPatchIncluded()) {
            category.addSwitches(group, Settings.HIDE_COMMUNITY_MENU_BADGE);
        }
    }

    private void addScreenPreferences(Context context, PreferenceGroup group) {
        if (ImmersiveModePatch.isPatchIncluded() || SeeThroughStatusBarPatch.isPatchIncluded()) {
            group.addPreference(new LivePreviewPreference(
                    context, "morphe_top_bar_preview_scrolling",
                    ctx -> new TopBarPreview(ctx, Scene.SCROLLING)));
        }

        if (ImmersiveModePatch.isPatchIncluded()) {
            category.addSwitches(group, Settings.IMMERSIVE_MODE);
        }

        if (SeeThroughStatusBarPatch.isPatchIncluded()) {
            category.addSwitches(group, Settings.SEE_THROUGH_STATUS_BAR);
            category.addIndentedSwitch(group, Settings.SEE_THROUGH_STATUS_BAR_FADE);
        }
    }

    private void addSidebarPreferences(Context context, PreferenceGroup group) {
        if (SettingsInSidebarPatch.isPatchIncluded()) {
            category.addSwitches(group, Settings.SETTINGS_IN_SIDEBAR);
        }

        if (CustomFeedsSidebarRowPatch.isPatchIncluded()) {
            group.addPreference(new LivePreviewPreference(
                    context, "morphe_sidebar_preview", SidebarPreview::new));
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
                if (RecentlyVisitedLimitPatch.isValidLimit(value.toString())) {
                    return true;
                }
                Utils.showToastShort(str("morphe_recently_visited_limit_invalid",
                        RecentlyVisitedLimitPatch.MIN_LIMIT, RecentlyVisitedLimitPatch.MAX_LIMIT));
                return false;
            });
            group.addPreference(preference);
        }

        if (HideSidebarComponentsPatch.isPatchIncluded()) {
            category.addSwitches(group,
                    Settings.HIDE_POPULAR_SHELF,
                    Settings.HIDE_LATEST_SHELF,
                    Settings.HIDE_DISCOVER_COMMUNITIES_SHELF,
                    Settings.HIDE_START_A_COMMUNITY_SHELF,
                    Settings.HIDE_GAMES_ON_REDDIT_SHELF,
                    Settings.HIDE_RECENTLY_VISITED_SHELF,
                    Settings.HIDE_REDDIT_PRO_SHELF,
                    Settings.HIDE_RESOURCES_SHELF,
                    Settings.HIDE_ABOUT_SHELF);
        }
    }
}
