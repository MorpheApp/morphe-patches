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
import android.preference.PreferenceScreen;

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
import app.morphe.extension.reddit.patches.NavigationIconSizePatch;
import app.morphe.extension.reddit.patches.NavigationLabelSizePatch;
import app.morphe.extension.reddit.patches.NavigationProfileButtonPatch;
import app.morphe.extension.reddit.patches.RecentlyVisitedLimitPatch;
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
import app.morphe.extension.reddit.settings.preference.RedditSettingsStyle;
import app.morphe.extension.reddit.settings.preference.StartPagePreference;
import app.morphe.extension.reddit.settings.preference.StringSettingPreference;
import app.morphe.extension.reddit.settings.preference.TabStylePreference;
import app.morphe.extension.shared.Utils;

@SuppressWarnings("deprecation")
public class NavigationBarPreferenceCategory extends ConditionalPreferenceCategory {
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
                HideAskButtonPatch.isPatchIncluded() ||
                HideSearchBarLogoPatch.isPatchIncluded() ||
                CustomizeSearchBarPatch.isPatchIncluded() ||
                CollapsedHeadersPatch.isPatchIncluded() ||
                TabStylePatch.isPatchIncluded() ||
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
        addSection(context, "morphe_glass_navigation_bar_category_search_tabs",
                group -> addSearchAndTabsPreferences(context, group));
        addSection(context, "morphe_navigation_section_top_bar_title",
                group -> addTopBarPreferences(context, group));
        addSubPage(context, "morphe_navigation_sidebar_screen",
                "morphe_screen_sidebar_title", "morphe_navigation_sidebar_screen_summary",
                group -> addSidebarPreferences(context, group));
    }

    private void addGlassPreferences(Context context) {
        // The modern style shows the settings on their own page, the legacy settings a flat list.
        PreferenceGroup glassPage = null;

        if (page != null) {
            PreferenceScreen subPage = RedditSettingsStyle.createSubPage(
                    getPreferenceManager(),
                    context,
                    "morphe_glass_navigation_bar_screen",
                    str("morphe_navigation_bar_style_screen_title"),
                    str("morphe_glass_navigation_bar_screen_summary")
            );
            addPreference(subPage);
            glassPage = subPage;
        }

        PreferenceGroup target = glassPage != null ? glassPage : this;
        if (glassPage != null && GlassNavigationBarPreview.isSupported()) {
            glassPage.addPreference(new NavigationBarPreviewPreference(context));
        }
        target.addPreference(new GlassNavigationBarPresetPreference(context));

        addSwitches(target, Settings.GLASS_NAVIGATION_BAR);

        addSection(context, glassPage, "morphe_glass_navigation_bar_category_look", look -> {
            addList(look, Settings.GLASS_NAVIGATION_BAR_COLOR);
            addList(look, Settings.GLASS_NAVIGATION_BAR_STYLE);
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
            addList(look, Settings.GLASS_NAVIGATION_BAR_STRENGTH);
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
            addSwitches(look,
                    Settings.GLASS_NAVIGATION_BAR_ROUND_ENDS,
                    Settings.GLASS_NAVIGATION_BAR_SHOW_LABELS,
                    Settings.GLASS_NAVIGATION_BAR_LABELS_SELECTED_ONLY);
            if (GlassNavigationBarPatch.isLabelBesideIconSupported()) {
                addSwitches(look,
                        Settings.GLASS_NAVIGATION_BAR_LABEL_BESIDE_ICON,
                        Settings.GLASS_NAVIGATION_BAR_SLIDING_SELECTION);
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

        if (glassPage != null) {
            addSection(context, glassPage, "morphe_glass_navigation_bar_category_buttons",
                    group -> addButtonLookPreferences(context, group));
        }
    }

    private void addButtonsPreferences(Context context, PreferenceGroup group) {
        if (!GlassNavigationBarPatch.isPatchIncluded() || page == null) {
            addButtonLookPreferences(context, group);
        }

        if (HideNavigationButtonsPatch.isPatchIncluded()) {
            group.addPreference(new NavigationBarTabsPreference(context));
            if (SubredditCreateButtonPatch.isPatchIncluded()) {
                addSwitches(group, Settings.SUBREDDIT_CREATE_BUTTON);
            }
        }
    }

    private void addButtonLookPreferences(Context context, PreferenceGroup group) {
        if (HighContrastNavigationButtonsPatch.isPatchIncluded()) {
            addSwitches(group, Settings.HIGH_CONTRAST_NAVIGATION_BUTTONS);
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
            addSwitches(group,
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
            addSwitches(group, Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON);
            addList(group, Settings.GLASS_NAVIGATION_BAR_SEARCH_SIDE);
            addSwitches(group, Settings.GLASS_NAVIGATION_BAR_TOP_TABS);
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
            addSwitches(group, Settings.HIDE_ASK_BUTTON);
        }

        if (HideSearchBarLogoPatch.isPatchIncluded()) {
            addSwitches(group, Settings.HIDE_SEARCH_BAR_LOGO);
        }

        if (CustomizeSearchBarPatch.isPatchIncluded()) {
            StringSettingPreference textPreference = new StringSettingPreference(
                    context,
                    Settings.SEARCH_BAR_TEXT
            );
            textPreference.getEditText().setSingleLine();
            group.addPreference(textPreference);
            addList(group, Settings.SEARCH_BAR_HEIGHT);
            if (ThemePatch.isAccentSupported()) {
                addList(group, Settings.SEARCH_BAR_OUTLINE);
            } else {
                // Without an accent, the theme outline is gray.
                addListWithout(group, Settings.SEARCH_BAR_OUTLINE,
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
            addSwitches(group, Settings.COLLAPSED_PAGE_HEADERS);
        }

        if (HideCommunityMenuBadgePatch.isPatchIncluded()) {
            addSwitches(group, Settings.HIDE_COMMUNITY_MENU_BADGE);
        }
    }

    private void addSidebarPreferences(Context context, PreferenceGroup group) {
        if (SettingsInSidebarPatch.isPatchIncluded()) {
            addSwitches(group, Settings.SETTINGS_IN_SIDEBAR);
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
            addSwitches(group,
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
