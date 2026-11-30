/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5632
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference.categories;

import android.content.Context;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;

import app.morphe.extension.reddit.patches.AlwaysShowHidePatch;
import app.morphe.extension.reddit.patches.DisableHomeFeedAutoRefreshPatch;
import app.morphe.extension.reddit.patches.DisableModernHomePatch;
import app.morphe.extension.reddit.patches.DisableRefreshOnBackPatch;
import app.morphe.extension.reddit.patches.FeedAutoScrollPatch;
import app.morphe.extension.reddit.patches.FeedMediaMaxHeightPatch;
import app.morphe.extension.reddit.patches.FullWidthFeedMediaPatch;
import app.morphe.extension.reddit.patches.HideAnswersPreviewPatch;
import app.morphe.extension.reddit.patches.HideAskButtonPatch;
import app.morphe.extension.reddit.patches.HideCommunitiesShelfPatch;
import app.morphe.extension.reddit.patches.HideCommunityHighlightsPatch;
import app.morphe.extension.reddit.patches.HideHomeTabsPatch;
import app.morphe.extension.reddit.patches.HideInteractivePostsPatch;
import app.morphe.extension.reddit.patches.HidePeopleAlsoSearchForSectionPatch;
import app.morphe.extension.reddit.patches.HideTrendingShelvesPatch;
import app.morphe.extension.reddit.patches.HideVideosForYouShelfPatch;
import app.morphe.extension.reddit.patches.HomeFeedTabsPatch;
import app.morphe.extension.reddit.patches.KeepFeedPositionPatch;
import app.morphe.extension.reddit.patches.ShowFlairsInHomeFeedPatch;
import app.morphe.extension.reddit.patches.ShowViewCountPatch;
import app.morphe.extension.reddit.patches.TabletGridFeedPatch;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.settings.preference.BooleanSettingPreference;
import app.morphe.extension.reddit.settings.preference.NumberSettingPreference;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;

@SuppressWarnings("deprecation")
public class HomeFeedPreferenceCategory extends ConditionalPreferenceCategory {
    public HomeFeedPreferenceCategory(Context context, PreferenceScreen screen) {
        super(context, screen, "morphe_home_feed_screen",
                "morphe_home_feed_screen_title", "morphe_home_feed_screen_summary");
    }

    @Override
    public boolean getSettingsStatus() {
        return DisableModernHomePatch.isPatchIncluded() ||
                HomeFeedTabsPatch.isPatchIncluded() ||
                HideHomeTabsPatch.isPatchIncluded() ||
                KeepFeedPositionPatch.isPatchIncluded() ||
                DisableHomeFeedAutoRefreshPatch.isPatchIncluded() ||
                DisableRefreshOnBackPatch.isPatchIncluded() ||
                FeedAutoScrollPatch.isPatchIncluded() ||
                TabletGridFeedPatch.isPatchIncluded() ||
                FullWidthFeedMediaPatch.isPatchIncluded() ||
                FeedMediaMaxHeightPatch.isPatchIncluded() ||
                ShowViewCountPatch.isPatchIncluded() ||
                ShowFlairsInHomeFeedPatch.isPatchIncluded() ||
                AlwaysShowHidePatch.isPatchIncluded() ||
                HideInteractivePostsPatch.isPatchIncluded() ||
                HideCommunitiesShelfPatch.isPatchIncluded() ||
                HideTrendingShelvesPatch.isPatchIncluded() ||
                HideVideosForYouShelfPatch.isPatchIncluded() ||
                HideCommunityHighlightsPatch.isPatchIncluded() ||
                HideAskButtonPatch.isPatchIncluded() ||
                HidePeopleAlsoSearchForSectionPatch.isPatchIncluded() ||
                HideAnswersPreviewPatch.isPatchIncluded();
    }

    @Override
    public void addPreferences(Context context) {
        addSection(context, "morphe_home_feed_section_tabs_title",
                group -> addTabsPreferences(context, group));
        addSection(context, "morphe_home_feed_section_refresh_title",
                group -> addRefreshPreferences(context, group));
        addSection(context, "morphe_home_feed_section_display_title",
                group -> addDisplayPreferences(context, group));
        addSection(context, "morphe_home_feed_section_shelves_title",
                group -> addShelvesPreferences(context, group));
        addSection(context, "morphe_home_feed_section_search_title",
                group -> addSearchPreferences(context, group));

        Utils.setPreferenceTitlesToMultiLine(page != null ? page : this);
    }

    private void addTabsPreferences(Context context, PreferenceGroup group) {
        if (DisableModernHomePatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.DISABLE_MODERN_HOME
            ));
        }

        if (HomeFeedTabsPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HOME_FEED_TABS
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.DISABLE_HOME_FEED_SWIPE
            ));
        }

        if (HideHomeTabsPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_FOR_YOU_TAB
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_FOLLOWING_TAB
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_POPULAR_TAB
            ));
        }
    }

    private void addRefreshPreferences(Context context, PreferenceGroup group) {
        if (KeepFeedPositionPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.KEEP_FEED_POSITION
            ));
        }

        if (DisableHomeFeedAutoRefreshPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.DISABLE_HOME_FEED_AUTO_REFRESH
            ));
        }

        if (DisableRefreshOnBackPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.DISABLE_REFRESH_ON_BACK
            ));
        }

        if (FeedAutoScrollPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.FEED_AUTO_SCROLL
            ));
            addIndentedPreference(group, new CustomDialogListPreference(
                    context,
                    Settings.FEED_AUTO_SCROLL_SPEED
            ));
        }
    }

    private void addDisplayPreferences(Context context, PreferenceGroup group) {
        if (TabletGridFeedPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.TABLET_GRID_FEED
            ));
            addIndentedPreference(group, new CustomDialogListPreference(
                    context,
                    Settings.TABLET_GRID_COLUMNS
            ));
        }

        if (FullWidthFeedMediaPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.FULL_WIDTH_FEED_MEDIA
            ));
        }

        if (FeedMediaMaxHeightPatch.isPatchIncluded()) {
            group.addPreference(new NumberSettingPreference(
                    context,
                    Settings.FEED_MEDIA_MAX_HEIGHT
            ));
        }

        if (ShowViewCountPatch.isPatchIncluded()) {
            group.addPreference(new CustomDialogListPreference(
                    context,
                    Settings.VIEW_COUNT
            ));
        }

        if (ShowFlairsInHomeFeedPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.SHOW_FLAIRS_IN_HOME_FEED
            ));
        }

        if (AlwaysShowHidePatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.ALWAYS_SHOW_HIDE
            ));
        }

        if (HideInteractivePostsPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_INTERACTIVE_POSTS
            ));
        }
    }

    private void addShelvesPreferences(Context context, PreferenceGroup group) {
        if (HideCommunitiesShelfPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_COMMUNITIES_SHELF
            ));
        }

        if (HideTrendingShelvesPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_TRENDING_SHELVES
            ));
        }

        if (HideVideosForYouShelfPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_VIDEOS_FOR_YOU_SHELF
            ));
        }

        if (HideCommunityHighlightsPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_COMMUNITY_HIGHLIGHTS
            ));
        }
    }

    private void addSearchPreferences(Context context, PreferenceGroup group) {
        if (HideAskButtonPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_ASK_BUTTON
            ));
        }

        if (HidePeopleAlsoSearchForSectionPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_PEOPLE_ALSO_SEARCH_FOR_SECTION
            ));
        }

        if (HideAnswersPreviewPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_ANSWERS_PREVIEW
            ));
        }
    }
}
