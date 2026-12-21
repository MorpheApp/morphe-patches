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
import app.morphe.extension.reddit.settings.preference.BooleanSettingPreference;
import app.morphe.extension.reddit.settings.preference.PostSidePanelWidthPreference;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;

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
        addSection(context, "morphe_posts_section_buttons_title",
                group -> addButtonsPreferences(context, group));
        addSection(context, "morphe_posts_section_gestures_title",
                group -> addGesturesPreferences(context, group));
        addSection(context, "morphe_posts_section_reading_title",
                group -> addReadingPreferences(context, group));
    }

    private void addButtonsPreferences(Context context, PreferenceGroup group) {
        if (HidePostButtonsPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_POST_AWARD_BUTTON
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_POST_COMMENT_BUTTON
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_POST_JOIN_BUTTON
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_POST_MOD_BUTTON
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_POST_REPOST_BUTTON
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_POST_SHARE_BUTTON
            ));
            if (HidePostButtonsPatch.isActionBarIncluded()) {
                group.addPreference(new BooleanSettingPreference(
                        context,
                        Settings.HIDE_POST_VOTE_BUTTONS
                ));
                group.addPreference(new BooleanSettingPreference(
                        context,
                        Settings.HIDE_POST_SHARE_COUNT
                ));
                group.addPreference(new BooleanSettingPreference(
                        context,
                        Settings.HIDE_POST_VOTE_COUNT
                ));
            }
        }

        if (QuickButtonsPatch.isPatchIncluded()) {
            group.addPreference(new CustomDialogListPreference(
                    context,
                    Settings.QUICK_BUTTON_1
            ));
            group.addPreference(new CustomDialogListPreference(
                    context,
                    Settings.QUICK_BUTTON_2
            ));
        }

        if (FlipPostActionBarPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.FLIP_POST_ACTION_BAR
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.SWAP_POST_VOTE_COMMENT_BUTTONS
            ));
        }
    }

    private void addGesturesPreferences(Context context, PreferenceGroup group) {
        if (DisablePostDetailSwipePatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.DISABLE_POST_DETAIL_SWIPE
            ));
        }

        if (SwipeUpForCommentsPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.SWIPE_UP_FOR_COMMENTS
            ));
        }

        if (DoubleTapUpvotePatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.DOUBLE_TAP_UPVOTE
            ));
        }

        if (VolumeKeyNavigationPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.VOLUME_KEY_NAVIGATION
            ));
        }

        if (SwipePostsPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.SWIPE_POSTS
            ));
            addIndentedPreference(group, new CustomDialogListPreference(
                    context,
                    Settings.SWIPE_POSTS_RIGHT
            ));
            addIndentedPreference(group, new CustomDialogListPreference(
                    context,
                    Settings.SWIPE_POSTS_LEFT
            ));
        }
    }

    private void addReadingPreferences(Context context, PreferenceGroup group) {
        if (PostSidePanelPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.POST_SIDE_PANEL
            ));
            addIndentedPreference(group, new PostSidePanelWidthPreference(context));
            addIndentedPreference(group, new BooleanSettingPreference(
                    context,
                    Settings.POST_SIDE_PANEL_REMEMBER_WIDTH
            ));
            addIndentedPreference(group, new CustomDialogListPreference(
                    context,
                    Settings.POST_SIDE_PANEL_DIM
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.POST_BOTTOM_SHEET
            ));
        }

        if (CopyTextPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.COPY_TEXT
            ));
        }

        if (HideRelatedPostsSectionPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_RELATED_POSTS_SECTION
            ));
        }
    }
}
