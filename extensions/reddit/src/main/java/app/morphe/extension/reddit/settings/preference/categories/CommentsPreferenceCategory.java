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

import app.morphe.extension.reddit.patches.AutoModeratorCommentsPatch;
import app.morphe.extension.reddit.patches.CollapseAllCommentsPatch;
import app.morphe.extension.reddit.patches.ColorizeCommentIndentLinesPatch;
import app.morphe.extension.reddit.patches.CommentEmojiReplyPatch;
import app.morphe.extension.reddit.patches.FullScreenReplyPatch;
import app.morphe.extension.reddit.patches.HideCommentFlairsAndBadgesPatch;
import app.morphe.extension.reddit.patches.RememberCollapsedCommentsPatch;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.settings.preference.BooleanSettingPreference;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;

@SuppressWarnings("deprecation")
public class CommentsPreferenceCategory extends ConditionalPreferenceCategory {
    public CommentsPreferenceCategory(Context context, PreferenceScreen screen) {
        super(context, screen, "morphe_comments_screen",
                "morphe_comments_screen_title", "morphe_comments_screen_summary");
    }

    @Override
    public boolean getSettingsStatus() {
        return AutoModeratorCommentsPatch.isPatchIncluded() ||
                HideCommentFlairsAndBadgesPatch.isPatchIncluded() ||
                CollapseAllCommentsPatch.isPatchIncluded() ||
                CommentEmojiReplyPatch.isPatchIncluded() ||
                FullScreenReplyPatch.isPatchIncluded() ||
                ColorizeCommentIndentLinesPatch.isPatchIncluded() ||
                RememberCollapsedCommentsPatch.isPatchIncluded();
    }

    @Override
    public void addPreferences(Context context) {
        addSection(context, "morphe_comments_section_display_title",
                group -> addDisplayPreferences(context, group));
        addSection(context, "morphe_comments_section_collapsing_title",
                group -> addCollapsingPreferences(context, group));
        addSection(context, "morphe_comments_section_replying_title",
                group -> addReplyingPreferences(context, group));
    }

    private void addDisplayPreferences(Context context, PreferenceGroup group) {
        if (AutoModeratorCommentsPatch.isPatchIncluded()) {
            group.addPreference(new CustomDialogListPreference(
                    context,
                    Settings.AUTOMODERATOR_COMMENTS
            ));
        }

        if (HideCommentFlairsAndBadgesPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_COMMENT_AVATARS
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_COMMENT_USER_FLAIRS
            ));
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.HIDE_COMMENT_COMMUNITY_BADGES
            ));
        }

        if (ColorizeCommentIndentLinesPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.COLORIZE_COMMENT_INDENT_LINES
            ));
            addIndentedPreference(group, new CustomDialogListPreference(
                    context,
                    Settings.COLORIZE_COMMENT_INDENT_LINES_PALETTE
            ));
        }
    }

    private void addCollapsingPreferences(Context context, PreferenceGroup group) {
        if (CollapseAllCommentsPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.COLLAPSE_ALL_COMMENTS
            ));
            addIndentedPreference(group, new CustomDialogListPreference(
                    context,
                    Settings.COLLAPSE_ALL_COMMENTS_SCOPE
            ));
        }

        if (RememberCollapsedCommentsPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.REMEMBER_COLLAPSED_COMMENTS
            ));
        }
    }

    private void addReplyingPreferences(Context context, PreferenceGroup group) {
        if (CommentEmojiReplyPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.COMMENT_EMOJI_REPLY
            ));
        }

        if (FullScreenReplyPatch.isPatchIncluded()) {
            group.addPreference(new BooleanSettingPreference(
                    context,
                    Settings.FULL_SCREEN_REPLY
            ));
        }
    }
}
