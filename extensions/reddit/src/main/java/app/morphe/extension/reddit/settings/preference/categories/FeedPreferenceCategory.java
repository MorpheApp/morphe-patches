/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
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
import app.morphe.extension.reddit.patches.HidePeopleAlsoSearchForSectionPatch;
import app.morphe.extension.reddit.patches.HidePinnedPostsPatch;
import app.morphe.extension.reddit.patches.HidePostHeaderElementsPatch;
import app.morphe.extension.reddit.patches.HideTrendingShelvesPatch;
import app.morphe.extension.reddit.patches.HideVideosForYouShelfPatch;
import app.morphe.extension.reddit.patches.HomeFeedTabsPatch;
import app.morphe.extension.reddit.patches.KeepFeedPositionPatch;
import app.morphe.extension.reddit.patches.RoundedPostCardsPatch;
import app.morphe.extension.reddit.patches.SavedHomeTabPatch;
import app.morphe.extension.reddit.patches.ShowFlairsInHomeFeedPatch;
import app.morphe.extension.reddit.patches.ShowPostTextInFeedPatch;
import app.morphe.extension.reddit.patches.ShowViewCountPatch;
import app.morphe.extension.reddit.patches.SnapFeedScrollPatch;
import app.morphe.extension.reddit.patches.TabletGridFeedPatch;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.settings.preference.BooleanSettingPreference;
import app.morphe.extension.reddit.settings.preference.NumberSettingPreference;
import app.morphe.extension.reddit.settings.preference.SeekBarSettingPreference;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;

@SuppressWarnings("deprecation")
public class FeedPreferenceCategory extends ConditionalPreferenceCategory {
    public FeedPreferenceCategory(Context context, PreferenceScreen screen) {
        super(context, screen, "morphe_feed_screen",
                "morphe_feed_screen_title", "morphe_feed_screen_summary");
    }

    @Override
    public boolean getSettingsStatus() {
        return DisableModernHomePatch.isPatchIncluded() ||
                HomeFeedTabsPatch.isPatchIncluded() ||
                SavedHomeTabPatch.isPatchIncluded() ||
                HideHomeTabsPatch.isPatchIncluded() ||
                KeepFeedPositionPatch.isPatchIncluded() ||
                DisableHomeFeedAutoRefreshPatch.isPatchIncluded() ||
                DisableRefreshOnBackPatch.isPatchIncluded() ||
                FeedAutoScrollPatch.isPatchIncluded() ||
                SnapFeedScrollPatch.isPatchIncluded() ||
                TabletGridFeedPatch.isPatchIncluded() ||
                FullWidthFeedMediaPatch.isPatchIncluded() ||
                RoundedPostCardsPatch.isPatchIncluded() ||
                FeedMediaMaxHeightPatch.isPatchIncluded() ||
                ShowViewCountPatch.isPatchIncluded() ||
                HidePostHeaderElementsPatch.isPatchIncluded() ||
                ShowFlairsInHomeFeedPatch.isPatchIncluded() ||
                ShowPostTextInFeedPatch.isPatchIncluded() ||
                AlwaysShowHidePatch.isPatchIncluded() ||
                HideCommunitiesShelfPatch.isPatchIncluded() ||
                HideTrendingShelvesPatch.isPatchIncluded() ||
                HideVideosForYouShelfPatch.isPatchIncluded() ||
                HideCommunityHighlightsPatch.isPatchIncluded() ||
                HidePinnedPostsPatch.isPatchIncluded() ||
                HideAskButtonPatch.isPatchIncluded() ||
                HidePeopleAlsoSearchForSectionPatch.isPatchIncluded() ||
                HideAnswersPreviewPatch.isPatchIncluded();
    }

    @Override
    public void addPreferences(Context context) {
        addSection(context, "morphe_feed_section_tabs_title",
                group -> addTabsPreferences(context, group));
        addSection(context, "morphe_feed_section_refresh_title",
                group -> addRefreshPreferences(context, group));
        addSection(context, "morphe_feed_section_layout_title",
                group -> addLayoutPreferences(context, group));
        addSection(context, "morphe_feed_section_post_card_title",
                group -> addPostCardPreferences(context, group));
        addSection(context, "morphe_feed_section_shelves_title",
                group -> addShelvesPreferences(context, group));
        addSection(context, "morphe_feed_section_search_title",
                group -> addSearchPreferences(context, group));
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

        if (SavedHomeTabPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HOME_SAVED_TAB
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

        if (SnapFeedScrollPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.SNAP_FEED_SCROLL
            ));
        }
    }

    private void addLayoutPreferences(Context context, PreferenceGroup group) {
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

        if (RoundedPostCardsPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.FEED_CARDS
            ));
            addIndentedPreference(group, new SeekBarSettingPreference(
                    context,
                    Settings.FEED_CARDS_CORNER
            ));
            addIndentedPreference(group, new SeekBarSettingPreference(
                    context,
                    Settings.FEED_CARDS_SPACING
            ));
            addIndentedPreference(group, new BooleanSettingPreference(
                    context,
                    Settings.FEED_CARDS_STACKED
            ));
            addIndentedPreference(group, new SeekBarSettingPreference(
                    context,
                    Settings.FEED_CARDS_STACK_COUNT
            ));
            addIndentedPreference(group, new SeekBarSettingPreference(
                    context,
                    Settings.FEED_CARDS_STACK_DIM_AMOUNT
            ));
            if (RoundedPostCardsPatch.isStackBlurSupported()) {
                addIndentedPreference(group, new SeekBarSettingPreference(
                        context,
                        Settings.FEED_CARDS_STACK_BLUR_AMOUNT
                ));
            }
        }

        if (FeedMediaMaxHeightPatch.isPatchIncluded()) {
            group.addPreference(new NumberSettingPreference(
                    context,
                    Settings.FEED_MEDIA_MAX_HEIGHT
            ));
        }
    }

    private void addPostCardPreferences(Context context, PreferenceGroup group) {
        if (ShowViewCountPatch.isPatchIncluded()) {
            group.addPreference(new CustomDialogListPreference(
                    context,
                    Settings.VIEW_COUNT
            ));
        }

        if (HidePostHeaderElementsPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_FEED_POST_USERNAME
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_FEED_POST_USER_AVATAR
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_FEED_POST_SUBREDDIT_ICON
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_FEED_POST_MOD_BADGE
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_FEED_POST_HEADER
            ));
        }

        if (ShowFlairsInHomeFeedPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.SHOW_FLAIRS_IN_HOME_FEED
            ));
        }

        if (ShowPostTextInFeedPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.SHOW_POST_TEXT_IN_FEED
            ));
            addIndentedPreference(group, new SeekBarSettingPreference(
                    context,
                    Settings.POST_TEXT_IN_FEED_MAX_LINES
            ));
        }

        if (AlwaysShowHidePatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.ALWAYS_SHOW_HIDE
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

        if (HidePinnedPostsPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_PINNED_POSTS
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
