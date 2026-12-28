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
import app.morphe.extension.reddit.patches.FeedFollowSwipePatch;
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
import app.morphe.extension.reddit.patches.HidePostMenuButtonPatch;
import app.morphe.extension.reddit.patches.HideSearchBarLogoPatch;
import app.morphe.extension.reddit.patches.HideTrendingShelvesPatch;
import app.morphe.extension.reddit.patches.HideVideosForYouShelfPatch;
import app.morphe.extension.reddit.patches.HomeFeedTabsPatch;
import app.morphe.extension.reddit.patches.KeepFeedPositionPatch;
import app.morphe.extension.reddit.patches.PostCardStylePatch;
import app.morphe.extension.reddit.patches.RoundedPostCardsPatch;
import app.morphe.extension.reddit.patches.SavedHomeTabPatch;
import app.morphe.extension.reddit.patches.ShowFlairsInHomeFeedPatch;
import app.morphe.extension.reddit.patches.ShowPostTextInFeedPatch;
import app.morphe.extension.reddit.patches.ShowViewCountPatch;
import app.morphe.extension.reddit.patches.SnapFeedScrollPatch;
import app.morphe.extension.reddit.patches.TabletGridFeedPatch;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.settings.preference.NumberSettingPreference;
import app.morphe.extension.reddit.settings.preference.PostCardStylePreviewPreference;
import app.morphe.extension.reddit.settings.preference.SeekBarSettingPreference;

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
                FeedFollowSwipePatch.isPatchIncluded() ||
                DisableHomeFeedAutoRefreshPatch.isPatchIncluded() ||
                DisableRefreshOnBackPatch.isPatchIncluded() ||
                FeedAutoScrollPatch.isPatchIncluded() ||
                SnapFeedScrollPatch.isPatchIncluded() ||
                TabletGridFeedPatch.isPatchIncluded() ||
                FullWidthFeedMediaPatch.isPatchIncluded() ||
                RoundedPostCardsPatch.isPatchIncluded() ||
                PostCardStylePatch.isPatchIncluded() ||
                FeedMediaMaxHeightPatch.isPatchIncluded() ||
                ShowViewCountPatch.isPatchIncluded() ||
                HidePostHeaderElementsPatch.isPatchIncluded() ||
                HidePostMenuButtonPatch.isPatchIncluded() ||
                ShowFlairsInHomeFeedPatch.isPatchIncluded() ||
                ShowPostTextInFeedPatch.isPatchIncluded() ||
                AlwaysShowHidePatch.isPatchIncluded() ||
                HideCommunitiesShelfPatch.isPatchIncluded() ||
                HideTrendingShelvesPatch.isPatchIncluded() ||
                HideVideosForYouShelfPatch.isPatchIncluded() ||
                HideCommunityHighlightsPatch.isPatchIncluded() ||
                HidePinnedPostsPatch.isPatchIncluded() ||
                HideAskButtonPatch.isPatchIncluded() ||
                HideSearchBarLogoPatch.isPatchIncluded() ||
                HidePeopleAlsoSearchForSectionPatch.isPatchIncluded() ||
                HideAnswersPreviewPatch.isPatchIncluded();
    }

    @Override
    public void addPreferences(Context context) {
        addSection(context, "morphe_feed_section_tabs_title", this::addTabsPreferences);
        addSection(context, "morphe_feed_section_refresh_title", this::addRefreshPreferences);
        addSection(context, "morphe_feed_section_layout_title",
                group -> addLayoutPreferences(context, group));
        addSection(context, "morphe_feed_section_post_card_style_title",
                group -> addPostCardStylePreferences(context, group));
        addSection(context, "morphe_feed_section_post_card_title",
                group -> addPostCardPreferences(context, group));
        addSection(context, "morphe_feed_section_shelves_title", this::addShelvesPreferences);
        addSection(context, "morphe_feed_section_search_title", this::addSearchPreferences);
    }

    private void addTabsPreferences(PreferenceGroup group) {
        if (DisableModernHomePatch.isPatchIncluded()) {
            addSwitches(group, Settings.DISABLE_MODERN_HOME);
        }

        if (HomeFeedTabsPatch.isPatchIncluded()) {
            addSwitches(group,
                    Settings.HOME_FEED_TABS,
                    Settings.DISABLE_HOME_FEED_SWIPE);
        }

        if (SavedHomeTabPatch.isPatchIncluded()) {
            addSwitches(group, Settings.HOME_SAVED_TAB);
        }

        if (HideHomeTabsPatch.isPatchIncluded()) {
            addSwitches(group,
                    Settings.HIDE_FOR_YOU_TAB,
                    Settings.HIDE_FOLLOWING_TAB,
                    Settings.HIDE_POPULAR_TAB);
        }
    }

    private void addRefreshPreferences(PreferenceGroup group) {
        if (KeepFeedPositionPatch.isPatchIncluded()) {
            addSwitches(group, Settings.KEEP_FEED_POSITION);
        }

        if (FeedFollowSwipePatch.isPatchIncluded()) {
            addSwitches(group, Settings.FEED_FOLLOWS_SWIPE);
        }

        if (DisableHomeFeedAutoRefreshPatch.isPatchIncluded()) {
            addSwitches(group, Settings.DISABLE_HOME_FEED_AUTO_REFRESH);
        }

        if (DisableRefreshOnBackPatch.isPatchIncluded()) {
            addSwitches(group, Settings.DISABLE_REFRESH_ON_BACK);
        }

        if (FeedAutoScrollPatch.isPatchIncluded()) {
            addSwitches(group, Settings.FEED_AUTO_SCROLL);
            addIndentedList(group, Settings.FEED_AUTO_SCROLL_SPEED);
        }

        if (SnapFeedScrollPatch.isPatchIncluded()) {
            addSwitches(group, Settings.SNAP_FEED_SCROLL);
        }
    }

    private void addLayoutPreferences(Context context, PreferenceGroup group) {
        if (TabletGridFeedPatch.isPatchIncluded()) {
            addSwitches(group, Settings.TABLET_GRID_FEED);
            addIndentedList(group, Settings.TABLET_GRID_COLUMNS);
        }

        if (FullWidthFeedMediaPatch.isPatchIncluded()) {
            addSwitches(group, Settings.FULL_WIDTH_FEED_MEDIA);
        }

        if (RoundedPostCardsPatch.isPatchIncluded()) {
            addSwitches(group, Settings.FEED_CARDS);
            addIndentedPreference(group, new SeekBarSettingPreference(
                    context,
                    Settings.FEED_CARDS_CORNER
            ));
            addIndentedPreference(group, new SeekBarSettingPreference(
                    context,
                    Settings.FEED_CARDS_SPACING
            ));
            addIndentedSwitch(group, Settings.FEED_CARDS_STACKED);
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

    private void addPostCardStylePreferences(Context context, PreferenceGroup group) {
        if (PostCardStylePatch.isPatchIncluded()) {
            group.addPreference(new PostCardStylePreviewPreference(context));
            addList(group, Settings.POST_CARD_STYLE);
            addList(group, Settings.POST_CARD_BUTTONS);
        }
    }

    private void addPostCardPreferences(Context context, PreferenceGroup group) {
        if (ShowViewCountPatch.isPatchIncluded()) {
            addList(group, Settings.VIEW_COUNT);
        }

        if (HidePostHeaderElementsPatch.isPatchIncluded()) {
            addSwitches(group,
                    Settings.HIDE_FEED_POST_USERNAME,
                    Settings.HIDE_FEED_POST_USER_AVATAR,
                    Settings.HIDE_FEED_POST_SUBREDDIT_ICON,
                    Settings.HIDE_FEED_POST_MOD_BADGE,
                    Settings.HIDE_FEED_POST_HEADER);
        }

        if (HidePostMenuButtonPatch.isPatchIncluded()) {
            addSwitches(group, Settings.HIDE_FEED_POST_MENU_BUTTON);
        }

        if (ShowFlairsInHomeFeedPatch.isPatchIncluded()) {
            addSwitches(group, Settings.SHOW_FLAIRS_IN_HOME_FEED);
        }

        if (ShowPostTextInFeedPatch.isPatchIncluded()) {
            addSwitches(group, Settings.SHOW_POST_TEXT_IN_FEED);
            addIndentedPreference(group, new SeekBarSettingPreference(
                    context,
                    Settings.POST_TEXT_IN_FEED_MAX_LINES
            ));
        }

        if (AlwaysShowHidePatch.isPatchIncluded()) {
            addSwitches(group, Settings.ALWAYS_SHOW_HIDE);
        }
    }

    private void addShelvesPreferences(PreferenceGroup group) {
        if (HideCommunitiesShelfPatch.isPatchIncluded()) {
            addSwitches(group, Settings.HIDE_COMMUNITIES_SHELF);
        }

        if (HideTrendingShelvesPatch.isPatchIncluded()) {
            addSwitches(group, Settings.HIDE_TRENDING_SHELVES);
        }

        if (HideVideosForYouShelfPatch.isPatchIncluded()) {
            addSwitches(group, Settings.HIDE_VIDEOS_FOR_YOU_SHELF);
        }

        if (HideCommunityHighlightsPatch.isPatchIncluded()) {
            addSwitches(group, Settings.HIDE_COMMUNITY_HIGHLIGHTS);
        }

        if (HidePinnedPostsPatch.isPatchIncluded()) {
            addSwitches(group, Settings.HIDE_PINNED_POSTS);
        }
    }

    private void addSearchPreferences(PreferenceGroup group) {
        if (HideAskButtonPatch.isPatchIncluded()) {
            addSwitches(group, Settings.HIDE_ASK_BUTTON);
        }

        if (HideSearchBarLogoPatch.isPatchIncluded()) {
            addSwitches(group, Settings.HIDE_SEARCH_BAR_LOGO);
        }

        if (HidePeopleAlsoSearchForSectionPatch.isPatchIncluded()) {
            addSwitches(group, Settings.HIDE_PEOPLE_ALSO_SEARCH_FOR_SECTION);
        }

        if (HideAnswersPreviewPatch.isPatchIncluded()) {
            addSwitches(group, Settings.HIDE_ANSWERS_PREVIEW);
        }
    }
}
