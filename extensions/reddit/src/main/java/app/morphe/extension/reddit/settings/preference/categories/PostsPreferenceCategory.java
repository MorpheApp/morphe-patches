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

import app.morphe.extension.reddit.patches.CopyTextPatch;
import app.morphe.extension.reddit.patches.DisablePostDetailSwipePatch;
import app.morphe.extension.reddit.patches.DoubleTapUpvotePatch;
import app.morphe.extension.reddit.patches.FlipPostActionBarPatch;
import app.morphe.extension.reddit.patches.HidePostButtonsPatch;
import app.morphe.extension.reddit.patches.HideRelatedPostsSectionPatch;
import app.morphe.extension.reddit.patches.PostSidePanelPatch;
import app.morphe.extension.reddit.patches.QuickButtonsPatch;
import app.morphe.extension.reddit.patches.SwipePostsPatch;
import app.morphe.extension.reddit.patches.SwipeUpForCommentsPatch;
import app.morphe.extension.reddit.patches.VolumeKeyNavigationPatch;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.settings.preference.PostSidePanelWidthPreference;

@SuppressWarnings("deprecation")
public class PostsPreferenceCategory extends ConditionalPreferenceCategory {
    public PostsPreferenceCategory(Context context, PreferenceScreen screen) {
        super(context, screen, "morphe_posts_screen",
                "morphe_posts_screen_title", "morphe_posts_screen_summary");
    }

    @Override
    public boolean getSettingsStatus() {
        return HidePostButtonsPatch.isPatchIncluded() ||
                QuickButtonsPatch.isPatchIncluded() ||
                FlipPostActionBarPatch.isPatchIncluded() ||
                DisablePostDetailSwipePatch.isPatchIncluded() ||
                SwipeUpForCommentsPatch.isPatchIncluded() ||
                DoubleTapUpvotePatch.isPatchIncluded() ||
                PostSidePanelPatch.isPatchIncluded() ||
                CopyTextPatch.isPatchIncluded() ||
                VolumeKeyNavigationPatch.isPatchIncluded() ||
                SwipePostsPatch.isPatchIncluded() ||
                HideRelatedPostsSectionPatch.isPatchIncluded();
    }

    @Override
    public void addPreferences(Context context) {
        addSection(context, "morphe_posts_section_buttons_title", this::addButtonsPreferences);
        addSection(context, "morphe_posts_section_gestures_title", this::addGesturesPreferences);
        addSection(context, "morphe_posts_section_reading_title",
                group -> addReadingPreferences(context, group));
    }

    private void addButtonsPreferences(PreferenceGroup group) {
        if (HidePostButtonsPatch.isPatchIncluded()) {
            addSwitches(group,
                    Settings.HIDE_POST_AWARD_BUTTON,
                    Settings.HIDE_POST_COMMENT_BUTTON,
                    Settings.HIDE_POST_JOIN_BUTTON,
                    Settings.HIDE_POST_MOD_BUTTON,
                    Settings.HIDE_POST_REPOST_BUTTON,
                    Settings.HIDE_POST_SHARE_BUTTON);
            if (HidePostButtonsPatch.isActionBarIncluded()) {
                addSwitches(group,
                        Settings.HIDE_POST_VOTE_BUTTONS,
                        Settings.HIDE_POST_SHARE_COUNT,
                        Settings.HIDE_POST_VOTE_COUNT);
            }
        }

        if (QuickButtonsPatch.isPatchIncluded()) {
            addList(group, Settings.QUICK_BUTTON_1);
            addList(group, Settings.QUICK_BUTTON_2);
        }

        if (FlipPostActionBarPatch.isPatchIncluded()) {
            addSwitches(group,
                    Settings.FLIP_POST_ACTION_BAR,
                    Settings.SWAP_POST_VOTE_COMMENT_BUTTONS);
        }
    }

    private void addGesturesPreferences(PreferenceGroup group) {
        if (DisablePostDetailSwipePatch.isPatchIncluded()) {
            addSwitches(group, Settings.DISABLE_POST_DETAIL_SWIPE);
        }

        if (SwipeUpForCommentsPatch.isPatchIncluded()) {
            addSwitches(group, Settings.SWIPE_UP_FOR_COMMENTS);
        }

        if (DoubleTapUpvotePatch.isPatchIncluded()) {
            addSwitches(group, Settings.DOUBLE_TAP_UPVOTE);
        }

        if (VolumeKeyNavigationPatch.isPatchIncluded()) {
            addSwitches(group, Settings.VOLUME_KEY_NAVIGATION);
        }

        if (SwipePostsPatch.isPatchIncluded()) {
            addSwitches(group, Settings.SWIPE_POSTS);
            addIndentedList(group, Settings.SWIPE_POSTS_RIGHT);
            addIndentedList(group, Settings.SWIPE_POSTS_LEFT);
        }
    }

    private void addReadingPreferences(Context context, PreferenceGroup group) {
        if (PostSidePanelPatch.isPatchIncluded()) {
            addSwitches(group, Settings.POST_SIDE_PANEL);
            addIndentedPreference(group, new PostSidePanelWidthPreference(context));
            addIndentedSwitch(group, Settings.POST_SIDE_PANEL_REMEMBER_WIDTH);
            addIndentedList(group, Settings.POST_SIDE_PANEL_DIM);
            addSwitches(group, Settings.POST_BOTTOM_SHEET);
        }

        if (CopyTextPatch.isPatchIncluded()) {
            addSwitches(group, Settings.COPY_TEXT);
        }

        if (HideRelatedPostsSectionPatch.isPatchIncluded()) {
            addSwitches(group, Settings.HIDE_RELATED_POSTS_SECTION);
        }
    }
}
