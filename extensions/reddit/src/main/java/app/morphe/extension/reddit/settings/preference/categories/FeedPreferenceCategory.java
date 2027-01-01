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

import app.morphe.extension.reddit.patches.CustomizeSearchBarPatch;
import app.morphe.extension.reddit.patches.CustomizeSearchBarPatch.SearchBarOutline;
import app.morphe.extension.reddit.patches.DisableHomeFeedAutoRefreshPatch;
import app.morphe.extension.reddit.patches.DisableModernHomePatch;
import app.morphe.extension.reddit.patches.DisableRefreshOnBackPatch;
import app.morphe.extension.reddit.patches.FeedAutoScrollPatch;
import app.morphe.extension.reddit.patches.FeedFollowSwipePatch;
import app.morphe.extension.reddit.patches.HideAnswersPreviewPatch;
import app.morphe.extension.reddit.patches.HideAskButtonPatch;
import app.morphe.extension.reddit.patches.HideCommunitiesShelfPatch;
import app.morphe.extension.reddit.patches.HideCommunityHighlightsPatch;
import app.morphe.extension.reddit.patches.HideEndOfFeedPromptPatch;
import app.morphe.extension.reddit.patches.HideHomeTabsPatch;
import app.morphe.extension.reddit.patches.HidePinnedPostsPatch;
import app.morphe.extension.reddit.patches.HideSearchBarLogoPatch;
import app.morphe.extension.reddit.patches.HideSearchSectionsPatch;
import app.morphe.extension.reddit.patches.HideTrendingShelvesPatch;
import app.morphe.extension.reddit.patches.HideVideosForYouShelfPatch;
import app.morphe.extension.reddit.patches.HomeFeedTabsPatch;
import app.morphe.extension.reddit.patches.KeepFeedPositionPatch;
import app.morphe.extension.reddit.patches.SavedHomeTabPatch;
import app.morphe.extension.reddit.patches.SnapFeedScrollPatch;
import app.morphe.extension.reddit.patches.ThemePatch;
import app.morphe.extension.reddit.patches.TopBarPreview;
import app.morphe.extension.reddit.patches.TopBarPreview.Scene;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.settings.preference.LivePreviewPreference;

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
                HideCommunitiesShelfPatch.isPatchIncluded() ||
                HideEndOfFeedPromptPatch.isPatchIncluded() ||
                HideTrendingShelvesPatch.isPatchIncluded() ||
                HideVideosForYouShelfPatch.isPatchIncluded() ||
                HideCommunityHighlightsPatch.isPatchIncluded() ||
                HidePinnedPostsPatch.isPatchIncluded() ||
                HideAskButtonPatch.isPatchIncluded() ||
                HideSearchBarLogoPatch.isPatchIncluded() ||
                CustomizeSearchBarPatch.isPatchIncluded() ||
                HideSearchSectionsPatch.isPatchIncluded() ||
                HideAnswersPreviewPatch.isPatchIncluded();
    }

    @Override
    public void addPreferences(Context context) {
        addSection(context, "morphe_feed_section_tabs_title",
                group -> addTabsPreferences(context, group));
        addSection(context, "morphe_feed_section_refresh_title", this::addRefreshPreferences);
        addSection(context, "morphe_feed_section_shelves_title", this::addShelvesPreferences);
        addSection(context, "morphe_feed_section_search_title",
                group -> addSearchPreferences(context, group));
    }

    private void addTabsPreferences(Context context, PreferenceGroup group) {
        if (DisableModernHomePatch.isPatchIncluded() ||
                HomeFeedTabsPatch.isPatchIncluded() ||
                SavedHomeTabPatch.isPatchIncluded() ||
                HideHomeTabsPatch.isPatchIncluded()) {
            group.addPreference(new LivePreviewPreference(
                    context, "morphe_home_tabs_preview",
                    ctx -> new TopBarPreview(ctx, Scene.HOME, "morphe_home_tabs_preview")));
        }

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

    private void addShelvesPreferences(PreferenceGroup group) {
        if (HideCommunitiesShelfPatch.isPatchIncluded()) {
            addSwitches(group, Settings.HIDE_COMMUNITIES_SHELF);
        }

        if (HideEndOfFeedPromptPatch.isPatchIncluded()) {
            addSwitches(group, Settings.HIDE_END_OF_FEED_PROMPT);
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

    private void addSearchPreferences(Context context, PreferenceGroup group) {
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
            addList(group, Settings.SEARCH_BAR_HEIGHT);
            if (ThemePatch.isAccentSupported()) {
                addList(group, Settings.SEARCH_BAR_OUTLINE);
            } else {
                // Without an accent, the theme outline is gray.
                addListWithout(group, Settings.SEARCH_BAR_OUTLINE,
                        SearchBarOutline.THEME, SearchBarOutline.GRAY);
            }
        }

        if (HideSearchSectionsPatch.isPatchIncluded()) {
            addSwitches(group,
                    Settings.HIDE_PEOPLE_ALSO_SEARCH_FOR_SECTION,
                    Settings.HIDE_FOR_YOU_SEARCH_SUGGESTIONS);
        }

        if (HideAnswersPreviewPatch.isPatchIncluded()) {
            addSwitches(group, Settings.HIDE_ANSWERS_PREVIEW);
        }
    }
}
