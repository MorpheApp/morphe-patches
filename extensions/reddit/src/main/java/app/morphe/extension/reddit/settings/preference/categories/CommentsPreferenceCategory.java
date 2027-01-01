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
import app.morphe.extension.reddit.patches.CommentPreview;
import app.morphe.extension.reddit.patches.FullScreenReplyPatch;
import app.morphe.extension.reddit.patches.HideCommentFlairsAndBadgesPatch;
import app.morphe.extension.reddit.patches.RememberCollapsedCommentsPatch;
import app.morphe.extension.reddit.patches.ShowBlockedCommentsPatch;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.settings.preference.LivePreviewPreference;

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
                RememberCollapsedCommentsPatch.isPatchIncluded() ||
                ShowBlockedCommentsPatch.isPatchIncluded();
    }

    @Override
    public void addPreferences(Context context) {
        addSection(context, "morphe_comments_section_display_title",
                group -> addDisplayPreferences(context, group));
        addSection(context, "morphe_comments_section_collapsing_title", this::addCollapsingPreferences);
        addSection(context, "morphe_comments_section_replying_title", this::addReplyingPreferences);
    }

    private void addDisplayPreferences(Context context, PreferenceGroup group) {
        if (HideCommentFlairsAndBadgesPatch.isPatchIncluded() ||
                ColorizeCommentIndentLinesPatch.isPatchIncluded()) {
            group.addPreference(new LivePreviewPreference(
                    context, "morphe_comment_preview", CommentPreview::new));
        }

        if (ShowBlockedCommentsPatch.isPatchIncluded()) {
            addSwitches(group,
                    Settings.SHOW_BLOCKED_COMMENTS,
                    Settings.SHOW_BLOCKED_COMMENTS_ON_TAP);
        }

        if (AutoModeratorCommentsPatch.isPatchIncluded()) {
            addList(group, Settings.AUTOMODERATOR_COMMENTS);
        }

        if (HideCommentFlairsAndBadgesPatch.isPatchIncluded()) {
            addSwitches(group,
                    Settings.HIDE_COMMENT_AVATARS,
                    Settings.HIDE_COMMENT_USER_FLAIRS,
                    Settings.HIDE_COMMENT_COMMUNITY_BADGES);
        }

        if (ColorizeCommentIndentLinesPatch.isPatchIncluded()) {
            addSwitches(group, Settings.COLORIZE_COMMENT_INDENT_LINES);
            addIndentedList(group, Settings.COLORIZE_COMMENT_INDENT_LINES_PALETTE);
        }
    }

    private void addCollapsingPreferences(PreferenceGroup group) {
        if (CollapseAllCommentsPatch.isPatchIncluded()) {
            addSwitches(group, Settings.COLLAPSE_ALL_COMMENTS);
            addIndentedList(group, Settings.COLLAPSE_ALL_COMMENTS_SCOPE);
        }

        if (RememberCollapsedCommentsPatch.isPatchIncluded()) {
            addSwitches(group, Settings.REMEMBER_COLLAPSED_COMMENTS);
        }
    }

    private void addReplyingPreferences(PreferenceGroup group) {
        if (CommentEmojiReplyPatch.isPatchIncluded()) {
            addSwitches(group, Settings.COMMENT_EMOJI_REPLY);
        }

        if (FullScreenReplyPatch.isPatchIncluded()) {
            addSwitches(group, Settings.FULL_SCREEN_REPLY);
        }
    }
}
